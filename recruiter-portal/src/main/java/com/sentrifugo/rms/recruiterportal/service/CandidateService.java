package com.sentrifugo.rms.recruiterportal.service;

import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.service.FileStorageService;
import com.sentrifugo.rms.db.entity.CandidateEntity;
import com.sentrifugo.rms.db.entity.JobPositionEntity;
import com.sentrifugo.rms.db.enums.CandidateStatus;
import com.sentrifugo.rms.db.repository.CandidateOfferRepository;
import com.sentrifugo.rms.db.repository.CandidateRepository;
import com.sentrifugo.rms.db.repository.InterviewScheduleRepository;
import com.sentrifugo.rms.db.repository.JobPositionRepository;
import com.sentrifugo.rms.db.repository.LocationRepository;
import com.sentrifugo.rms.db.repository.PanelMemberScoreRepository;
import com.sentrifugo.rms.db.repository.PositionTitleRepository;
import com.sentrifugo.rms.db.entity.JobRequisitionEntity;
import com.sentrifugo.rms.db.repository.JobRequisitionRepository;
import com.sentrifugo.rms.recruiterportal.dto.CandidateDTO;
import com.sentrifugo.rms.recruiterportal.dto.CandidateDuplicateMatchDTO;
import com.sentrifugo.rms.recruiterportal.dto.ShortlistDecisionRequest;
import com.sentrifugo.rms.recruiterportal.email.RmsEmailTemplates;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class CandidateService {

    /**
     * UAT_51: contact/profile edit until an interview invite is sent.
     * Delete stays pre-shortlist only ({@link #DELETABLE_STATUSES}).
     */
    private static final Set<CandidateStatus> EDITABLE_STATUSES = EnumSet.of(
            CandidateStatus.RESUME_PENDING,
            CandidateStatus.ADDED,
            CandidateStatus.SHORTLISTED,
            CandidateStatus.REJECTED,
            CandidateStatus.ON_HOLD
    );

    /** Delete / document removal before shortlist workflow progress. */
    private static final Set<CandidateStatus> DELETABLE_STATUSES = EnumSet.of(
            CandidateStatus.RESUME_PENDING,
            CandidateStatus.ADDED
    );

    /** Shortlist stage: first decision from ADDED, then only among these three outcomes. */
    private static final Set<CandidateStatus> SHORTLIST_DECISION_ALLOWED = EnumSet.of(
            CandidateStatus.ADDED,
            CandidateStatus.SHORTLISTED,
            CandidateStatus.REJECTED,
            CandidateStatus.ON_HOLD
    );

    private final CandidateRepository candidateRepository;
    private final JobRequisitionRepository jobRequisitionRepository;
    private final JobPositionRepository jobPositionRepository;
    private final PositionTitleRepository positionTitleRepository;
    private final LocationRepository locationRepository;
    private final InterviewScheduleRepository interviewScheduleRepository;
    private final CandidateOfferRepository candidateOfferRepository;
    private final PanelMemberScoreRepository panelMemberScoreRepository;
    private final FileStorageService fileStorageService;
    private final RmsEmailTemplates emailTemplates;
    private final PlantDataAccess plantDataAccess;

    @Value("${app.company.name:Sagar Cements Limited}")
    private String companyName;

    private static final String RESUME_FOLDER = "resumes";
    private static final String ID_PROOF_FOLDER = "id-proofs";
    private static final String PHOTO_FOLDER = "photos";

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[\\w.+-]+@[\\w-]+\\.[a-zA-Z]{2,}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^[0-9]{10}$");

    @Transactional
    public CandidateDTO add(CandidateDTO dto, MultipartFile resume, MultipartFile idProof, MultipartFile photo) {
        return add(dto, resume, idProof, photo, true);
    }

    /**
     * requireResume is false for bulk (Excel) import, which only collects name parts/Phone/Email -
     * the single Add Candidate form (requireResume=true) is the only place a resume (and gender) is mandatory.
     */
    @Transactional
    public CandidateDTO add(CandidateDTO dto, MultipartFile resume, MultipartFile idProof, MultipartFile photo, boolean requireResume) {
        plantDataAccess.assertPositionAccessible(dto.getPositionId());
        JobPositionEntity position = jobPositionRepository.findById(dto.getPositionId())
                .orElseThrow(() -> new ResourceNotFoundException("Position not found"));

        normalizeNameParts(dto);
        validateContactFields(dto, requireResume);
        if (resume != null && resume.isEmpty() && resume.getOriginalFilename() != null && !resume.getOriginalFilename().isBlank()) {
            throw new CommonException("The uploaded resume file is empty (0 bytes). Please choose a resume with content.");
        }
        if (requireResume && (resume == null || resume.isEmpty())) {
            throw new CommonException("Resume is required.");
        }
        // U_03: duplicate email/phone is allowed across RMS; FE warns via /check-duplicates and lets recruiter proceed.

        CandidateEntity entity = CandidateEntity.builder()
                .requisitionId(position.getRequisitionId())
                .positionId(position.getId())
                .firstName(dto.getFirstName())
                .middleName(trimToNull(dto.getMiddleName()))
                .lastName(dto.getLastName())
                .name(dto.getName())
                .genderHrmsId(trimToNull(dto.getGenderHrmsId()))
                .genderName(trimToNull(dto.getGenderName()))
                .dateOfBirth(dto.getDateOfBirth())
                .phone(dto.getPhone())
                .email(dto.getEmail())
                .status((resume != null && !resume.isEmpty()) ? CandidateStatus.ADDED : CandidateStatus.RESUME_PENDING)
                .build();

        if (resume != null && !resume.isEmpty()) {
            entity.setResumeUrl(fileStorageService.store(resume, RESUME_FOLDER));
        }
        if (idProof != null && !idProof.isEmpty()) {
            entity.setIdProofUrl(fileStorageService.store(idProof, ID_PROOF_FOLDER));
        }
        if (photo != null && !photo.isEmpty()) {
            entity.setPhotoUrl(fileStorageService.store(photo, PHOTO_FOLDER));
        }

        return toDto(candidateRepository.save(entity));
    }

    /** UAT_51: edit allowed until INVITE_SENT (and later statuses). */
    @Transactional
    public CandidateDTO update(UUID id, CandidateDTO dto, MultipartFile resume, MultipartFile idProof, MultipartFile photo) {
        CandidateEntity entity = candidateRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        plantDataAccess.assertPositionAccessible(entity.getPositionId());
        if (!EDITABLE_STATUSES.contains(entity.getStatus())) {
            throw new CommonException("Candidates can only be edited before an interview invite is sent.");
        }
        normalizeNameParts(dto);
        validateContactFields(dto, true);
        if (resume != null && resume.isEmpty() && resume.getOriginalFilename() != null && !resume.getOriginalFilename().isBlank()) {
            throw new CommonException("The uploaded resume file is empty (0 bytes). Please choose a resume with content.");
        }
        boolean hasResumeAfterSave = (resume != null && !resume.isEmpty()) || entity.getResumeUrl() != null;
        if (!hasResumeAfterSave) {
            throw new CommonException("Resume is required.");
        }
        // U_03: duplicate email/phone is allowed; FE warns via /check-duplicates and lets recruiter proceed.

        entity.setFirstName(dto.getFirstName());
        entity.setMiddleName(trimToNull(dto.getMiddleName()));
        entity.setLastName(dto.getLastName());
        entity.setName(dto.getName());
        entity.setGenderHrmsId(trimToNull(dto.getGenderHrmsId()));
        entity.setGenderName(trimToNull(dto.getGenderName()));
        entity.setDateOfBirth(dto.getDateOfBirth());
        entity.setPhone(dto.getPhone());
        entity.setEmail(dto.getEmail());
        if (resume != null && !resume.isEmpty()) {
            entity.setResumeUrl(fileStorageService.store(resume, RESUME_FOLDER));
        }
        if (idProof != null && !idProof.isEmpty()) {
            entity.setIdProofUrl(fileStorageService.store(idProof, ID_PROOF_FOLDER));
        }
        if (photo != null && !photo.isEmpty()) {
            entity.setPhotoUrl(fileStorageService.store(photo, PHOTO_FOLDER));
        }
        if (entity.getStatus() == CandidateStatus.RESUME_PENDING && entity.getResumeUrl() != null) {
            entity.setStatus(CandidateStatus.ADDED);
        }
        return toDto(candidateRepository.save(entity));
    }

    /** U_03: find existing candidates across the entire RMS matching email and/or phone. */
    public List<CandidateDuplicateMatchDTO> findDuplicates(String email, String phone, UUID excludeId) {
        String normEmail = email == null ? "" : email.trim();
        String normPhone = phone == null ? "" : phone.trim();
        if (normEmail.isEmpty() && normPhone.isEmpty()) {
            return List.of();
        }
        List<CandidateEntity> matches = candidateRepository.findDuplicates(normEmail, normPhone, excludeId);
        if (matches.isEmpty()) {
            return List.of();
        }
        return matches.stream().map(c -> {
            JobRequisitionEntity req = c.getRequisitionId() == null ? null
                    : jobRequisitionRepository.findById(c.getRequisitionId()).orElse(null);
            JobPositionEntity pos = c.getPositionId() == null ? null
                    : jobPositionRepository.findById(c.getPositionId()).orElse(null);
            String posTitle = null;
            String locName = null;
            if (pos != null) {
                posTitle = pos.getPositionTitleName() != null && !pos.getPositionTitleName().isBlank()
                        ? pos.getPositionTitleName()
                        : (pos.getPositionTitleId() == null ? null
                        : positionTitleRepository.findById(pos.getPositionTitleId()).map(p -> p.getName()).orElse(null));
                locName = pos.getLocationName() != null && !pos.getLocationName().isBlank()
                        ? pos.getLocationName()
                        : (pos.getLocationId() == null ? null
                        : locationRepository.findById(pos.getLocationId()).map(l -> l.getName()).orElse(null));
            }
            String offerStatus = candidateOfferRepository.findByCandidateId(c.getId())
                    .map(o -> o.getStatus().name())
                    .orElse(null);
            String latestStatus = offerStatus != null ? offerStatus
                    : (c.getStatus() != null ? c.getStatus().name() : null);
            boolean matchedEmail = !normEmail.isEmpty() && c.getEmail() != null
                    && c.getEmail().trim().equalsIgnoreCase(normEmail);
            boolean matchedPhone = !normPhone.isEmpty() && c.getPhone() != null
                    && c.getPhone().trim().equals(normPhone);
            return CandidateDuplicateMatchDTO.builder()
                    .candidateId(c.getId())
                    .candidateName(c.getName())
                    .phone(c.getPhone())
                    .email(c.getEmail())
                    .requisitionCode(req != null ? req.getRequisitionCode() : null)
                    .requisitionTitle(req != null ? req.getTitle() : null)
                    .positionTitleName(posTitle)
                    .locationName(locName)
                    .latestStatus(latestStatus)
                    .matchedPhone(matchedPhone)
                    .matchedEmail(matchedEmail)
                    .build();
        }).collect(java.util.stream.Collectors.toList());
    }

    /** Delete is only allowed for newly-added candidates (before shortlist). */
    @Transactional
    public void delete(UUID id) {
        CandidateEntity entity = candidateRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        plantDataAccess.assertPositionAccessible(entity.getPositionId());
        if (!DELETABLE_STATUSES.contains(entity.getStatus())) {
            throw new CommonException("Only newly-added candidates can be deleted.");
        }
        candidateRepository.delete(entity);
    }

    /**
     * Clears a single uploaded document (photo / resume / id-proof) while the candidate
     * remains editable (pre–invite-sent). Returns the updated candidate DTO.
     */
    @Transactional
    public CandidateDTO deleteDocument(UUID id, String documentType) {
        CandidateEntity entity = candidateRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        if (!EDITABLE_STATUSES.contains(entity.getStatus())) {
            throw new CommonException("Documents can only be removed before an interview invite is sent.");
        }

        String type = documentType == null ? "" : documentType.trim().toLowerCase().replace('_', '-');
        switch (type) {
            case "photo" -> {
                fileStorageService.deleteQuietly(entity.getPhotoUrl());
                entity.setPhotoUrl(null);
            }
            case "resume" -> {
                fileStorageService.deleteQuietly(entity.getResumeUrl());
                entity.setResumeUrl(null);
            }
            case "id-proof", "idproof" -> {
                fileStorageService.deleteQuietly(entity.getIdProofUrl());
                entity.setIdProofUrl(null);
            }
            default -> throw new CommonException("Unknown document type. Use photo, resume, or id-proof.");
        }
        return toDto(candidateRepository.save(entity));
    }

    private void validateContactFields(CandidateDTO dto, boolean requireGender) {
        if (dto.getFirstName() == null || dto.getFirstName().isBlank()) {
            throw new CommonException("First name is required.");
        }
        if (dto.getLastName() == null || dto.getLastName().isBlank()) {
            throw new CommonException("Last name is required.");
        }
        if (dto.getName() == null || dto.getName().isBlank()) {
            throw new CommonException("Name is required.");
        }
        if (requireGender && (dto.getGenderHrmsId() == null || dto.getGenderHrmsId().isBlank()
                || dto.getGenderName() == null || dto.getGenderName().isBlank())) {
            throw new CommonException("Gender is required.");
        }
        if (dto.getDateOfBirth() != null
                && dto.getDateOfBirth().isAfter(com.sentrifugo.rms.common.util.IstTime.today().minusYears(18))) {
            throw new CommonException("Candidate must be at least 18 years old.");
        }
        if (dto.getEmail() == null || !EMAIL_PATTERN.matcher(dto.getEmail()).matches()) {
            throw new CommonException("Please enter a valid email address.");
        }
        if (dto.getPhone() == null || !PHONE_PATTERN.matcher(dto.getPhone()).matches()) {
            throw new CommonException("Please enter a valid 10-digit phone number.");
        }
    }

    /** Builds {@code name} from first / middle / last (space-separated, skipping blanks). */
    static void normalizeNameParts(CandidateDTO dto) {
        String first = trimToEmpty(dto.getFirstName());
        String middle = trimToEmpty(dto.getMiddleName());
        String last = trimToEmpty(dto.getLastName());
        dto.setFirstName(first.isEmpty() ? null : first);
        dto.setMiddleName(middle.isEmpty() ? null : middle);
        dto.setLastName(last.isEmpty() ? null : last);
        dto.setName(buildFullName(first, middle, last));
    }

    static String buildFullName(String first, String middle, String last) {
        StringBuilder sb = new StringBuilder();
        appendNamePart(sb, first);
        appendNamePart(sb, middle);
        appendNamePart(sb, last);
        return sb.toString();
    }

    private static void appendNamePart(StringBuilder sb, String part) {
        if (part == null || part.isBlank()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(' ');
        }
        sb.append(part.trim());
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    public Page<CandidateDTO> search(UUID positionId, List<CandidateStatus> statuses, String searchText, int page, int size) {
        return search(positionId, statuses, searchText, null, page, size);
    }

    /** Value of offerStatus meaning "no offer generated yet" (Offer Pool status filter). */
    public static final String OFFER_NOT_GENERATED = "NOT_GENERATED";

    /** offerStatus (optional): an OfferStatus name, or NOT_GENERATED for candidates without an offer. */
    public Page<CandidateDTO> search(UUID positionId, List<CandidateStatus> statuses, String searchText,
                                     String offerStatus, int page, int size) {
        plantDataAccess.assertPositionAccessible(positionId);
        PageRequest pageRequest = PageRequest.of(page, size);
        Page<CandidateEntity> result;
        if (offerStatus == null || offerStatus.isBlank()) {
            result = candidateRepository.search(positionId, statuses, searchText, pageRequest);
        } else if (OFFER_NOT_GENERATED.equalsIgnoreCase(offerStatus)) {
            result = candidateRepository.searchWithoutOffer(positionId, statuses, searchText, pageRequest);
        } else {
            result = candidateRepository.searchByOfferStatus(positionId, statuses, searchText,
                    com.sentrifugo.rms.db.enums.OfferStatus.valueOf(offerStatus), pageRequest);
        }
        return result.map(this::toDto);
    }

    public CandidateDTO getById(UUID id) {
        CandidateEntity entity = candidateRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        plantDataAccess.assertPositionAccessible(entity.getPositionId());
        return toDto(entity);
    }

    /**
     * Shortlist decision (SHORTLIST / REJECT / HOLD).
     * Only allowed while the candidate is still in the shortlist stage
     * (ADDED, SHORTLISTED, REJECTED, ON_HOLD) — not after scheduling / compensation / offer.
     */
    @Transactional
    public void decide(UUID id, ShortlistDecisionRequest.Decision decision) {
        CandidateEntity entity = candidateRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        plantDataAccess.assertPositionAccessible(entity.getPositionId());

        if (!SHORTLIST_DECISION_ALLOWED.contains(entity.getStatus())) {
            throw new CommonException(
                    "Shortlist decisions are only allowed for candidates in Applied / SHORTLISTED / REJECTED / ON HOLD status. "
                            + "Current status: " + entity.getStatus() + ".");
        }

        CandidateStatus next = switch (decision) {
            case SHORTLIST -> CandidateStatus.SHORTLISTED;
            case REJECT -> CandidateStatus.REJECTED;
            case HOLD -> CandidateStatus.ON_HOLD;
        };
        // Re-applying the current decision would be a no-op (and would re-send the rejection email).
        if (entity.getStatus() == next) {
            throw new CommonException("Candidate is already " + next.name().replace('_', ' ') + ".");
        }
        entity.setStatus(next);
        candidateRepository.save(entity);

        // Only a rejection is emailed to the candidate; Shortlisted / On Hold are internal statuses.
        if (decision == ShortlistDecisionRequest.Decision.REJECT) {
            queueRejectionEmailAfterCommit(entity);
        }
    }

    private void queueRejectionEmailAfterCommit(CandidateEntity entity) {
        if (entity.getEmail() == null || entity.getEmail().isBlank()) {
            return;
        }
        String to = entity.getEmail();
        String name = entity.getName() != null ? entity.getName() : "Candidate";
        JobPositionEntity position = jobPositionRepository.findById(entity.getPositionId()).orElse(null);
        String positionTitle = position != null
                ? positionTitleRepository.findById(position.getPositionTitleId()).map(t -> t.getName()).orElse(null)
                : null;
        String locationName = position != null
                ? locationRepository.findById(position.getLocationId()).map(l -> l.getName()).orElse(null)
                : null;

        RmsEmailTemplates.BuiltEmail email = emailTemplates.shortlistRejected(name, positionTitle, locationName);

        Runnable send = () -> {
            try {
                emailTemplates.sendCandidateAsync(to, email, true, "application-update.pdf");
            } catch (Exception e) {
                log.warn("Failed to queue rejection email to {}: {}", to, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    public String getResumeUrl(UUID id) {
        return candidateRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"))
                .getResumeUrl();
    }

    public String getIdProofUrl(UUID id) {
        return candidateRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"))
                .getIdProofUrl();
    }

    private CandidateDTO toDto(CandidateEntity entity) {
        String positionTitleName = jobPositionRepository.findById(entity.getPositionId())
                .map(p -> positionTitleRepository.findById(p.getPositionTitleId()).map(t -> t.getName()).orElse(null))
                .orElse(null);
        Integer interviewRound = interviewScheduleRepository.findByCandidateId(entity.getId())
                .map(s -> s.getRound() != null ? s.getRound() : 1)
                .orElse(null);
        String offerStatus = candidateOfferRepository.findByCandidateId(entity.getId())
                .map(o -> o.getStatus() != null ? o.getStatus().name() : null)
                .orElse(null);
        return CandidateDTO.builder()
                .id(entity.getId())
                .requisitionId(entity.getRequisitionId())
                .positionId(entity.getPositionId())
                .positionTitleName(positionTitleName)
                .name(entity.getName())
                .firstName(entity.getFirstName())
                .middleName(entity.getMiddleName())
                .lastName(entity.getLastName())
                .genderHrmsId(entity.getGenderHrmsId())
                .genderName(entity.getGenderName())
                .dateOfBirth(entity.getDateOfBirth())
                .phone(entity.getPhone())
                .email(entity.getEmail())
                .resumeUrl(entity.getResumeUrl())
                .hasResume(entity.getResumeUrl() != null)
                .idProofUrl(entity.getIdProofUrl())
                .hasIdProof(entity.getIdProofUrl() != null)
                .photoUrl(entity.getPhotoUrl())
                .hasPhoto(entity.getPhotoUrl() != null)
                .status(entity.getStatus().name())
                .interviewRound(interviewRound)
                .offerStatus(offerStatus)
                .finalScore(entity.getFinalScore())
                .hasInterviewFeedback(panelMemberScoreRepository.existsByCandidateId(entity.getId()))
                .salary(entity.getSalary())
                .currentCtc(entity.getCurrentCtc())
                .expectedCtc(entity.getExpectedCtc())
                .fixedPay(entity.getFixedPay())
                .variablePay(entity.getVariablePay())
                .bonus(entity.getBonus())
                .compensationComments(entity.getCompensationComments())
                .agreedCtc(entity.getAgreedCtc())
                .build();
    }
}
