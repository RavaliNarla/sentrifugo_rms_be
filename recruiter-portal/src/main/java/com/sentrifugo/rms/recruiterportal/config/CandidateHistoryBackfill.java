package com.sentrifugo.rms.recruiterportal.config;

import com.sentrifugo.rms.common.history.CandidateHistoryRecorder;
import com.sentrifugo.rms.common.util.IstTime;
import com.sentrifugo.rms.db.entity.CandidateHistoryEntity;
import com.sentrifugo.rms.db.enums.CandidateStatus;
import com.sentrifugo.rms.db.repository.CandidateHistoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One-shot rebuild of {@code recruitment.candidate_history} (U_13) for candidates that existed before
 * live recording started, from {@code hr.audit_events}. Candidates with no audit trail get their
 * created date and current status only.
 */
@Slf4j
@Component
@Order(5)
@RequiredArgsConstructor
public class CandidateHistoryBackfill implements CommandLineRunner {

    private static final String PATCH_ID = "candidate_history_backfill_v1";

    private final JdbcTemplate jdbcTemplate;
    private final CandidateHistoryRepository candidateHistoryRepository;

    @Override
    public void run(String... args) {
        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS hr.schema_patches (
                      patch_id varchar(100) PRIMARY KEY,
                      applied_at timestamp NOT NULL
                    )
                    """);
            Integer done = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM hr.schema_patches WHERE patch_id = ?", Integer.class, PATCH_ID);
            if (done != null && done > 0) {
                return;
            }
            int inserted = backfill();
            jdbcTemplate.update(
                    "INSERT INTO hr.schema_patches (patch_id, applied_at) VALUES (?, NOW()) ON CONFLICT DO NOTHING",
                    PATCH_ID);
            log.info("Backfilled {} candidate history row(s) from audit events", inserted);
        } catch (Exception e) {
            log.warn("Could not backfill candidate history: {}", e.getMessage());
        }
    }

    private int backfill() {
        Map<UUID, UUID> offerToCandidate = new HashMap<>();
        jdbcTemplate.query("SELECT id, candidate_id FROM recruitment.candidate_offers", rs -> {
            offerToCandidate.put(rs.getObject("id", UUID.class), rs.getObject("candidate_id", UUID.class));
        });
        Map<UUID, UUID> scheduleToCandidate = new HashMap<>();
        jdbcTemplate.query("SELECT id, candidate_id FROM recruitment.interview_schedule", rs -> {
            scheduleToCandidate.put(rs.getObject("id", UUID.class), rs.getObject("candidate_id", UUID.class));
        });

        Map<UUID, List<Event>> candidateEvents = groupByCandidate(loadEvents("Candidate",
                List.of("status", "finalScore", "agreedCtc")), id -> id);
        Map<UUID, List<Event>> offerEvents = groupByCandidate(loadEvents("CandidateOffer",
                List.of("status", "candidateId", "joiningDate", "acceptBeforeDate", "hrmsOnboardingId")),
                offerToCandidate::get);
        Map<UUID, List<Event>> scheduleEvents = groupByCandidate(loadEvents("InterviewSchedule",
                List.of("round", "candidateId")), scheduleToCandidate::get);

        List<CandidateHistoryEntity> out = new ArrayList<>();
        List<Map<String, Object>> candidates = jdbcTemplate.queryForList("""
                SELECT c.id, c.status, c.created_date, c.modified_date, c.created_by, u.name AS created_by_name
                FROM recruitment.candidates c
                LEFT JOIN hr.users u ON u.id = c.created_by
                """);
        for (Map<String, Object> c : candidates) {
            UUID candidateId = (UUID) c.get("id");
            Instant cutoff = candidateHistoryRepository.findFirstByCandidateIdOrderByOccurredAtAsc(candidateId)
                    .map(CandidateHistoryEntity::getOccurredAt)
                    .orElse(Instant.MAX);

            List<Event> statusEvents = candidateEvents.getOrDefault(candidateId, List.of());
            List<Event> rounds = scheduleEvents.getOrDefault(candidateId, List.of());
            String lastKey = null;
            for (Event ev : statusEvents) {
                String status = ev.fields.get("status");
                if (status == null || !ev.at.isBefore(cutoff)) {
                    continue;
                }
                Integer round = isInterviewStatus(status) ? roundAt(rounds, ev) : null;
                String key = status + "|" + round;
                if (key.equals(lastKey)) {
                    continue;
                }
                lastKey = key;
                out.add(row(candidateId, CandidateHistoryEntity.CATEGORY_CANDIDATE, status, round,
                        candidateDetail(status, ev), ev));
            }
            if (statusEvents.isEmpty()) {
                out.addAll(fallbackRows(candidateId, c, cutoff));
            }

            String lastOffer = null;
            for (Event ev : offerEvents.getOrDefault(candidateId, List.of())) {
                String status = ev.fields.get("status");
                if (status == null || status.equals(lastOffer) || !ev.at.isBefore(cutoff)) {
                    continue;
                }
                lastOffer = status;
                out.add(row(candidateId, CandidateHistoryEntity.CATEGORY_OFFER, status, null, offerDetail(status, ev), ev));
            }
        }
        candidateHistoryRepository.saveAll(out);
        return out.size();
    }

    private List<Event> loadEvents(String entityType, List<String> fields) {
        Map<UUID, Event> byEvent = new LinkedHashMap<>();
        String in = String.join(",", fields.stream().map(f -> "'" + f + "'").toList());
        jdbcTemplate.query("""
                SELECT event_id, correlation_id, entity_id, occurred_at, actor_id, actor_name, field_name, after_value
                FROM hr.audit_events
                WHERE entity_type = ? AND action <> 'DELETE' AND field_name IN (%s)
                ORDER BY occurred_at, event_id
                """.formatted(in), rs -> {
            UUID eventId = rs.getObject("event_id", UUID.class);
            Event ev = byEvent.computeIfAbsent(eventId, k -> {
                try {
                    Timestamp ts = rs.getTimestamp("occurred_at");
                    return new Event(
                            rs.getObject("entity_id", UUID.class),
                            rs.getObject("correlation_id", UUID.class),
                            ts.toInstant(),
                            rs.getObject("actor_id", UUID.class),
                            rs.getString("actor_name"),
                            new HashMap<>());
                } catch (java.sql.SQLException e) {
                    throw new IllegalStateException(e);
                }
            });
            ev.fields.put(rs.getString("field_name"), rs.getString("after_value"));
        }, entityType);
        return new ArrayList<>(byEvent.values());
    }

    private static Map<UUID, List<Event>> groupByCandidate(List<Event> events,
                                                           java.util.function.Function<UUID, UUID> entityToCandidate) {
        Map<UUID, List<Event>> out = new HashMap<>();
        for (Event ev : events) {
            UUID candidateId = entityToCandidate.apply(ev.entityId);
            if (candidateId == null && ev.fields.get("candidateId") != null) {
                try {
                    candidateId = UUID.fromString(ev.fields.get("candidateId"));
                } catch (IllegalArgumentException ignored) {
                    // not a UUID
                }
            }
            if (candidateId != null) {
                out.computeIfAbsent(candidateId, k -> new ArrayList<>()).add(ev);
            }
        }
        return out;
    }

    /** Round of the schedule save in the same request, else the latest schedule save before this event. */
    private static Integer roundAt(List<Event> rounds, Event ev) {
        Integer sameRequest = null;
        Integer before = null;
        Integer first = null;
        for (Event r : rounds) {
            Integer value = parseInt(r.fields.get("round"));
            if (value == null) {
                continue;
            }
            if (first == null) {
                first = value;
            }
            if (Objects.equals(r.correlationId, ev.correlationId)) {
                sameRequest = value;
            }
            if (!r.at.isAfter(ev.at)) {
                before = value;
            }
        }
        if (sameRequest != null) {
            return sameRequest;
        }
        if (before != null) {
            return before;
        }
        return first != null ? first : 1;
    }

    private static boolean isInterviewStatus(String status) {
        try {
            return CandidateHistoryRecorder.INTERVIEW_STATUSES.contains(CandidateStatus.valueOf(status));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String candidateDetail(String status, Event ev) {
        if (("QUALIFIED".equals(status) || "DISQUALIFIED".equals(status)) && ev.fields.get("finalScore") != null) {
            return "Final score " + plain(ev.fields.get("finalScore"));
        }
        if ("COMPENSATION_SUBMITTED".equals(status) && ev.fields.get("agreedCtc") != null) {
            return "Agreed CTC " + plain(ev.fields.get("agreedCtc"));
        }
        return null;
    }

    private static String offerDetail(String status, Event ev) {
        return switch (status) {
            case "ACCEPTED" -> ev.fields.get("joiningDate") != null ? "Joining date " + ev.fields.get("joiningDate") : null;
            case "SENT" -> ev.fields.get("acceptBeforeDate") != null ? "Accept before " + ev.fields.get("acceptBeforeDate") : null;
            case "SENT_TO_ONBOARDING" -> ev.fields.get("hrmsOnboardingId") != null
                    ? "HRMS onboarding id " + ev.fields.get("hrmsOnboardingId") : null;
            default -> null;
        };
    }

    private List<CandidateHistoryEntity> fallbackRows(UUID candidateId, Map<String, Object> c, Instant cutoff) {
        List<CandidateHistoryEntity> rows = new ArrayList<>();
        UUID createdBy = (UUID) c.get("created_by");
        String createdByName = (String) c.get("created_by_name");
        Instant created = toInstant(c.get("created_date"));
        Instant modified = toInstant(c.get("modified_date"));
        String status = (String) c.get("status");
        if (created != null && created.isBefore(cutoff)) {
            rows.add(CandidateHistoryEntity.builder()
                    .candidateId(candidateId).category(CandidateHistoryEntity.CATEGORY_CANDIDATE)
                    .status("ADDED").occurredAt(created)
                    .actorId(createdBy).actorName(createdByName != null ? createdByName : "System")
                    .source(CandidateHistoryEntity.SOURCE_BACKFILL).build());
        }
        if (status != null && !"ADDED".equals(status) && modified != null && modified.isBefore(cutoff)) {
            rows.add(CandidateHistoryEntity.builder()
                    .candidateId(candidateId).category(CandidateHistoryEntity.CATEGORY_CANDIDATE)
                    .status(status).occurredAt(modified).actorName("System")
                    .detail("Earlier steps were not recorded")
                    .source(CandidateHistoryEntity.SOURCE_BACKFILL).build());
        }
        return rows;
    }

    private static CandidateHistoryEntity row(UUID candidateId, String category, String status, Integer round,
                                              String detail, Event ev) {
        return CandidateHistoryEntity.builder()
                .candidateId(candidateId)
                .category(category)
                .status(status)
                .round(round)
                .detail(detail)
                .occurredAt(ev.at)
                .actorId(ev.actorId)
                .actorName(actorName(ev.actorName))
                .source(CandidateHistoryEntity.SOURCE_BACKFILL)
                .build();
    }

    private static String actorName(String raw) {
        if (raw == null || raw.isBlank() || "anonymous".equals(raw) || "unknown".equals(raw)) {
            return "System";
        }
        return "anonymousUser".equals(raw) ? "Candidate" : raw;
    }

    private static Instant toInstant(Object v) {
        if (v instanceof Timestamp ts) {
            return ts.toLocalDateTime().atZone(IstTime.ZONE).toInstant();
        }
        if (v instanceof java.time.LocalDateTime ldt) {
            return ldt.atZone(IstTime.ZONE).toInstant();
        }
        return null;
    }

    private static Integer parseInt(String v) {
        try {
            return v != null ? Integer.valueOf(v.trim()) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String plain(String v) {
        try {
            return new BigDecimal(v).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return v;
        }
    }

    private record Event(UUID entityId, UUID correlationId, Instant at, UUID actorId, String actorName,
                         Map<String, String> fields) {
    }
}
