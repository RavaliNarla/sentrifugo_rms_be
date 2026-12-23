package com.sentrifugo.rms.recruiterportal.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.util.IstTime;
import com.sentrifugo.rms.db.entity.CandidateEntity;
import com.sentrifugo.rms.db.entity.CandidateHistoryEntity;
import com.sentrifugo.rms.db.entity.CandidateOfferEntity;
import com.sentrifugo.rms.db.entity.CandidateScreeningPackEntity;
import com.sentrifugo.rms.db.entity.InterviewPanelEntity;
import com.sentrifugo.rms.db.entity.InterviewPanelMemberEntity;
import com.sentrifugo.rms.db.entity.InterviewRoundMetaEntity;
import com.sentrifugo.rms.db.entity.InterviewScheduleEntity;
import com.sentrifugo.rms.db.entity.JobPositionEntity;
import com.sentrifugo.rms.db.entity.JobRequisitionEntity;
import com.sentrifugo.rms.db.entity.OfferApprovalHistoryEntity;
import com.sentrifugo.rms.db.entity.OfferTemplateEntity;
import com.sentrifugo.rms.db.entity.PanelMemberScoreEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.repository.CandidateHistoryRepository;
import com.sentrifugo.rms.db.repository.CandidateOfferRepository;
import com.sentrifugo.rms.db.repository.CandidateRepository;
import com.sentrifugo.rms.db.repository.CandidateScreeningDocumentRepository;
import com.sentrifugo.rms.db.repository.CandidateScreeningPackRepository;
import com.sentrifugo.rms.db.repository.InterviewPanelMemberRepository;
import com.sentrifugo.rms.db.repository.InterviewPanelRepository;
import com.sentrifugo.rms.db.repository.InterviewRoundMetaRepository;
import com.sentrifugo.rms.db.repository.InterviewScheduleRepository;
import com.sentrifugo.rms.db.repository.JobPositionRepository;
import com.sentrifugo.rms.db.repository.JobRequisitionRepository;
import com.sentrifugo.rms.db.repository.OfferApprovalHistoryRepository;
import com.sentrifugo.rms.db.repository.OfferTemplateRepository;
import com.sentrifugo.rms.db.repository.PanelMemberScoreRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import com.sentrifugo.rms.recruiterportal.dto.ApprovalScopeRowDTO;
import com.sentrifugo.rms.recruiterportal.dto.CandidateHistoryDTO;
import com.sentrifugo.rms.recruiterportal.dto.OfferApprovalHistoryDTO;
import com.sentrifugo.rms.recruiterportal.dto.PanelMemberScoreViewDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Builds the Candidate History page (U_13) from the journey log plus the live interview / screening / offer rows. */
@Service
@RequiredArgsConstructor
public class CandidateHistoryService {

    private static final Set<String> APPROVAL_OFFER_STATUSES = Set.of(
            "L1_PENDING", "L2_PENDING", "L3_PENDING", "L1_REJECTED", "L2_REJECTED", "L3_REJECTED", "SENT");

    private static final Set<String> TERMINAL_CANDIDATE = Set.of("REJECTED", "DISQUALIFIED", "DOCUMENTS_REJECTED");

    private static final Map<String, String> CANDIDATE_TITLES = Map.ofEntries(
            Map.entry("RESUME_PENDING", "Added (resume pending)"),
            Map.entry("ADDED", "Candidate added"),
            Map.entry("SHORTLISTED", "Shortlisted"),
            Map.entry("REJECTED", "Not shortlisted"),
            Map.entry("ON_HOLD", "Put on hold"),
            Map.entry("INVITE_SENT", "Interview invite sent"),
            Map.entry("SCHEDULED", "Interview invite accepted"),
            Map.entry("DECLINED", "Interview invite declined"),
            Map.entry("QUALIFIED", "Interview cleared"),
            Map.entry("DISQUALIFIED", "Interview not cleared"),
            Map.entry("SENT_TO_ONBOARDING", "Sent to onboarding"),
            Map.entry("DOCUMENT_INVITATION_SENT", "Document submission invite sent"),
            Map.entry("DOCUMENTS_SUBMITTED", "Documents submitted"),
            Map.entry("DOCUMENTS_REJECTED", "Documents rejected"),
            Map.entry("DOCUMENTS_APPROVED", "Documents approved"),
            Map.entry("COMPENSATION_PENDING", "Moved to compensation"),
            Map.entry("COMPENSATION_SUBMITTED", "Compensation submitted"),
            Map.entry("MOVED_TO_OFFER", "Moved to offer pool")
    );

    private static final Map<String, String> OFFER_TITLES = Map.ofEntries(
            Map.entry("GENERATED", "Offer letter initiated"),
            Map.entry("L1_PENDING", "Offer sent for approval"),
            Map.entry("L2_PENDING", "Offer pending at L2"),
            Map.entry("L3_PENDING", "Offer pending at L3"),
            Map.entry("L1_REJECTED", "Offer rejected at L1"),
            Map.entry("L2_REJECTED", "Offer rejected at L2"),
            Map.entry("L3_REJECTED", "Offer rejected at L3"),
            Map.entry("SENT", "Offer approved & sent to candidate"),
            Map.entry("ACCEPTED", "Offer accepted by candidate"),
            Map.entry("REJECTED", "Offer declined by candidate"),
            Map.entry("EXPIRED", "Offer expired"),
            Map.entry("SENT_TO_ONBOARDING", "Sent to HRMS onboarding")
    );

    private final CandidateRepository candidateRepository;
    private final CandidateHistoryRepository candidateHistoryRepository;
    private final JobPositionRepository jobPositionRepository;
    private final JobRequisitionRepository jobRequisitionRepository;
    private final ApprovalScopeSupport approvalScopeSupport;
    private final PlantDataAccess plantDataAccess;
    private final InterviewScheduleRepository interviewScheduleRepository;
    private final InterviewRoundMetaRepository interviewRoundMetaRepository;
    private final InterviewPanelRepository interviewPanelRepository;
    private final InterviewPanelMemberRepository interviewPanelMemberRepository;
    private final PanelMemberScoreRepository panelMemberScoreRepository;
    private final CandidateScreeningPackRepository screeningPackRepository;
    private final CandidateScreeningDocumentRepository screeningDocumentRepository;
    private final CandidateOfferRepository candidateOfferRepository;
    private final OfferApprovalHistoryRepository offerApprovalHistoryRepository;
    private final OfferTemplateRepository offerTemplateRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public CandidateHistoryDTO getHistory(UUID candidateId) {
        CandidateEntity c = candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        plantDataAccess.assertPositionAccessible(c.getPositionId());

        Map<UUID, String> userNames = new HashMap<>();
        List<CandidateHistoryEntity> log = candidateHistoryRepository.findByCandidateIdOrderByOccurredAtAsc(candidateId);
        List<CandidateHistoryEntity> rawCandidateLog = log.stream()
                .filter(h -> CandidateHistoryEntity.CATEGORY_CANDIDATE.equals(h.getCategory())).toList();
        Map<CandidateHistoryEntity, Kind> kinds = classify(rawCandidateLog);
        // Cancellation rows restore an earlier status; they are not real progress for milestones.
        List<CandidateHistoryEntity> candidateLog = rawCandidateLog.stream()
                .filter(h -> kinds.get(h) != Kind.CANCELLED).toList();
        List<CandidateHistoryEntity> offerLog = log.stream()
                .filter(h -> CandidateHistoryEntity.CATEGORY_OFFER.equals(h.getCategory())).toList();

        ApprovalScopeRowDTO ctx = context(c);
        Map<Integer, String> roundNames = new HashMap<>();
        List<CandidateHistoryDTO.Round> rounds = buildRounds(c, rawCandidateLog, kinds, roundNames, userNames);
        CandidateOfferEntity offerEntity = candidateOfferRepository.findByCandidateId(candidateId).orElse(null);
        List<OfferApprovalHistoryEntity> approvalsDesc = offerEntity == null ? List.of()
                : offerApprovalHistoryRepository.findByOfferIdOrderByCreatedDateDesc(offerEntity.getId());
        CandidateHistoryDTO.Offer offer = buildOffer(offerEntity, approvalsDesc, offerLog, userNames);
        CandidateHistoryDTO.Screening screening = buildScreening(candidateId, candidateLog, userNames);
        List<CandidateHistoryDTO.Event> timeline = buildTimeline(rawCandidateLog, kinds, offerLog, approvalsDesc, roundNames);

        Instant addedAt = candidateLog.stream()
                .filter(h -> "ADDED".equals(h.getStatus()) || "RESUME_PENDING".equals(h.getStatus()))
                .map(CandidateHistoryEntity::getOccurredAt).findFirst()
                .orElse(toInstant(c.getCreatedDate()));

        return CandidateHistoryDTO.builder()
                .candidateId(c.getId())
                .name(c.getName())
                .email(c.getEmail())
                .phone(c.getPhone())
                .gender(c.getGenderName())
                .dateOfBirth(c.getDateOfBirth())
                .photoUrl(c.getPhotoUrl())
                .resumeUrl(c.getResumeUrl())
                .idProofUrl(c.getIdProofUrl())
                .status(c.getStatus() != null ? c.getStatus().name() : null)
                .statusLabel(currentStatusLabel(c, offerEntity, rounds))
                .requisitionCode(ctx != null ? ctx.getRequisitionCode() : null)
                .requisitionTitle(ctx != null ? ctx.getRequisitionTitle() : null)
                .positionTitle(ctx != null ? ctx.getPositionTitleName() : null)
                .locationName(ctx != null ? ctx.getLocationName() : null)
                .departmentName(ctx != null ? firstNonBlank(ctx.getDepartmentName(), ctx.getRequisitionDepartmentName()) : null)
                .addedAt(addedAt)
                .addedBy(userName(c.getCreatedBy(), userNames))
                .recordedFrom(log.isEmpty() ? null : log.get(0).getOccurredAt())
                .milestones(buildMilestones(c, candidateLog, offerLog, approvalsDesc, offerEntity, screening, addedAt, userNames))
                .timeline(timeline)
                .rounds(rounds)
                .screening(screening)
                .compensation(buildCompensation(c))
                .offer(offer)
                .build();
    }

    private ApprovalScopeRowDTO context(CandidateEntity c) {
        JobPositionEntity pos = c.getPositionId() != null ? jobPositionRepository.findById(c.getPositionId()).orElse(null) : null;
        UUID reqId = c.getRequisitionId() != null ? c.getRequisitionId() : (pos != null ? pos.getRequisitionId() : null);
        JobRequisitionEntity req = reqId != null ? jobRequisitionRepository.findById(reqId).orElse(null) : null;
        if (req == null && pos == null) {
            return null;
        }
        return approvalScopeSupport.rowFor(req, pos);
    }

    // ---------------------------------------------------------------- interviews

    private enum Kind { NORMAL, REINVITE, CANCELLED }

    private static final Set<String> INVITE_OPEN = Set.of("INVITE_SENT", "SCHEDULED", "DECLINED");

    /**
     * Cancelling an invite rolls the candidate back (R1 → SHORTLISTED, R{n} → R{n-1} QUALIFIED); those rows are
     * CANCELLED, not progress. A second INVITE_SENT for a round already invited is a re-invite / reschedule.
     */
    private static Map<CandidateHistoryEntity, Kind> classify(List<CandidateHistoryEntity> log) {
        Map<CandidateHistoryEntity, Kind> out = new java.util.IdentityHashMap<>();
        Set<Integer> invitedRounds = new HashSet<>();
        CandidateHistoryEntity prev = null;
        for (CandidateHistoryEntity h : log) {
            Kind k = Kind.NORMAL;
            if (prev != null && prev.getRound() != null && INVITE_OPEN.contains(prev.getStatus())) {
                boolean backToEarlierRound = h.getRound() != null && h.getRound() < prev.getRound();
                boolean backToShortlist = "SHORTLISTED".equals(h.getStatus()) && prev.getRound() <= 1;
                if (backToEarlierRound || backToShortlist) {
                    k = Kind.CANCELLED;
                    invitedRounds.remove(prev.getRound());
                }
            }
            if (k == Kind.NORMAL && "INVITE_SENT".equals(h.getStatus()) && h.getRound() != null
                    && !invitedRounds.add(h.getRound())) {
                k = Kind.REINVITE;
            }
            out.put(h, k);
            prev = h;
        }
        return out;
    }

    private List<CandidateHistoryDTO.Round> buildRounds(CandidateEntity c, List<CandidateHistoryEntity> rawLog,
                                                        Map<CandidateHistoryEntity, Kind> kinds,
                                                        Map<Integer, String> roundNamesOut, Map<UUID, String> userNames) {
        UUID candidateId = c.getId();
        List<CandidateHistoryEntity> candidateLog = rawLog.stream().filter(h -> kinds.get(h) != Kind.CANCELLED).toList();
        Map<Integer, CandidateHistoryEntity> cancelledRounds = new HashMap<>();
        for (int i = 1; i < rawLog.size(); i++) {
            CandidateHistoryEntity h = rawLog.get(i);
            CandidateHistoryEntity prev = rawLog.get(i - 1);
            if (kinds.get(h) == Kind.CANCELLED && prev.getRound() != null) {
                cancelledRounds.put(prev.getRound(), h);
            } else if (h.getRound() != null && kinds.get(h) != Kind.CANCELLED) {
                cancelledRounds.remove(h.getRound());
            }
        }
        Map<Integer, InterviewRoundMetaEntity> metas = interviewRoundMetaRepository.findByCandidateId(candidateId).stream()
                .filter(m -> m.getRound() != null)
                .collect(Collectors.toMap(InterviewRoundMetaEntity::getRound, m -> m, (a, b) -> a));
        InterviewScheduleEntity schedule = interviewScheduleRepository.findByCandidateId(candidateId).orElse(null);
        Map<Integer, List<PanelMemberScoreEntity>> scoresByRound = panelMemberScoreRepository.findByCandidateId(candidateId).stream()
                .collect(Collectors.groupingBy(s -> s.getRound() != null ? s.getRound() : 1));
        Map<Integer, List<CandidateHistoryEntity>> logByRound = candidateLog.stream()
                .filter(h -> h.getRound() != null)
                .collect(Collectors.groupingBy(CandidateHistoryEntity::getRound));

        Set<Integer> roundNumbers = new java.util.TreeSet<>();
        roundNumbers.addAll(metas.keySet());
        roundNumbers.addAll(scoresByRound.keySet());
        roundNumbers.addAll(logByRound.keySet());
        Integer liveRound = schedule != null ? (schedule.getRound() != null ? schedule.getRound() : 1) : null;
        if (liveRound != null) {
            roundNumbers.add(liveRound);
        }

        Set<UUID> userIds = new HashSet<>();
        scoresByRound.values().forEach(list -> list.forEach(s -> userIds.add(s.getPanelMemberId())));
        cacheUsers(userIds, userNames);

        Map<UUID, String> panelNames = new HashMap<>();
        Map<UUID, List<String>> panelMembers = new HashMap<>();
        List<CandidateHistoryDTO.Round> out = new ArrayList<>();
        for (Integer r : roundNumbers) {
            InterviewRoundMetaEntity meta = metas.get(r);
            boolean live = Objects.equals(r, liveRound);
            UUID panelId = meta != null && meta.getPanelId() != null ? meta.getPanelId()
                    : (live ? schedule.getPanelId() : null);
            String roundName = firstNonBlank(meta != null ? meta.getRoundName() : null, live ? schedule.getRoundName() : null);
            if (roundName != null) {
                roundNamesOut.put(r, roundName);
            }

            List<CandidateHistoryEntity> events = logByRound.getOrDefault(r, List.of());
            Instant invitedAt = firstAt(events, "INVITE_SENT");
            Instant respondedAt = lastAt(events, s -> s.equals("SCHEDULED") || s.equals("DECLINED"));
            CandidateHistoryEntity outcome = cancelledRounds.containsKey(r) ? cancelledRounds.get(r)
                    : (events.isEmpty() ? null : events.get(events.size() - 1));
            String outcomeStatus = cancelledRounds.containsKey(r) ? "CANCELLED" : (outcome != null ? outcome.getStatus() : null);
            if (live && invitedAt == null && schedule.getInviteSentAt() != null) {
                invitedAt = toInstant(schedule.getInviteSentAt());
            }
            if (live && respondedAt == null && schedule.getInviteRespondedAt() != null) {
                respondedAt = toInstant(schedule.getInviteRespondedAt());
            }

            List<PanelMemberScoreEntity> roundScores = scoresByRound.getOrDefault(r, List.of());
            List<PanelMemberScoreViewDTO> scores = roundScores.stream()
                    .sorted(Comparator.comparing(s -> userNames.getOrDefault(s.getPanelMemberId(), "Interviewer"),
                            String.CASE_INSENSITIVE_ORDER))
                    .map(s -> PanelMemberScoreViewDTO.builder()
                            .interviewerName(userNames.getOrDefault(s.getPanelMemberId(), "Interviewer"))
                            .score(s.getScore())
                            .rationale(s.getRationale())
                            .decision(s.getDecision())
                            .competencyRatings(parseCompetency(s.getCompetencyJson()))
                            .keyObservations(s.getKeyObservations())
                            .build())
                    .toList();
            BigDecimal average = roundScores.isEmpty() ? null : roundScores.stream()
                    .map(PanelMemberScoreEntity::getScore).filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(roundScores.size()), 2, RoundingMode.HALF_UP);

            out.add(CandidateHistoryDTO.Round.builder()
                    .round(r)
                    .roundName(roundName)
                    .panelName(panelId == null ? null : panelNames.computeIfAbsent(panelId, id ->
                            interviewPanelRepository.findById(id).map(InterviewPanelEntity::getName).orElse(null)))
                    .panelMembers(panelId == null ? List.of() : panelMembers.computeIfAbsent(panelId, this::memberNames))
                    .interviewDate(meta != null && meta.getInterviewDate() != null ? meta.getInterviewDate()
                            : (live ? schedule.getInterviewDate() : null))
                    .startTime(meta != null && meta.getStartTime() != null ? meta.getStartTime() : (live ? schedule.getStartTime() : null))
                    .endTime(meta != null && meta.getEndTime() != null ? meta.getEndTime() : (live ? schedule.getEndTime() : null))
                    .durationMinutes(meta != null && meta.getDurationMinutes() != null ? meta.getDurationMinutes()
                            : (live ? schedule.getDurationMinutes() : null))
                    .interviewMode(firstNonBlank(meta != null ? meta.getInterviewMode() : null,
                            live && schedule.getInterviewMode() != null ? schedule.getInterviewMode().name() : null))
                    .interviewLocationName(live ? schedule.getInterviewLocationName() : null)
                    .meetingLink(live ? schedule.getMeetingLink() : null)
                    .venueAddress(live ? schedule.getVenueAddress() : null)
                    .invitedAt(invitedAt)
                    .respondedAt(respondedAt)
                    .outcome(outcomeStatus != null ? outcomeStatus : (scores.isEmpty() ? null : "SCHEDULED"))
                    .outcomeAt(outcome != null ? outcome.getOccurredAt() : null)
                    .averageScore(average)
                    .scores(scores)
                    .build());
        }
        return out;
    }

    private List<String> memberNames(UUID panelId) {
        List<UUID> ids = interviewPanelMemberRepository.findByPanelId(panelId).stream()
                .map(InterviewPanelMemberEntity::getUserId).toList();
        return userRepository.findAllById(ids).stream().map(UserEntity::getName).filter(Objects::nonNull)
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private Map<String, Integer> parseCompetency(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Integer>>() { });
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- screening / compensation / offer

    private CandidateHistoryDTO.Screening buildScreening(UUID candidateId, List<CandidateHistoryEntity> candidateLog,
                                                         Map<UUID, String> userNames) {
        CandidateScreeningPackEntity pack = screeningPackRepository.findByCandidateId(candidateId).orElse(null);
        Instant invited = lastAt(candidateLog, s -> s.equals("DOCUMENT_INVITATION_SENT"));
        Instant submitted = lastAt(candidateLog, s -> s.equals("DOCUMENTS_SUBMITTED"));
        CandidateHistoryEntity review = lastWhere(candidateLog, s -> s.equals("DOCUMENTS_APPROVED") || s.equals("DOCUMENTS_REJECTED"));
        if (pack == null && invited == null && submitted == null && review == null) {
            return null;
        }
        String status = lastWhere(candidateLog, s -> s.startsWith("DOCUMENT")) != null
                ? lastWhere(candidateLog, s -> s.startsWith("DOCUMENT")).getStatus() : null;
        return CandidateHistoryDTO.Screening.builder()
                .packAvailable(pack != null)
                .invitedAt(pack != null && pack.getInvitedAt() != null ? toInstant(pack.getInvitedAt()) : invited)
                .submittedAt(pack != null && pack.getSubmittedAt() != null ? toInstant(pack.getSubmittedAt()) : submitted)
                .reviewedAt(pack != null && pack.getReviewedAt() != null ? toInstant(pack.getReviewedAt())
                        : (review != null ? review.getOccurredAt() : null))
                .reviewedBy(pack != null && pack.getReviewedBy() != null ? userName(pack.getReviewedBy(), userNames)
                        : (review != null ? review.getActorName() : null))
                .documentCount(pack != null ? screeningDocumentRepository.findByPackIdOrderByDocKeyAscSlotIndexAsc(pack.getId()).size() : null)
                .status(status)
                .build();
    }

    private static CandidateHistoryDTO.Compensation buildCompensation(CandidateEntity c) {
        if (c.getCurrentCtc() == null && c.getExpectedCtc() == null && c.getFixedPay() == null
                && c.getVariablePay() == null && c.getBonus() == null && c.getAgreedCtc() == null
                && (c.getCompensationComments() == null || c.getCompensationComments().isBlank())) {
            return null;
        }
        return CandidateHistoryDTO.Compensation.builder()
                .currentCtc(c.getCurrentCtc())
                .expectedCtc(c.getExpectedCtc())
                .fixedPay(c.getFixedPay())
                .variablePay(c.getVariablePay())
                .bonus(c.getBonus())
                .agreedCtc(c.getAgreedCtc())
                .comments(c.getCompensationComments())
                .build();
    }

    private CandidateHistoryDTO.Offer buildOffer(CandidateOfferEntity o, List<OfferApprovalHistoryEntity> approvalsDesc,
                                                 List<CandidateHistoryEntity> offerLog, Map<UUID, String> userNames) {
        if (o == null) {
            return null;
        }
        List<String> labels = ApprovalHistoryFormatter.formatDesc(approvalsDesc, OfferApprovalHistoryEntity::getStatus);
        List<OfferApprovalHistoryDTO> history = new ArrayList<>(approvalsDesc.size());
        for (int i = 0; i < approvalsDesc.size(); i++) {
            OfferApprovalHistoryEntity h = approvalsDesc.get(i);
            history.add(OfferApprovalHistoryDTO.builder()
                    .id(h.getId())
                    .approverName(h.getApproverName())
                    .approvalDate(h.getOccurredAt() != null ? h.getOccurredAt() : toInstant(h.getCreatedDate()))
                    .status(labels.get(i))
                    .comments(h.getComments())
                    .build());
        }
        CandidateHistoryEntity generated = lastWhere(offerLog, "GENERATED"::equals);
        Instant initiatedAt = offerLog.isEmpty() ? toInstant(o.getCreatedDate()) : offerLog.get(0).getOccurredAt();
        return CandidateHistoryDTO.Offer.builder()
                .offerId(o.getId())
                .status(o.getStatus() != null ? o.getStatus().name() : null)
                .statusLabel(o.getStatus() != null ? OFFER_TITLES.getOrDefault(o.getStatus().name(), o.getStatus().name()) : null)
                .templateName(o.getTemplateId() == null ? null
                        : offerTemplateRepository.findById(o.getTemplateId()).map(OfferTemplateEntity::getName).orElse(null))
                .initiatedAt(initiatedAt)
                .initiatedBy(generated != null ? generated.getActorName() : userName(o.getCreatedBy(), userNames))
                .sentAt(toInstant(o.getSentDate()))
                .decidedAt(toInstant(o.getDecidedDate()))
                .acceptBeforeDate(o.getAcceptBeforeDate())
                .joiningDate(o.getJoiningDate())
                .offerFileUrl(o.getOfferFileUrl())
                .hrmsOnboardingId(o.getHrmsOnboardingId())
                .approvalHistory(history)
                .build();
    }

    // ---------------------------------------------------------------- timeline

    private List<CandidateHistoryDTO.Event> buildTimeline(List<CandidateHistoryEntity> candidateLog,
                                                          Map<CandidateHistoryEntity, Kind> kinds,
                                                          List<CandidateHistoryEntity> offerLog,
                                                          List<OfferApprovalHistoryEntity> approvalsDesc,
                                                          Map<Integer, String> roundNames) {
        List<CandidateHistoryDTO.Event> events = new ArrayList<>();
        CandidateHistoryEntity prev = null;
        for (CandidateHistoryEntity h : candidateLog) {
            Kind kind = kinds.getOrDefault(h, Kind.NORMAL);
            String title = CANDIDATE_TITLES.getOrDefault(h.getStatus(), h.getStatus().replace('_', ' '));
            String detail = h.getDetail();
            Integer round = h.getRound();
            String category = candidateCategory(h.getStatus());
            String tone = tone(h.getStatus());
            if (kind == Kind.CANCELLED && prev != null) {
                round = prev.getRound();
                category = "INTERVIEW";
                tone = "warning";
                title = "Interview invite cancelled";
                detail = "SHORTLISTED".equals(h.getStatus())
                        ? "Candidate returned to Shortlisted"
                        : "Candidate returned to R" + h.getRound() + " " + title(h.getStatus()).toLowerCase();
            } else if (kind == Kind.REINVITE) {
                title = "Interview invite re-sent (rescheduled)";
            }
            events.add(CandidateHistoryDTO.Event.builder()
                    .at(h.getOccurredAt())
                    .category(category)
                    .status(h.getStatus())
                    .title(title)
                    .detail(detail)
                    .actor(h.getActorName())
                    .round(round)
                    .roundName(round != null ? roundNames.get(round) : null)
                    .tone(tone)
                    .build());
            prev = h;
        }
        boolean haveApprovals = !approvalsDesc.isEmpty();
        for (CandidateHistoryEntity h : offerLog) {
            if (haveApprovals && APPROVAL_OFFER_STATUSES.contains(h.getStatus())) {
                continue;
            }
            events.add(CandidateHistoryDTO.Event.builder()
                    .at(h.getOccurredAt())
                    .category("OFFER")
                    .status(h.getStatus())
                    .title(OFFER_TITLES.getOrDefault(h.getStatus(), h.getStatus().replace('_', ' ')))
                    .detail(h.getDetail())
                    .actor(h.getActorName())
                    .tone(offerTone(h.getStatus()))
                    .build());
        }
        List<String> labels = ApprovalHistoryFormatter.formatDesc(approvalsDesc, OfferApprovalHistoryEntity::getStatus);
        for (int i = 0; i < approvalsDesc.size(); i++) {
            OfferApprovalHistoryEntity h = approvalsDesc.get(i);
            events.add(CandidateHistoryDTO.Event.builder()
                    .at(h.getOccurredAt() != null ? h.getOccurredAt() : toInstant(h.getCreatedDate()))
                    .category("APPROVAL")
                    .status(h.getStatus())
                    .title("Offer approval: " + labels.get(i))
                    .comments(h.getComments())
                    .actor(h.getApproverName())
                    .tone(offerTone(h.getStatus()))
                    .build());
        }
        events.sort(Comparator.comparing(CandidateHistoryDTO.Event::getAt, Comparator.nullsFirst(Comparator.naturalOrder())));
        return events;
    }

    private static String title(String status) {
        return CANDIDATE_TITLES.getOrDefault(status, status.replace('_', ' '));
    }

    private static String candidateCategory(String status) {
        return switch (status) {
            case "INVITE_SENT", "SCHEDULED", "DECLINED", "QUALIFIED", "DISQUALIFIED" -> "INTERVIEW";
            case "DOCUMENT_INVITATION_SENT", "DOCUMENTS_SUBMITTED", "DOCUMENTS_REJECTED", "DOCUMENTS_APPROVED" -> "DOCUMENTS";
            case "COMPENSATION_PENDING", "COMPENSATION_SUBMITTED" -> "COMPENSATION";
            case "MOVED_TO_OFFER", "SENT_TO_ONBOARDING" -> "OFFER";
            default -> "CANDIDATE";
        };
    }

    private static String tone(String status) {
        return switch (status) {
            case "REJECTED", "DECLINED", "DISQUALIFIED", "DOCUMENTS_REJECTED" -> "danger";
            case "ON_HOLD", "RESUME_PENDING" -> "warning";
            case "SHORTLISTED", "QUALIFIED", "DOCUMENTS_APPROVED", "COMPENSATION_SUBMITTED", "MOVED_TO_OFFER",
                 "SENT_TO_ONBOARDING" -> "success";
            case "ADDED" -> "neutral";
            default -> "info";
        };
    }

    private static String offerTone(String status) {
        if (status == null) {
            return "info";
        }
        if (status.endsWith("_REJECTED") || status.equals("REJECTED") || status.equals("EXPIRED")) {
            return "danger";
        }
        if (status.equals("SENT") || status.equals("ACCEPTED") || status.equals("SENT_TO_ONBOARDING")) {
            return "success";
        }
        return "info";
    }

    // ---------------------------------------------------------------- milestones

    private List<CandidateHistoryDTO.Milestone> buildMilestones(CandidateEntity c,
                                                                List<CandidateHistoryEntity> candidateLog,
                                                                List<CandidateHistoryEntity> offerLog,
                                                                List<OfferApprovalHistoryEntity> approvalsDesc,
                                                                CandidateOfferEntity offer,
                                                                CandidateHistoryDTO.Screening screening,
                                                                Instant addedAt,
                                                                Map<UUID, String> userNames) {
        List<CandidateHistoryDTO.Milestone> out = new ArrayList<>();
        CandidateHistoryEntity added = firstWhere(candidateLog, s -> s.equals("ADDED") || s.equals("RESUME_PENDING"));
        out.add(done("ADDED", "Added", addedAt,
                added != null ? added.getActorName() : userName(c.getCreatedBy(), userNames), null));

        out.add(fromLog("SHORTLISTED", "Shortlisted", firstWhere(candidateLog, "SHORTLISTED"::equals)));
        out.add(fromLog("INTERVIEW_INVITED", "Interview invited", firstWhere(candidateLog, "INVITE_SENT"::equals)));

        CandidateHistoryEntity interviewed = lastWhere(candidateLog, s -> s.equals("QUALIFIED") || s.equals("DISQUALIFIED"));
        CandidateHistoryDTO.Milestone interviewedMs = fromLog("INTERVIEWED", "Interviewed", interviewed);
        if (interviewed != null) {
            String result = "QUALIFIED".equals(interviewed.getStatus()) ? "Cleared" : "Not cleared";
            interviewedMs.setDetail(result + (interviewed.getRound() != null ? " · R" + interviewed.getRound() : "")
                    + (interviewed.getDetail() != null ? " · " + interviewed.getDetail() : ""));
        }
        out.add(interviewedMs);

        CandidateHistoryEntity docsInvited = firstWhere(candidateLog, "DOCUMENT_INVITATION_SENT"::equals);
        CandidateHistoryEntity docsSubmitted = lastWhere(candidateLog, "DOCUMENTS_SUBMITTED"::equals);
        CandidateHistoryEntity docsReviewed = lastWhere(candidateLog, s -> s.equals("DOCUMENTS_APPROVED") || s.equals("DOCUMENTS_REJECTED"));
        out.add(fromLogOr("DOCS_REQUESTED", "Documents requested", docsInvited, screening != null ? screening.getInvitedAt() : null));
        out.add(fromLogOr("DOCS_SUBMITTED", "Documents submitted", docsSubmitted, screening != null ? screening.getSubmittedAt() : null));
        CandidateHistoryDTO.Milestone reviewed = fromLog("DOCS_REVIEWED", "Documents verified", docsReviewed);
        if (docsReviewed != null) {
            reviewed.setDetail("DOCUMENTS_APPROVED".equals(docsReviewed.getStatus()) ? "Approved" : "Rejected");
        }
        out.add(reviewed);

        CandidateHistoryDTO.Milestone comp = fromLog("COMPENSATION", "Compensation agreed",
                lastWhere(candidateLog, "COMPENSATION_SUBMITTED"::equals));
        out.add(comp);

        CandidateHistoryEntity generated = firstWhere(offerLog, "GENERATED"::equals);
        CandidateHistoryDTO.Milestone initiated = fromLog("OFFER_INITIATED", "Offer initiated", generated);
        if (generated == null && offer != null) {
            initiated = done("OFFER_INITIATED", "Offer initiated", toInstant(offer.getCreatedDate()),
                    userName(offer.getCreatedBy(), userNames), null);
        }
        out.add(initiated);

        OfferApprovalHistoryEntity finalApproval = approvalsDesc.stream()
                .filter(h -> "SENT".equals(h.getStatus())).findFirst().orElse(null);
        CandidateHistoryDTO.Milestone approved;
        if (finalApproval != null) {
            approved = done("OFFER_APPROVED", "Final offer approved & sent",
                    finalApproval.getOccurredAt() != null ? finalApproval.getOccurredAt() : toInstant(finalApproval.getCreatedDate()),
                    finalApproval.getApproverName(), null);
        } else {
            approved = fromLog("OFFER_APPROVED", "Final offer approved & sent", firstWhere(offerLog, "SENT"::equals));
            if (approved.getAt() == null && offer != null && offer.getSentDate() != null) {
                approved = done("OFFER_APPROVED", "Final offer approved & sent", toInstant(offer.getSentDate()), null, null);
            }
        }
        out.add(approved);

        CandidateHistoryEntity decision = lastWhere(offerLog, s -> s.equals("ACCEPTED") || s.equals("REJECTED") || s.equals("EXPIRED"));
        CandidateHistoryDTO.Milestone decided = fromLog("OFFER_DECISION", "Offer accepted", decision);
        if (decision != null && !"ACCEPTED".equals(decision.getStatus())) {
            decided.setLabel("REJECTED".equals(decision.getStatus()) ? "Offer declined" : "Offer expired");
        } else if (decision == null && offer != null && offer.getDecidedDate() != null && offer.getStatus() != null) {
            decided = done("OFFER_DECISION", "Offer " + offer.getStatus().name().toLowerCase().replace('_', ' '),
                    toInstant(offer.getDecidedDate()), "Candidate", null);
        }
        out.add(decided);

        CandidateHistoryEntity onboarding = firstWhere(offerLog, "SENT_TO_ONBOARDING"::equals);
        if (onboarding == null) {
            onboarding = firstWhere(candidateLog, "SENT_TO_ONBOARDING"::equals);
        }
        out.add(fromLog("ONBOARDING", "Sent to onboarding", onboarding));

        markSkipped(out, c, offer);
        return out;
    }

    /** Steps after the furthest reached one stay PENDING; unreached steps before it become SKIPPED. */
    private static void markSkipped(List<CandidateHistoryDTO.Milestone> out, CandidateEntity c, CandidateOfferEntity offer) {
        int furthest = -1;
        for (int i = 0; i < out.size(); i++) {
            if (out.get(i).getAt() != null) {
                furthest = i;
            }
        }
        for (int i = 0; i < out.size(); i++) {
            CandidateHistoryDTO.Milestone m = out.get(i);
            if (m.getAt() != null) {
                m.setState("DONE");
            } else {
                m.setState(i < furthest ? "SKIPPED" : "PENDING");
            }
        }
        boolean ended = (c.getStatus() != null && TERMINAL_CANDIDATE.contains(c.getStatus().name()))
                || (offer != null && offer.getStatus() != null
                && Set.of("REJECTED", "EXPIRED").contains(offer.getStatus().name()));
        if (ended) {
            for (CandidateHistoryDTO.Milestone m : out) {
                if ("PENDING".equals(m.getState())) {
                    m.setState("SKIPPED");
                }
            }
        }
    }

    private static CandidateHistoryDTO.Milestone done(String key, String label, Instant at, String actor, String detail) {
        return CandidateHistoryDTO.Milestone.builder().key(key).label(label).at(at).actor(actor).detail(detail).build();
    }

    private static CandidateHistoryDTO.Milestone fromLog(String key, String label, CandidateHistoryEntity h) {
        return CandidateHistoryDTO.Milestone.builder()
                .key(key).label(label)
                .at(h != null ? h.getOccurredAt() : null)
                .actor(h != null ? h.getActorName() : null)
                .detail(h != null ? h.getDetail() : null)
                .build();
    }

    private static CandidateHistoryDTO.Milestone fromLogOr(String key, String label, CandidateHistoryEntity h, Instant fallback) {
        CandidateHistoryDTO.Milestone m = fromLog(key, label, h);
        if (m.getAt() == null) {
            m.setAt(fallback);
        }
        return m;
    }

    // ---------------------------------------------------------------- helpers

    private static String currentStatusLabel(CandidateEntity c, CandidateOfferEntity offer, List<CandidateHistoryDTO.Round> rounds) {
        if (c.getStatus() == null) {
            return null;
        }
        String s = c.getStatus().name();
        if ("MOVED_TO_OFFER".equals(s) && offer != null && offer.getStatus() != null) {
            return OFFER_TITLES.getOrDefault(offer.getStatus().name(), s);
        }
        String base = CANDIDATE_TITLES.getOrDefault(s, s.replace('_', ' '));
        if (Set.of("INVITE_SENT", "SCHEDULED", "DECLINED", "QUALIFIED", "DISQUALIFIED").contains(s) && !rounds.isEmpty()) {
            return "R" + rounds.get(rounds.size() - 1).getRound() + " · " + base;
        }
        return base;
    }

    private static CandidateHistoryEntity firstWhere(List<CandidateHistoryEntity> log, Predicate<String> status) {
        return log.stream().filter(h -> status.test(h.getStatus())).findFirst().orElse(null);
    }

    private static CandidateHistoryEntity lastWhere(List<CandidateHistoryEntity> log, Predicate<String> status) {
        CandidateHistoryEntity last = null;
        for (CandidateHistoryEntity h : log) {
            if (status.test(h.getStatus())) {
                last = h;
            }
        }
        return last;
    }

    private static Instant firstAt(List<CandidateHistoryEntity> log, String status) {
        CandidateHistoryEntity h = firstWhere(log, status::equals);
        return h != null ? h.getOccurredAt() : null;
    }

    private static Instant lastAt(List<CandidateHistoryEntity> log, Predicate<String> status) {
        CandidateHistoryEntity h = lastWhere(log, status);
        return h != null ? h.getOccurredAt() : null;
    }

    private void cacheUsers(Collection<UUID> ids, Map<UUID, String> cache) {
        List<UUID> missing = ids.stream().filter(Objects::nonNull).filter(id -> !cache.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            userRepository.findAllById(missing).forEach(u -> cache.put(u.getId(), u.getName()));
        }
    }

    private String userName(UUID id, Map<UUID, String> cache) {
        if (id == null) {
            return null;
        }
        cacheUsers(List.of(id), cache);
        return cache.get(id);
    }

    private static Instant toInstant(LocalDateTime t) {
        return t == null ? null : t.atZone(IstTime.ZONE).toInstant();
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return b != null && !b.isBlank() ? b : null;
    }
}
