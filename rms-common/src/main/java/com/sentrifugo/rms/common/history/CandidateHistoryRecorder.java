package com.sentrifugo.rms.common.history;

import com.sentrifugo.rms.db.audit.AuditHook;
import com.sentrifugo.rms.db.audit.AuditHooks;
import com.sentrifugo.rms.db.entity.CandidateEntity;
import com.sentrifugo.rms.db.entity.CandidateHistoryEntity;
import com.sentrifugo.rms.db.entity.CandidateOfferEntity;
import com.sentrifugo.rms.db.entity.InterviewScheduleEntity;
import com.sentrifugo.rms.db.enums.CandidateStatus;
import com.sentrifugo.rms.db.repository.CandidateHistoryRepository;
import com.sentrifugo.rms.db.repository.InterviewScheduleRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Writes {@code recruitment.candidate_history} whenever a candidate or its offer reaches a status (U_13).
 * Hooked into the same JPA lifecycle bridge as {@code AuditService}, so every code path is covered.
 * Rows are written after commit; a save that leaves the status (and round) unchanged writes nothing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CandidateHistoryRecorder implements AuditHook {

    public static final Set<CandidateStatus> INTERVIEW_STATUSES = Set.of(
            CandidateStatus.INVITE_SENT,
            CandidateStatus.SCHEDULED,
            CandidateStatus.DECLINED,
            CandidateStatus.QUALIFIED,
            CandidateStatus.DISQUALIFIED
    );

    private final CandidateHistoryRepository candidateHistoryRepository;
    private final InterviewScheduleRepository interviewScheduleRepository;
    private final UserRepository userRepository;
    private final PlatformTransactionManager transactionManager;

    private TransactionTemplate requiresNewTx;

    @PostConstruct
    void registerHook() {
        requiresNewTx = new TransactionTemplate(transactionManager);
        requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        AuditHooks.register(this);
    }

    @Override
    public void onCreate(Object entity, Map<String, Object> after) {
        capture(entity);
    }

    @Override
    public void onUpdate(Object entity, Map<String, Object> before, Map<String, Object> after) {
        capture(entity);
    }

    @Override
    public void onDelete(Object entity, Map<String, Object> before) {
        // History is append-only; deletes of live rows don't erase what already happened.
    }

    private void capture(Object entity) {
        Pending pending = null;
        if (entity instanceof CandidateEntity c && c.getId() != null && c.getStatus() != null) {
            pending = new Pending(c.getId(), CandidateHistoryEntity.CATEGORY_CANDIDATE, c.getStatus().name(),
                    INTERVIEW_STATUSES.contains(c.getStatus()), candidateDetail(c));
        } else if (entity instanceof CandidateOfferEntity o && o.getCandidateId() != null && o.getStatus() != null) {
            pending = new Pending(o.getCandidateId(), CandidateHistoryEntity.CATEGORY_OFFER, o.getStatus().name(),
                    false, offerDetail(o));
        }
        if (pending == null) {
            return;
        }
        Object principal = currentPrincipal();
        Instant at = Instant.now();
        Pending p = pending;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    persistSafe(p, principal, at);
                }
            });
        } else {
            persistSafe(p, principal, at);
        }
    }

    private void persistSafe(Pending p, Object principal, Instant at) {
        try {
            requiresNewTx.executeWithoutResult(status -> {
                Actor actor = resolveActor(principal);
                Integer round = null;
                if (p.interview()) {
                    round = interviewScheduleRepository.findByCandidateId(p.candidateId())
                            .map(InterviewScheduleEntity::getRound)
                            .map(r -> r != null ? r : 1)
                            .orElse(1);
                }
                CandidateHistoryEntity last = candidateHistoryRepository
                        .findFirstByCandidateIdAndCategoryOrderByOccurredAtDesc(p.candidateId(), p.category())
                        .orElse(null);
                if (last != null && p.status().equals(last.getStatus()) && Objects.equals(round, last.getRound())) {
                    return;
                }
                candidateHistoryRepository.save(CandidateHistoryEntity.builder()
                        .candidateId(p.candidateId())
                        .category(p.category())
                        .status(p.status())
                        .round(round)
                        .detail(p.detail())
                        .occurredAt(at)
                        .actorId(actor.id())
                        .actorName(actor.name())
                        .source(CandidateHistoryEntity.SOURCE_LIVE)
                        .build());
            });
        } catch (Exception e) {
            log.warn("Candidate history write failed for {} {} {}: {}",
                    p.category(), p.candidateId(), p.status(), e.getMessage());
        }
    }

    private static String candidateDetail(CandidateEntity c) {
        CandidateStatus s = c.getStatus();
        if ((s == CandidateStatus.QUALIFIED || s == CandidateStatus.DISQUALIFIED) && c.getFinalScore() != null) {
            return "Final score " + plain(c.getFinalScore());
        }
        if (s == CandidateStatus.COMPENSATION_SUBMITTED && c.getAgreedCtc() != null) {
            return "Agreed CTC " + plain(c.getAgreedCtc());
        }
        return null;
    }

    private static String offerDetail(CandidateOfferEntity o) {
        LocalDate joining = o.getJoiningDate();
        return switch (o.getStatus()) {
            case ACCEPTED -> joining != null ? "Joining date " + joining : null;
            case SENT -> o.getAcceptBeforeDate() != null ? "Accept before " + o.getAcceptBeforeDate() : null;
            case SENT_TO_ONBOARDING -> o.getHrmsOnboardingId() != null ? "HRMS onboarding id " + o.getHrmsOnboardingId() : null;
            default -> null;
        };
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    /** Logged-in user; public candidate links run as anonymousUser; jobs run with no authentication. */
    private static Object currentPrincipal() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            return auth != null ? auth.getPrincipal() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private Actor resolveActor(Object principal) {
        try {
            if (principal == null) {
                return new Actor(null, "System");
            }
            if (principal instanceof UUID id) {
                return userRepository.findById(id)
                        .map(u -> new Actor(u.getId(), u.getName()))
                        .orElse(new Actor(id, null));
            }
            if ("anonymousUser".equals(String.valueOf(principal))) {
                return new Actor(null, "Candidate");
            }
            return new Actor(null, String.valueOf(principal));
        } catch (Exception e) {
            return new Actor(null, "System");
        }
    }

    private record Actor(UUID id, String name) {
    }

    private record Pending(UUID candidateId, String category, String status, boolean interview, String detail) {
    }
}
