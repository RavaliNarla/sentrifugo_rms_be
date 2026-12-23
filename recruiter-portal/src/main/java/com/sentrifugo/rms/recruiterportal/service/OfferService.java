package com.sentrifugo.rms.recruiterportal.service;

import com.sentrifugo.rms.common.approver.ApprovalPath;
import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.service.ApproverRoutingService;
import com.sentrifugo.rms.common.service.FileStorageService;
import com.sentrifugo.rms.common.service.MailService;
import com.sentrifugo.rms.common.service.NotificationService;
import com.sentrifugo.rms.common.service.PdfConverterService;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.*;
import com.sentrifugo.rms.db.enums.ApproverRole;
import com.sentrifugo.rms.db.enums.CandidateStatus;
import com.sentrifugo.rms.db.enums.OfferStatus;
import com.sentrifugo.rms.db.repository.*;
import com.sentrifugo.rms.recruiterportal.dto.ApprovalScopeRowDTO;
import com.sentrifugo.rms.recruiterportal.dto.CandidateOfferDTO;
import com.sentrifugo.rms.recruiterportal.dto.GenerateOfferRequest;
import com.sentrifugo.rms.recruiterportal.dto.OfferApprovalActionRequest;
import com.sentrifugo.rms.recruiterportal.dto.OfferApprovalHistoryDTO;
import com.sentrifugo.rms.recruiterportal.dto.OfferPreviewRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import com.sentrifugo.rms.common.util.IstTime;
import com.sentrifugo.rms.recruiterportal.email.RmsEmailTemplates;

/**
 * Offer letter generation + the retained Offer-Letter approval workflow
 * (Section 12/16 of the requirements doc): Generate (draft) -> Submit for
 * Approval (Plant_13): path by position location — plant L1→L2→Corporate L3; corp L1→L2. Final approve emails candidate.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfferService {

    private static final String OFFER_FOLDER = "offers";

    private final CandidateRepository candidateRepository;
    private final JobPositionRepository jobPositionRepository;
    private final JobRequisitionRepository jobRequisitionRepository;
    private final PositionTitleRepository positionTitleRepository;
    private final DepartmentRepository departmentRepository;
    private final LocationRepository locationRepository;
    private final OfferTemplateRepository offerTemplateRepository;
    private final CandidateOfferRepository candidateOfferRepository;
    private final OfferApprovalHistoryRepository offerApprovalHistoryRepository;
    private final RequisitionApproverRepository requisitionApproverRepository;
    private final UserRepository userRepository;
    private final SpringTemplateEngine templateEngine;
    private final PdfConverterService pdfConverterService;
    private final FileStorageService fileStorageService;
    private final MailService mailService;
    private final SecurityUtils securityUtils;
    private final ApproverRoutingService approverRoutingService;
    private final NotificationService notificationService;
    private final RmsEmailTemplates emailTemplates;
    private final HrmsOnboardingPushService hrmsOnboardingPushService;
    private final PlantDataAccess plantDataAccess;
    private final ApprovalScopeSupport approvalScopeSupport;

    @Value("${app.base.url}")
    private String appBaseUrl;

    @Value("${app.company.name:Sagar Cements Limited}")
    private String companyName;

    /** SCL_41: accepted / sent-to-onboarding / rejected offers are locked from regenerate. */
    private static final List<OfferStatus> TERMINAL = List.of(
            OfferStatus.ACCEPTED, OfferStatus.SENT_TO_ONBOARDING, OfferStatus.REJECTED);

    // An offer already submitted for L1/L2/L3 approval can't be silently regenerated out from under
    // the approver - the recruiter must wait for a decision (or have it rejected) first.
    private static final List<OfferStatus> PENDING_APPROVAL = List.of(
            OfferStatus.L1_PENDING, OfferStatus.L2_PENDING, OfferStatus.L3_PENDING);

    // Offer Approvals screen: statuses visible to each level (UAT_34 location + L3).
    // Approved/sent offers stay visible even after candidate accepts/rejects/expires or moves to onboarding.
    private static final List<OfferStatus> L1_VISIBLE_STATUSES = List.of(
            OfferStatus.L1_PENDING, OfferStatus.L2_PENDING, OfferStatus.L3_PENDING,
            OfferStatus.SENT, OfferStatus.ACCEPTED, OfferStatus.SENT_TO_ONBOARDING,
            OfferStatus.REJECTED, OfferStatus.EXPIRED,
            OfferStatus.L1_REJECTED, OfferStatus.L2_REJECTED, OfferStatus.L3_REJECTED);
    private static final List<OfferStatus> L2_VISIBLE_STATUSES = List.of(
            OfferStatus.L2_PENDING, OfferStatus.L3_PENDING,
            OfferStatus.SENT, OfferStatus.ACCEPTED, OfferStatus.SENT_TO_ONBOARDING,
            OfferStatus.REJECTED, OfferStatus.EXPIRED,
            OfferStatus.L2_REJECTED, OfferStatus.L3_REJECTED);
    private static final List<OfferStatus> L3_VISIBLE_STATUSES = List.of(
            OfferStatus.L3_PENDING,
            OfferStatus.SENT, OfferStatus.ACCEPTED, OfferStatus.SENT_TO_ONBOARDING,
            OfferStatus.REJECTED, OfferStatus.EXPIRED,
            OfferStatus.L3_REJECTED);

    @Transactional
    public List<CandidateOfferDTO> generateOffers(GenerateOfferRequest request) {
        OfferTemplateEntity template = offerTemplateRepository.findById(request.getTemplateId())
                .orElseThrow(() -> new ResourceNotFoundException("Offer template not found"));

        if (request.getAcceptBeforeDate().isBefore(IstTime.today().plusDays(1))) {
            throw new CommonException("Accept Before Date must be a future date.");
        }

        List<CandidateEntity> candidates = candidateRepository.findByIdIn(request.getCandidateIds());
        List<CandidateOfferDTO> results = new java.util.ArrayList<>();

        for (CandidateEntity candidate : candidates) {
            plantDataAccess.assertPositionAccessible(candidate.getPositionId());
            if (candidate.getStatus() != CandidateStatus.MOVED_TO_OFFER) {
                throw new CommonException("Candidate '" + candidate.getName() + "' is not in the Offer Pool.");
            }
            if (candidate.getAgreedCtc() == null) {
                throw new CommonException("Candidate '" + candidate.getName() + "' has no Agreed CTC set.");
            }

            Optional<CandidateOfferEntity> existing = candidateOfferRepository.findByCandidateId(candidate.getId());
            if (existing.isPresent()) {
                OfferStatus existingStatus = existing.get().getStatus();
                // SCL_41: block only after candidate has accepted or rejected
                if (TERMINAL.contains(existingStatus)) {
                    throw new CommonException("Candidate '" + candidate.getName() + "' has already "
                            + existingStatus.name().toLowerCase() + " the offer; a new version cannot be sent.");
                }
                if (PENDING_APPROVAL.contains(existingStatus)) {
                    throw new CommonException("Candidate '" + candidate.getName() + "'s offer is already submitted for "
                            + existingStatus.name().replace("_PENDING", "") + " approval; it cannot be regenerated until a decision is made.");
                }
            }

            String html = renderOfferHtml(candidate, template, request.getAcceptBeforeDate(), request.getJoiningDate());
            byte[] pdfBytes = pdfConverterService.convertHtmlStringToPdf(html);
            String fileName = "offer-" + candidate.getId() + ".pdf";
            String storedPath = fileStorageService.storeBytes(pdfBytes, OFFER_FOLDER, fileName);

            CandidateOfferEntity offer = existing.orElse(CandidateOfferEntity.builder().candidateId(candidate.getId()).build());
            // SCL_41: invalidate any previously emailed accept/reject link immediately on regenerate
            archiveAcceptToken(offer);
            offer.setTemplateId(template.getId());
            offer.setAcceptBeforeDate(request.getAcceptBeforeDate());
            offer.setJoiningDate(request.getJoiningDate());
            offer.setOfferFileUrl(storedPath);
            offer.setStatus(OfferStatus.GENERATED);
            offer.setApprovalComments(null);
            offer.setAcceptToken(null);
            offer.setSentDate(null);
            offer.setDecidedDate(null);
            candidateOfferRepository.save(offer);

            results.add(toDto(offer, candidate));
        }
        return results;
    }

    /** SCL_36: render the letter for review without saving/sending. Candidate optional (placeholders). */
    public String previewOffer(OfferPreviewRequest request) {
        OfferTemplateEntity template = offerTemplateRepository.findById(request.getTemplateId())
                .orElseThrow(() -> new ResourceNotFoundException("Offer template not found"));

        // Only use real dates when the UI actually supplied them; otherwise keep <> placeholders.
        LocalDate acceptBefore = request.getAcceptBeforeDate();
        LocalDate joining = request.getJoiningDate();

        if (request.getCandidateId() == null) {
            return renderOfferHtmlWithPlaceholders(template, acceptBefore, joining);
        }

        CandidateEntity candidate = candidateRepository.findById(request.getCandidateId())
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        // Candidate selected but dates still optional in preview - fall back to sample dates only for rendering.
        LocalDate accept = acceptBefore != null ? acceptBefore : IstTime.today().plusDays(3);
        LocalDate join = joining != null ? joining : IstTime.today().plusDays(14);
        return renderOfferHtml(candidate, template, accept, join);
    }

    @Transactional
    public void submitForApproval(List<UUID> candidateIds) {
        UUID currentUserId = securityUtils.getCurrentUserId();
        String actorName = resolveUserName(currentUserId);

        List<CandidateOfferEntity> offers = candidateOfferRepository.findByCandidateIdIn(candidateIds);
        for (CandidateOfferEntity offer : offers) {
            if (offer.getStatus() != OfferStatus.GENERATED) {
                throw new CommonException("Offer is not in a state that can be submitted for approval.");
            }
            if (offer.getCreatedBy() == null) {
                offer.setCreatedBy(currentUserId);
            }
            OfferContext ctx = resolveOfferContext(offer, currentUserId);
            UUID slotLoc = approverRoutingService.resolveL1L2LocationId(ctx.path(), ctx.jobLocationId());
            String slotLocName = ctx.path() == ApprovalPath.CORP_CHAIN
                    ? "Corporate Office" : ctx.jobLocationName();
            approverRoutingService.assertCanSubmit(ctx.path(), slotLoc, slotLocName);
            offer.setStatus(OfferStatus.L1_PENDING);
            recordHistory(offer.getId(), currentUserId, actorName, OfferStatus.L1_PENDING.name(), null);
        }
        candidateOfferRepository.saveAll(offers);
        for (CandidateOfferEntity offer : offers) {
            OfferContext ctx = resolveOfferContext(offer, currentUserId);
            notifyOfferL1(ctx, resolveOfferHiringDetails(offer));
        }

        for (CandidateOfferEntity offer : offers) {
            CandidateEntity candidate = candidateRepository.findById(offer.getCandidateId()).orElse(null);
            if (candidate == null) {
                continue;
            }
            String positionName = jobPositionRepository.findById(candidate.getPositionId())
                    .map(p -> positionTitleRepository.findById(p.getPositionTitleId()).map(t -> t.getName()).orElse("position"))
                    .orElse("position");
            String reqCode = jobRequisitionRepository.findById(candidate.getRequisitionId())
                    .map(r -> r.getRequisitionCode() != null ? r.getRequisitionCode() : r.getTitle())
                    .orElse("requisition");
            notificationService.notifyAdminsAndRecruiters(
                    NotificationService.TYPE_OFFER_SUBMITTED,
                    "New offer letter submitted for approval — " + candidate.getName()
                            + " (" + positionName + ", " + reqCode + ").",
                    currentUserId);
        }
    }

    @Transactional
    public void approveOrReject(OfferApprovalActionRequest request) {
        if (request.getComments() == null || request.getComments().isBlank()) {
            throw new CommonException("Comments are required.");
        }
        UUID currentUserId = securityUtils.getCurrentUserId();
        RequisitionApproverEntity approver = requisitionApproverRepository.findByApproverId(currentUserId)
                .orElseThrow(() -> new CommonException("You are not configured as an approver."));
        String actorName = resolveUserName(currentUserId);

        List<CandidateOfferEntity> offers = candidateOfferRepository.findByCandidateIdIn(request.getCandidateIds());

        for (CandidateOfferEntity offer : offers) {
            OfferContext ctx = resolveOfferContext(offer, offer.getCreatedBy());
            OfferStatus before = offer.getStatus();

            UUID l1l2Loc = approverRoutingService.resolveL1L2LocationId(ctx.path(), ctx.jobLocationId());
            if (before == OfferStatus.L3_PENDING) {
                if (!approverRoutingService.canActAsPlantL3(approver) || !ctx.path().needsL3()) {
                    throw new CommonException("You are not an L3 Approver for this offer.");
                }
                if (request.isApprove()) {
                    sendApprovedOffer(offer);
                } else {
                    offer.setStatus(OfferStatus.L3_REJECTED);
                }
            } else if (approver.getApproverRole() == ApproverRole.L1) {
                if (before != OfferStatus.L1_PENDING) {
                    throw new CommonException("This offer is not awaiting L1 approval.");
                }
                if (!approverRoutingService.canActAsL1(approver, l1l2Loc)) {
                    throw new CommonException("You are not an L1 Approver for this offer.");
                }
                offer.setStatus(request.isApprove() ? OfferStatus.L2_PENDING : OfferStatus.L1_REJECTED);
            } else if (approver.getApproverRole() == ApproverRole.L2) {
                if (before != OfferStatus.L2_PENDING) {
                    throw new CommonException("This offer is not awaiting L2 approval.");
                }
                if (!approverRoutingService.canActAsL2(approver, l1l2Loc)) {
                    throw new CommonException("You are not an L2 Approver for this offer.");
                }
                if (request.isApprove()) {
                    if (ctx.path().needsL3()) {
                        offer.setStatus(OfferStatus.L3_PENDING);
                    } else {
                        sendApprovedOffer(offer);
                    }
                } else {
                    offer.setStatus(OfferStatus.L2_REJECTED);
                }
            } else if (approver.getApproverRole() == ApproverRole.L3) {
                throw new CommonException("This offer is not awaiting L3 approval.");
            } else {
                throw new CommonException("Unsupported approver role.");
            }
            offer.setApprovalComments(request.getComments());
            recordHistory(offer.getId(), currentUserId, actorName, offer.getStatus().name(), request.getComments());
        }
        candidateOfferRepository.saveAll(offers);

        for (CandidateOfferEntity o : offers) {
            List<UUID> owners = resolveOwnerRecipients(o);
            RmsEmailTemplates.HiringDetails details = resolveOfferHiringDetails(o);
            OfferContext ctx = resolveOfferContext(o, o.getCreatedBy());
            String candidateLabel = details.candidateName() != null ? details.candidateName() : "candidate";
            String reqLabel = details.requisitionCode() != null ? details.requisitionCode() : "requisition";
            String offerLabel = candidateLabel + " (" + reqLabel + ")";
            OfferStatus st = o.getStatus();
            if (st == OfferStatus.L2_PENDING) {
                UUID l2Loc = approverRoutingService.resolveL1L2LocationId(ctx.path(), ctx.jobLocationId());
                notifyOfferNext(approverRoutingService.findL2Approvers(l2Loc),
                        owners, "L1", true, "Awaiting your L2 approval.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_OFFER_APPROVED,
                        "Offer approved at L1 — awaiting L2: " + offerLabel + ".",
                        currentUserId);
            } else if (st == OfferStatus.L3_PENDING) {
                notifyOfferNext(approverRoutingService.findPlantL3(),
                        owners, "L2", true, "Awaiting your L3 approval.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_OFFER_APPROVED,
                        "Offer approved at L2 — awaiting L3: " + offerLabel + ".",
                        currentUserId);
            } else if (st == OfferStatus.L1_REJECTED) {
                notifyUsersAboutDecision(null, null, owners, "L1", false, "The offer was rejected at L1.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_OFFER_REJECTED,
                        "Offer rejected at L1: " + offerLabel + ".",
                        currentUserId);
            } else if (st == OfferStatus.L2_REJECTED) {
                notifyUsersAboutDecision(null, null, owners, "L2", false, "The offer was rejected at L2.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_OFFER_REJECTED,
                        "Offer rejected at L2: " + offerLabel + ".",
                        currentUserId);
            } else if (st == OfferStatus.L3_REJECTED) {
                notifyUsersAboutDecision(null, null, owners, "L3", false, "The offer was rejected at L3.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_OFFER_REJECTED,
                        "Offer rejected at L3: " + offerLabel + ".",
                        currentUserId);
            } else if (st == OfferStatus.SENT) {
                String level = ctx.path().needsL3() ? "L3" : "L2";
                notifyUsersAboutDecision(null, null, owners, level, true,
                        "The offer was approved and emailed to the candidate.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_OFFER_APPROVED,
                        "Offer approved and sent: " + offerLabel + ".",
                        currentUserId);
            }
        }
    }

    private record OfferContext(
            ApprovalPath path, UUID jobLocationId, String jobLocationName) {
    }

    /** Offer path = job position location (Plant_13). */
    private OfferContext resolveOfferContext(CandidateOfferEntity offer, UUID actorHint) {
        CandidateEntity candidate = candidateRepository.findById(offer.getCandidateId()).orElse(null);
        JobPositionEntity position = candidate != null
                ? jobPositionRepository.findById(candidate.getPositionId()).orElse(null) : null;
        JobRequisitionEntity req = candidate != null
                ? jobRequisitionRepository.findById(candidate.getRequisitionId()).orElse(null) : null;
        UUID jobLocId = position != null ? position.getLocationId()
                : (req != null ? req.getLocationId() : null);
        String jobLocName = position != null ? position.getLocationName()
                : (req != null ? req.getLocationName() : null);
        ApprovalPath path = approverRoutingService.resolveOfferPath(jobLocId, jobLocName);
        return new OfferContext(path, jobLocId, jobLocName);
    }

    private void notifyOfferL1(OfferContext ctx, RmsEmailTemplates.HiringDetails details) {
        try {
            UUID loc = approverRoutingService.resolveL1L2LocationId(ctx.path(), ctx.jobLocationId());
            for (RequisitionApproverEntity a : approverRoutingService.findL1Approvers(loc)) {
                userRepository.findById(a.getApproverId()).ifPresent(u -> {
                    if (u.getEmail() != null) {
                        emailTemplates.sendAsync(u.getEmail(),
                                emailTemplates.approverSubmission(u.getName(), "Offer", "L1", details));
                    }
                });
            }
        } catch (Exception e) {
            log.warn("Failed to notify L1 offer approvers: {}", e.getMessage());
        }
    }

    private void notifyOfferNext(List<RequisitionApproverEntity> next, Collection<UUID> owners,
                                 String decidedByLevel, boolean approved, String nextHint,
                                 RmsEmailTemplates.HiringDetails details) {
        try {
            Set<String> sent = new HashSet<>();
            if (next != null) {
                for (RequisitionApproverEntity a : next) {
                    userRepository.findById(a.getApproverId()).ifPresent(u -> {
                        if (u.getEmail() != null && sent.add(u.getEmail().trim().toLowerCase())) {
                            emailTemplates.sendAsync(u.getEmail(), emailTemplates.approvalDecisionNotice(
                                    u.getName(), "Offer", decidedByLevel, approved, nextHint, details));
                        }
                    });
                }
            }
            if (owners != null) {
                for (UUID ownerId : owners) {
                    if (ownerId == null) continue;
                    userRepository.findById(ownerId).ifPresent(u -> {
                        if (u.getEmail() != null && sent.add(u.getEmail().trim().toLowerCase())) {
                            emailTemplates.sendAsync(u.getEmail(), emailTemplates.approvalDecisionNotice(
                                    u.getName(), "Offer", decidedByLevel, approved, nextHint, details));
                        }
                    });
                }
            }
        } catch (Exception e) {
            log.warn("Failed to send offer decision emails: {}", e.getMessage());
        }
    }

    private RmsEmailTemplates.HiringDetails resolveOfferHiringDetails(CandidateOfferEntity offer) {
        CandidateEntity candidate = candidateRepository.findById(offer.getCandidateId()).orElse(null);
        if (candidate == null) {
            return RmsEmailTemplates.HiringDetails.of(null, null, null, null);
        }
        JobPositionEntity position = jobPositionRepository.findById(candidate.getPositionId()).orElse(null);
        String designation = position != null
                ? positionTitleRepository.findById(position.getPositionTitleId()).map(PositionTitleEntity::getName).orElse(null)
                : null;
        String location = position != null
                ? locationRepository.findById(position.getLocationId()).map(LocationEntity::getName).orElse(null)
                : null;
        String reqCode = jobRequisitionRepository.findById(candidate.getRequisitionId())
                .map(r -> r.getRequisitionCode() != null ? r.getRequisitionCode() : r.getTitle())
                .orElse(null);
        return RmsEmailTemplates.HiringDetails.of(candidate.getName(), reqCode, designation, location);
    }

    /** Creator (offer generator) and/or submitter (latest L1_PENDING actor). Both when they differ. */
    private List<UUID> resolveOwnerRecipients(CandidateOfferEntity offer) {
        LinkedHashSet<UUID> ids = new LinkedHashSet<>();
        if (offer.getCreatedBy() != null) {
            ids.add(offer.getCreatedBy());
        }
        offerApprovalHistoryRepository.findByOfferIdOrderByCreatedDateDesc(offer.getId()).stream()
                .filter(h -> OfferStatus.L1_PENDING.name().equals(h.getStatus()))
                .map(OfferApprovalHistoryEntity::getApproverId)
                .filter(id -> id != null)
                .findFirst()
                .ifPresent(ids::add);
        if (ids.isEmpty() && offer.getModifiedBy() != null) {
            ids.add(offer.getModifiedBy());
        }
        return List.copyOf(ids);
    }

    /** Approval history for the Offer Approvals history modal. */
    public List<OfferApprovalHistoryDTO> getApprovalHistory(UUID offerId) {
        if (!candidateOfferRepository.existsById(offerId)) {
            throw new ResourceNotFoundException("Offer not found");
        }
        List<OfferApprovalHistoryEntity> rows =
                offerApprovalHistoryRepository.findByOfferIdOrderByCreatedDateDesc(offerId);
        List<String> labels = ApprovalHistoryFormatter.formatDesc(rows, OfferApprovalHistoryEntity::getStatus);
        List<OfferApprovalHistoryDTO> out = new java.util.ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            OfferApprovalHistoryEntity h = rows.get(i);
            out.add(OfferApprovalHistoryDTO.builder()
                    .id(h.getId())
                    .approverName(h.getApproverName())
                    .approvalDate(h.getOccurredAt())
                    .status(labels.get(i))
                    .comments(h.getComments())
                    .build());
        }
        return out;
    }

    private void recordHistory(UUID offerId, UUID actorId, String actorName, String status, String comments) {
        offerApprovalHistoryRepository.save(OfferApprovalHistoryEntity.builder()
                .offerId(offerId)
                .approverId(actorId)
                .approverName(actorName)
                .status(status)
                .comments(comments)
                .occurredAt(Instant.now())
                .build());
    }

    private String resolveUserName(UUID userId) {
        if (userId == null) {
            return "Unknown";
        }
        return userRepository.findById(userId).map(UserEntity::getName).orElse("Unknown");
    }

    /** Candidate-facing send: after L2 approval. Rotates accept token so prior email links stop working. */
    private void sendApprovedOffer(CandidateOfferEntity offer) {
        CandidateEntity candidate = candidateRepository.findById(offer.getCandidateId())
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        archiveAcceptToken(offer);
        offer.setStatus(OfferStatus.SENT);
        offer.setAcceptToken(UUID.randomUUID());
        offer.setSentDate(IstTime.now());
        offer.setDecidedDate(null);

        try {
            byte[] pdfBytes = fileStorageService.load(offer.getOfferFileUrl()).getInputStream().readAllBytes();
            sendOfferEmail(candidate, offer, pdfBytes);
        } catch (Exception e) {
            log.warn("Failed to send offer email: {}", e.getMessage());
        }
    }

    private void archiveAcceptToken(CandidateOfferEntity offer) {
        if (offer.getAcceptToken() == null) {
            return;
        }
        String token = offer.getAcceptToken().toString();
        String existing = offer.getSupersededTokens();
        if (existing == null || existing.isBlank()) {
            offer.setSupersededTokens(token);
        } else if (!existing.contains(token)) {
            offer.setSupersededTokens(existing + "," + token);
        }
    }

    /**
     * Offer Approvals screen. L1/L2 scoped to approver location; Corporate L1 also sees plant L3 queue.
     */
    public Page<CandidateOfferDTO> searchPendingApprovals(String search, OfferStatus status, UUID positionId, int page, int size) {
        return searchPendingApprovals(search, status, ApprovalScopeSupport.Filter.of(null, null, null, positionId), page, size);
    }

    /** U_02: offer approval queue narrowed by Location / Department / Requisition / Position (all optional). */
    public Page<CandidateOfferDTO> searchPendingApprovals(String search, OfferStatus status,
                                                          ApprovalScopeSupport.Filter filter, int page, int size) {
        UUID positionId = filter == null ? null : filter.positionId();
        if (positionId != null) {
            plantDataAccess.assertPositionAccessible(positionId);
        }
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdDate"));
        boolean filtered = filter != null && !filter.isEmpty();
        List<CandidateOfferDTO> scoped = offerApprovalQueue(search, status, positionId,
                filtered ? APPROVAL_SCOPE_FETCH : Math.max(size * 20, 200)).stream()
                .filter(q -> !filtered || filter.matches(q.row()))
                .map(OfferQueueItem::dto)
                .collect(Collectors.toList());
        int from = Math.min(page * size, scoped.size());
        int to = Math.min(from + size, scoped.size());
        return new org.springframework.data.domain.PageImpl<>(scoped.subList(from, to), pageRequest, scoped.size());
    }

    /** U_02: (requisition, position) row of every offer in this approver's queue — dropdown options across all pages. */
    public List<ApprovalScopeRowDTO> offerApprovalScope() {
        return offerApprovalQueue(null, null, null, APPROVAL_SCOPE_FETCH).stream()
                .map(OfferQueueItem::row)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toList());
    }

    private static final int APPROVAL_SCOPE_FETCH = 5000;

    private record OfferQueueItem(CandidateOfferDTO dto, ApprovalScopeRowDTO row) {
    }

    /** Entitlement-filtered offer queue for this approver slot, newest first. */
    private List<OfferQueueItem> offerApprovalQueue(String search, OfferStatus status, UUID positionId, int fetchSize) {
        UUID currentUserId = securityUtils.getCurrentUserId();
        RequisitionApproverEntity approver = requisitionApproverRepository.findByApproverId(currentUserId).orElse(null);
        if (approver == null) {
            return List.of();
        }
        List<OfferStatus> allowedStatuses;
        if (approver.getApproverRole() == ApproverRole.L3) {
            allowedStatuses = L3_VISIBLE_STATUSES;
        } else if (approver.getApproverRole() == ApproverRole.L1) {
            allowedStatuses = L1_VISIBLE_STATUSES;
        } else if (approver.getApproverRole() == ApproverRole.L2) {
            allowedStatuses = L2_VISIBLE_STATUSES;
        } else {
            return List.of();
        }
        // Wider fetch then entitlement filter (same rule for pending + history).
        Page<CandidateOfferEntity> raw = candidateOfferRepository.searchForApproval(
                allowedStatuses, status, positionId, search,
                PageRequest.of(0, fetchSize, Sort.by(Sort.Direction.DESC, "createdDate")));
        return raw.getContent().stream()
                .map(offer -> {
                    CandidateEntity candidate = candidateRepository.findById(offer.getCandidateId()).orElse(null);
                    if (candidate == null) {
                        return null;
                    }
                    OfferContext ctx = resolveOfferContext(offer, offer.getCreatedBy());
                    OfferStatus st = offer.getStatus();
                    UUID l1l2Loc = approverRoutingService.resolveL1L2LocationId(ctx.path(), ctx.jobLocationId());
                    if (approver.getApproverRole() == ApproverRole.L3) {
                        if (!ctx.path().needsL3() || !approverRoutingService.canActAsPlantL3(approver)) {
                            return null;
                        }
                    } else if (approver.getApproverRole() == ApproverRole.L1) {
                        if (!approverRoutingService.canActAsL1(approver, l1l2Loc)) {
                            return null;
                        }
                    } else if (approver.getApproverRole() == ApproverRole.L2) {
                        if (!approverRoutingService.canActAsL2(approver, l1l2Loc)) {
                            return null;
                        }
                    }
                    JobPositionEntity position = candidate.getPositionId() == null ? null
                            : jobPositionRepository.findById(candidate.getPositionId()).orElse(null);
                    JobRequisitionEntity requisition = position == null ? null
                            : jobRequisitionRepository.findById(position.getRequisitionId()).orElse(null);
                    ApprovalScopeRowDTO row = position == null ? null : approvalScopeSupport.rowFor(requisition, position);
                    return new OfferQueueItem(toDto(offer, candidate, row), row);
                })
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toList());
    }

    public CandidateOfferDTO getByCandidateId(UUID candidateId) {
        CandidateEntity candidate = candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        plantDataAccess.assertPositionAccessible(candidate.getPositionId());
        return candidateOfferRepository.findByCandidateId(candidateId)
                .map(o -> toDto(o, candidate))
                .orElse(null);
    }

    /** Accept/reject via the unauthenticated email link. Returns a simple status string for the confirmation page. */
    @Transactional
    public String decide(UUID token, boolean accept) {
        Optional<CandidateOfferEntity> offerOpt = candidateOfferRepository.findByAcceptToken(token);
        if (offerOpt.isEmpty()) {
            // SCL_41: prior email links after a newer send
            if (candidateOfferRepository.findBySupersededTokenContaining(token.toString()).isPresent()) {
                return "SUPERSEDED";
            }
            return "INVALID";
        }
        CandidateOfferEntity offer = offerOpt.get();

        if (offer.getStatus() == OfferStatus.ACCEPTED
                || offer.getStatus() == OfferStatus.SENT_TO_ONBOARDING
                || offer.getStatus() == OfferStatus.REJECTED) {
            return offer.getStatus().name();
        }

        if (offer.getStatus() != OfferStatus.SENT && offer.getStatus() != OfferStatus.EXPIRED) {
            // Token matches a draft that was regenerated / not the live sent offer
            return "SUPERSEDED";
        }

        if (IstTime.today().isAfter(offer.getAcceptBeforeDate())) {
            offer.setStatus(OfferStatus.EXPIRED);
            candidateOfferRepository.save(offer);
            return "EXPIRED";
        }

        offer.setStatus(accept ? OfferStatus.ACCEPTED : OfferStatus.REJECTED);
        offer.setDecidedDate(IstTime.now());
        candidateOfferRepository.save(offer);
        sendOfferDecisionThankYou(offer, accept);
        return offer.getStatus().name();
    }

    /**
     * Recruiter-triggered HRMS onboarding for ACCEPTED offers.
     * Uses the caller's {@code X-Hrms-Authorization} token (same as master sync / genders).
     * Not {@code @Transactional} — HRMS HTTP must not hold a DB connection.
     */
    public int sendToOnboarding(List<UUID> candidateIds, String hrmsAuthorization) {
        if (hrmsAuthorization == null || hrmsAuthorization.isBlank()) {
            throw new CommonException("HRMS session is required. Re-enter Recruitment from HRMS and try again.");
        }
        if (candidateIds == null || candidateIds.isEmpty()) {
            throw new CommonException("Select at least one offer-accepted candidate.");
        }
        int sent = 0;
        for (UUID candidateId : candidateIds) {
            CandidateEntity candidate = candidateRepository.findById(candidateId)
                    .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
            CandidateOfferEntity offer = candidateOfferRepository.findByCandidateId(candidateId)
                    .orElseThrow(() -> new CommonException(
                            "Candidate '" + candidate.getName() + "' has no offer record."));
            if (offer.getStatus() == OfferStatus.SENT_TO_ONBOARDING
                    || (offer.getHrmsOnboardingId() != null && !offer.getHrmsOnboardingId().isBlank())) {
                throw new CommonException(
                        "Candidate '" + candidate.getName() + "' was already sent to onboarding.");
            }
            if (offer.getStatus() != OfferStatus.ACCEPTED) {
                throw new CommonException(
                        "Candidate '" + candidate.getName() + "' is not in OFFER ACCEPTED status.");
            }
            String onboardingId = hrmsOnboardingPushService.pushOfferAccepted(offer.getId(), hrmsAuthorization);
            offer.setHrmsOnboardingId(onboardingId);
            offer.setStatus(OfferStatus.SENT_TO_ONBOARDING);
            candidateOfferRepository.save(offer);
            sent++;
        }
        return sent;
    }

    private void sendOfferDecisionThankYou(CandidateOfferEntity offer, boolean accept) {
        try {
            CandidateEntity candidate = candidateRepository.findById(offer.getCandidateId()).orElse(null);
            if (candidate == null || candidate.getEmail() == null || candidate.getEmail().isBlank()) {
                return;
            }
            JobPositionEntity position = jobPositionRepository.findById(candidate.getPositionId()).orElse(null);
            String designation = position != null
                    ? positionTitleRepository.findById(position.getPositionTitleId()).map(x -> x.getName()).orElse("-")
                    : "-";
            String location = position != null
                    ? locationRepository.findById(position.getLocationId()).map(x -> x.getName()).orElse("-")
                    : "-";
            RmsEmailTemplates.BuiltEmail toCandidate = accept
                    ? emailTemplates.offerAccepted(candidate.getName(), designation, location, offer.getJoiningDate())
                    : emailTemplates.offerDeclined(candidate.getName(), designation, location);
            emailTemplates.sendCandidateAsync(candidate.getEmail(), toCandidate, true,
                    accept ? "offer-acceptance.pdf" : "offer-acknowledgement.pdf");

            String reqCode = jobRequisitionRepository.findById(candidate.getRequisitionId())
                    .map(r -> r.getRequisitionCode() != null ? r.getRequisitionCode() : r.getTitle())
                    .orElse(null);
            Set<String> sent = new HashSet<>();
            for (UUID ownerId : resolveOwnerRecipients(offer)) {
                userRepository.findById(ownerId).ifPresent(u -> {
                    if (u.getEmail() != null && !u.getEmail().isBlank()
                            && sent.add(u.getEmail().trim().toLowerCase())) {
                        emailTemplates.sendAsync(u.getEmail(),
                                emailTemplates.recruiterOfferResponse(
                                        u.getName(), candidate.getName(), designation, reqCode, location, accept));
                    }
                });
            }
        } catch (Exception e) {
            log.warn("Failed to send offer decision thank-you email: {}", e.getMessage());
        }
    }

    private String renderOfferHtml(CandidateEntity candidate, OfferTemplateEntity template, LocalDate acceptBeforeDate, LocalDate joiningDate) {
        JobPositionEntity position = jobPositionRepository.findById(candidate.getPositionId())
                .orElseThrow(() -> new ResourceNotFoundException("Position not found"));

        Context context = new Context();
        String name = candidate.getName();
        context.setVariable("candidateName", name);
        context.setVariable("candidateSalutation", name);
        context.setVariable("candidateEmail", candidate.getEmail());
        context.setVariable("candidatePhone", candidate.getPhone());
        context.setVariable("positionTitle", positionTitleRepository.findById(position.getPositionTitleId()).map(e -> e.getName()).orElse("-"));
        context.setVariable("department", departmentRepository.findById(position.getDepartmentId()).map(e -> e.getName()).orElse("-"));
        context.setVariable("location", locationRepository.findById(position.getLocationId()).map(e -> e.getName()).orElse("-"));
        Object salaryVal = candidate.getAgreedCtc() != null ? candidate.getAgreedCtc() : candidate.getSalary();
        String salaryStr = salaryVal != null ? salaryVal.toString() : "-";
        context.setVariable("salary", salaryStr);
        context.setVariable("salaryDisplay", salaryVal != null ? salaryStr : null);
        context.setVariable("acceptBeforeDate", acceptBeforeDate != null ? IstTime.fmtDateLong(acceptBeforeDate) : "-");
        String joiningDisplay = joiningDate != null ? IstTime.fmtDateLong(joiningDate) : null;
        context.setVariable("joiningDate", joiningDisplay != null ? joiningDisplay : "-");
        context.setVariable("joiningDateDisplay", joiningDisplay);
        context.setVariable("letterDate", IstTime.fmtDateLong(IstTime.today()));
        context.setVariable("refNo", "SCL/HR/OFR/" + IstTime.today().getYear() + "/____");
        context.setVariable("companyName", companyName);
        context.setVariable("companyNameUpper", companyName != null ? companyName.toUpperCase() : "SAGAR CEMENTS LIMITED");

        String templateName = template.getFileName().replace(".html", "");
        return templateEngine.process("offer/" + templateName, context);
    }

    private String renderOfferHtmlWithPlaceholders(OfferTemplateEntity template, LocalDate acceptBeforeDate, LocalDate joiningDate) {
        Context context = new Context();
        context.setVariable("candidateName", "<Candidate_Name>");
        context.setVariable("candidateSalutation", "<Candidate_Name>");
        context.setVariable("candidateEmail", "<Candidate_Email>");
        context.setVariable("candidatePhone", "<Candidate_Phone>");
        context.setVariable("positionTitle", "<Position_Title>");
        context.setVariable("department", "<Department>");
        context.setVariable("location", "<Location>");
        context.setVariable("salary", "<Agreed_CTC>");
        context.setVariable("salaryDisplay", "<Agreed_CTC>");
        context.setVariable("acceptBeforeDate", acceptBeforeDate != null ? IstTime.fmtDateLong(acceptBeforeDate) : "<Accept_Before_Date>");
        String joiningDisplay = joiningDate != null ? IstTime.fmtDateLong(joiningDate) : null;
        context.setVariable("joiningDate", joiningDisplay != null ? joiningDisplay : "<Joining_Date>");
        context.setVariable("joiningDateDisplay", joiningDisplay != null ? joiningDisplay : "<Joining_Date>");
        context.setVariable("letterDate", IstTime.fmtDateLong(IstTime.today()));
        context.setVariable("refNo", "SCL/HR/OFR/" + IstTime.today().getYear() + "/____");
        context.setVariable("companyName", companyName);
        context.setVariable("companyNameUpper", companyName != null ? companyName.toUpperCase() : "SAGAR CEMENTS LIMITED");

        String templateName = template.getFileName().replace(".html", "");
        return templateEngine.process("offer/" + templateName, context);
    }

    private void sendOfferEmail(CandidateEntity candidate, CandidateOfferEntity offer, byte[] pdfBytes) {
        try {
            String acceptUrl = appBaseUrl + "/api/v1/public/offers/" + offer.getAcceptToken() + "/accept";
            String rejectUrl = appBaseUrl + "/api/v1/public/offers/" + offer.getAcceptToken() + "/reject";
            JobPositionEntity position = jobPositionRepository.findById(candidate.getPositionId()).orElse(null);
            String designation = position != null
                    ? positionTitleRepository.findById(position.getPositionTitleId()).map(x -> x.getName()).orElse("-")
                    : "-";
            String location = position != null
                    ? locationRepository.findById(position.getLocationId()).map(x -> x.getName()).orElse("-")
                    : "-";
            RmsEmailTemplates.BuiltEmail email = emailTemplates.offerLetter(
                    candidate.getName(), designation, location,
                    offer.getJoiningDate(), offer.getAcceptBeforeDate(),
                    acceptUrl, rejectUrl, null);
            List<MailService.Attachment> attachments = List.of(
                    new MailService.Attachment("offer-letter.pdf", pdfBytes, "application/pdf"));
            emailTemplates.sendCandidateSyncWithAttachments(candidate.getEmail(), email, attachments);
        } catch (Exception ex) {
            log.warn("Failed to send offer email: {}", ex.getMessage());
        }
    }

    /**
     * Approval location follows the parent requisition's approval path (Corporate creator → Corporate),
     * not the position plant or display header.
     */
    private UUID resolveOfferLocationId(CandidateOfferEntity offer) {
        return candidateRepository.findById(offer.getCandidateId())
                .map(c -> resolveRequisitionApprovalLocationId(c.getRequisitionId())
                        .orElseGet(() -> resolvePositionLocationId(c.getPositionId())))
                .orElse(null);
    }

    private Optional<UUID> resolveRequisitionApprovalLocationId(UUID requisitionId) {
        if (requisitionId == null) {
            return Optional.empty();
        }
        return jobRequisitionRepository.findById(requisitionId)
                .map(r -> r.getApprovalLocationId() != null ? r.getApprovalLocationId() : r.getLocationId())
                .filter(id -> id != null);
    }

    private UUID resolvePositionLocationId(UUID positionId) {
        if (positionId == null) {
            return null;
        }
        return jobPositionRepository.findById(positionId).map(JobPositionEntity::getLocationId).orElse(null);
    }

    private void assertApproverLocationMatches(RequisitionApproverEntity approver, UUID offerLocationId) {
        if (approver.getLocationId() == null || offerLocationId == null
                || !approver.getLocationId().equals(offerLocationId)) {
            throw new CommonException(
                    "You can only approve offers for your assigned location ("
                            + (approver.getLocationName() != null ? approver.getLocationName() : "unknown") + ").");
        }
    }

    private boolean isCorporateLocationId(UUID locationId) {
        if (locationId == null) {
            return false;
        }
        LocationEntity loc = locationRepository.findById(locationId).orElse(null);
        return loc != null && LocationScope.isCorporateLocation(loc.getName(), loc.getCode());
    }

    private boolean isCorporateApproverLocation(RequisitionApproverEntity approver) {
        if (approver.getLocationId() != null) {
            return isCorporateLocationId(approver.getLocationId());
        }
        return LocationScope.isCorporateLocation(approver.getLocationName(), null);
    }

    private UUID resolveCorporateLocationId() {
        return locationRepository.findAll().stream()
                .filter(l -> LocationScope.isCorporateLocation(l.getName(), l.getCode()))
                .map(LocationEntity::getId)
                .findFirst()
                .orElse(null);
    }

    private void notifyApproversForLocation(
            ApproverRole role, UUID locationId, RmsEmailTemplates.HiringDetails details, String level) {
        try {
            List<RequisitionApproverEntity> approvers = locationId == null
                    ? requisitionApproverRepository.findByApproverRole(role)
                    : requisitionApproverRepository.findByApproverRoleAndLocationId(role, locationId);
            for (RequisitionApproverEntity approver : approvers) {
                userRepository.findById(approver.getApproverId()).ifPresent(u -> {
                    if (u.getEmail() != null) {
                        emailTemplates.sendAsync(u.getEmail(),
                                emailTemplates.approverSubmission(u.getName(), "Offer letter", level, details));
                    }
                });
            }
        } catch (Exception e) {
            log.warn("Failed to notify {} offer approvers: {}", role, e.getMessage());
        }
    }

    private void notifyUsersAboutDecision(
            ApproverRole nextRoleOrNull, UUID nextRoleLocationId, Collection<UUID> ownerIds,
            String decidedByLevel, boolean approved, String nextHint,
            RmsEmailTemplates.HiringDetails details) {
        try {
            Set<String> sentEmails = new HashSet<>();
            if (nextRoleOrNull != null) {
                List<RequisitionApproverEntity> next = nextRoleLocationId == null
                        ? requisitionApproverRepository.findByApproverRole(nextRoleOrNull)
                        : requisitionApproverRepository.findByApproverRoleAndLocationId(nextRoleOrNull, nextRoleLocationId);
                for (RequisitionApproverEntity approver : next) {
                    userRepository.findById(approver.getApproverId()).ifPresent(u -> {
                        if (u.getEmail() != null && sentEmails.add(u.getEmail().trim().toLowerCase())) {
                            emailTemplates.sendAsync(u.getEmail(), emailTemplates.approvalDecisionNotice(
                                    u.getName(), "Offer letter", decidedByLevel, approved, nextHint, details));
                        }
                    });
                }
            }
            if (ownerIds != null) {
                for (UUID ownerId : ownerIds) {
                    if (ownerId == null) {
                        continue;
                    }
                    userRepository.findById(ownerId).ifPresent(u -> {
                        if (u.getEmail() != null && sentEmails.add(u.getEmail().trim().toLowerCase())) {
                            emailTemplates.sendAsync(u.getEmail(), emailTemplates.approvalDecisionNotice(
                                    u.getName(), "Offer letter", decidedByLevel, approved, nextHint, details));
                        }
                    });
                }
            }
        } catch (Exception e) {
            log.warn("Failed to send offer decision emails: {}", e.getMessage());
        }
    }


    /** Approval-queue DTO: also carries the offer's location / department from its position. */
    private CandidateOfferDTO toDto(CandidateOfferEntity entity, CandidateEntity candidate, ApprovalScopeRowDTO row) {
        CandidateOfferDTO dto = toDto(entity, candidate);
        if (row != null) {
            dto.setRequisitionId(row.getRequisitionId());
            dto.setPositionId(row.getPositionId());
            dto.setLocationName(row.getLocationName());
            dto.setDepartmentName(row.getDepartmentName() != null ? row.getDepartmentName() : row.getRequisitionDepartmentName());
        }
        return dto;
    }

    private CandidateOfferDTO toDto(CandidateOfferEntity entity, CandidateEntity candidate) {
        String positionTitleName = null;
        String requisitionCode = null;
        if (candidate != null) {
            JobPositionEntity position = jobPositionRepository.findById(candidate.getPositionId()).orElse(null);
            if (position != null) {
                positionTitleName = positionTitleRepository.findById(position.getPositionTitleId()).map(PositionTitleEntity::getName).orElse(null);
                requisitionCode = jobRequisitionRepository.findById(position.getRequisitionId()).map(JobRequisitionEntity::getRequisitionCode).orElse(null);
            }
        }
        return CandidateOfferDTO.builder()
                .id(entity.getId())
                .candidateId(entity.getCandidateId())
                .candidateName(candidate != null ? candidate.getName() : null)
                .positionTitleName(positionTitleName)
                .requisitionCode(requisitionCode)
                .acceptBeforeDate(entity.getAcceptBeforeDate())
                .joiningDate(entity.getJoiningDate())
                .offerFileUrl(entity.getOfferFileUrl())
                .status(entity.getStatus().name())
                .approvalComments(entity.getApprovalComments())
                .hrmsOnboardingId(entity.getHrmsOnboardingId())
                .sentToOnboarding(entity.getHrmsOnboardingId() != null && !entity.getHrmsOnboardingId().isBlank())
                .build();
    }
}
