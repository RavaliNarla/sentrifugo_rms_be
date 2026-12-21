package com.sentrifugo.rms.recruiterportal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.service.FileStorageService;
import com.sentrifugo.rms.common.util.IstTime;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.CandidateEntity;
import com.sentrifugo.rms.db.entity.CandidateScreeningDocumentEntity;
import com.sentrifugo.rms.db.entity.CandidateScreeningPackEntity;
import com.sentrifugo.rms.db.entity.JobPositionEntity;
import com.sentrifugo.rms.db.enums.CandidateStatus;
import com.sentrifugo.rms.db.repository.CandidateRepository;
import com.sentrifugo.rms.db.repository.CandidateScreeningDocumentRepository;
import com.sentrifugo.rms.db.repository.CandidateScreeningPackRepository;
import com.sentrifugo.rms.db.repository.JobPositionRepository;
import com.sentrifugo.rms.db.repository.PanelMemberScoreRepository;
import com.sentrifugo.rms.recruiterportal.dto.ScreeningDocumentViewDTO;
import com.sentrifugo.rms.recruiterportal.dto.ScreeningInviteRequest;
import com.sentrifugo.rms.recruiterportal.dto.ScreeningPoolRowDTO;
import com.sentrifugo.rms.recruiterportal.dto.ScreeningRequirementsDTO;
import com.sentrifugo.rms.recruiterportal.dto.ScreeningSubmitManifest;
import com.sentrifugo.rms.recruiterportal.email.RmsEmailTemplates;
import com.sentrifugo.rms.recruiterportal.screening.ScreeningDocKeys;
import com.sentrifugo.rms.recruiterportal.screening.ScreeningFileCleanup;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StreamUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ScreeningPoolService {

    private static final String SCREENING_DOCS_FOLDER = "screening-docs";
    private static final int SESSION_HOURS = 12;
    /** Candidate link stays open (view-only) for this long after the recruiter's last decision. */
    private static final int LINK_HOURS_AFTER_DECISION = 24;
    private static final long MAX_FILE_BYTES = 3L * 1024 * 1024;
    private static final int MAX_PREVIOUS_LETTERS = 20;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("pdf", "jpg", "jpeg", "png", "doc", "docx");
    private static final String ACCESS_CODE_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%";
    private static final Set<CandidateStatus> EDITABLE_STATUSES = Set.of(
            CandidateStatus.DOCUMENT_INVITATION_SENT,
            CandidateStatus.DOCUMENTS_SUBMITTED
    );
    private static final Set<CandidateStatus> DECIDED_STATUSES = Set.of(
            CandidateStatus.DOCUMENTS_APPROVED,
            CandidateStatus.DOCUMENTS_REJECTED
    );
    private static final Set<CandidateStatus> REVIEWABLE_STATUSES = Set.of(
            CandidateStatus.DOCUMENTS_SUBMITTED,
            CandidateStatus.DOCUMENTS_APPROVED,
            CandidateStatus.DOCUMENTS_REJECTED
    );
    private static final Set<CandidateStatus> RESTARTABLE_STATUSES = Set.of(
            CandidateStatus.DOCUMENT_INVITATION_SENT,
            CandidateStatus.DOCUMENTS_SUBMITTED,
            CandidateStatus.DOCUMENTS_APPROVED,
            CandidateStatus.DOCUMENTS_REJECTED
    );
    private static final Set<CandidateStatus> DOCUMENT_STATUSES = RESTARTABLE_STATUSES;

    private final CandidateRepository candidateRepository;
    private final CandidateScreeningPackRepository packRepository;
    private final CandidateScreeningDocumentRepository documentRepository;
    private final JobPositionRepository jobPositionRepository;
    private final PanelMemberScoreRepository panelMemberScoreRepository;
    private final FileStorageService fileStorageService;
    private final ScreeningFileCleanup fileCleanup;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper;
    private final RmsEmailTemplates emailTemplates;
    private final SecurityUtils securityUtils;
    private final PlantDataAccess plantDataAccess;

    @Value("${app.base.url}")
    private String appBaseUrl;

    private final SecureRandom secureRandom = new SecureRandom();

    // ── Recruiter side ────────────────────────────────────────────────────

    public ScreeningRequirementsDTO defaultRequirements(UUID positionId) {
        plantDataAccess.assertPositionAccessible(positionId);
        JobPositionEntity position = jobPositionRepository.findById(positionId)
                .orElseThrow(() -> new ResourceNotFoundException("Position not found"));
        Integer minExp = position.getMinExperienceYears() != null
                ? position.getMinExperienceYears()
                : position.getExperienceYears();
        return ScreeningDocKeys.defaultsForPosition(minExp);
    }

    @Transactional
    public void invite(ScreeningInviteRequest request) {
        CandidateEntity candidate = candidateRepository.findById(request.getCandidateId())
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        plantDataAccess.assertPositionAccessible(candidate.getPositionId());
        if (candidate.getStatus() != CandidateStatus.QUALIFIED) {
            throw new CommonException("Only QUALIFIED candidates can be invited to submit documents.");
        }
        if (packRepository.findByCandidateId(candidate.getId()).isPresent()) {
            throw new CommonException("This candidate already has a Screening Pack. Use Restart screening from the Screening Pool.");
        }
        ScreeningRequirementsDTO requirements = request.getRequirements() != null
                ? request.getRequirements()
                : defaultRequirements(candidate.getPositionId());
        validateRequirements(requirements);

        String accessCode = generateAccessCode();
        UUID token = UUID.randomUUID();
        CandidateScreeningPackEntity pack = CandidateScreeningPackEntity.builder()
                .candidateId(candidate.getId())
                .positionId(candidate.getPositionId())
                .accessToken(token)
                .accessCodeHash(passwordEncoder.encode(accessCode))
                .requirementsJson(writeRequirements(requirements))
                .reviewLocked(false)
                .movedFurther(false)
                .invitedAt(IstTime.now())
                .build();
        packRepository.save(pack);

        candidate.setStatus(CandidateStatus.DOCUMENT_INVITATION_SENT);
        candidateRepository.save(candidate);
        sendInviteEmail(candidate, token, accessCode);
    }

    public List<ScreeningPoolRowDTO> search(UUID positionId, String searchText) {
        plantDataAccess.assertPositionAccessible(positionId);
        List<CandidateScreeningPackEntity> packs = packRepository.findByPositionIdOrderByInvitedAtDesc(positionId);
        if (packs.isEmpty()) {
            return List.of();
        }
        Map<UUID, CandidateEntity> candidates = candidateRepository.findByIdIn(
                        packs.stream().map(CandidateScreeningPackEntity::getCandidateId).toList())
                .stream()
                .collect(Collectors.toMap(CandidateEntity::getId, c -> c, (a, b) -> a));

        String q = searchText == null ? "" : searchText.trim().toLowerCase(Locale.ROOT);
        List<ScreeningPoolRowDTO> rows = new ArrayList<>();
        for (CandidateScreeningPackEntity pack : packs) {
            CandidateEntity c = candidates.get(pack.getCandidateId());
            if (c == null) {
                continue;
            }
            if (!q.isEmpty()) {
                String hay = ((c.getName() == null ? "" : c.getName()) + " "
                        + (c.getEmail() == null ? "" : c.getEmail())).toLowerCase(Locale.ROOT);
                if (!hay.contains(q)) {
                    continue;
                }
            }
            rows.add(toRow(c, pack));
        }
        return rows;
    }

    @Transactional
    public void updateRequirements(UUID candidateId, ScreeningRequirementsDTO requirements) {
        CandidateScreeningPackEntity pack = lockPack(candidateId);
        CandidateEntity candidate = requireCandidate(candidateId);
        assertNotMoved(pack);
        if (!EDITABLE_STATUSES.contains(candidate.getStatus())) {
            throw new CommonException("Requirements can only be edited while the invitation is open or documents are submitted.");
        }
        validateRequirements(requirements);
        pack.setRequirementsJson(writeRequirements(requirements));
        boolean still = Boolean.TRUE.equals(pack.getStillEmployed());
        if (!ScreeningDocKeys.employment(requirements).isExperienceLetterIfRelieved()) {
            pack.setStillEmployed(null);
            still = false;
        }
        final boolean stillEmployed = still;
        List<CandidateScreeningDocumentEntity> orphaned = documentRepository
                .findByPackIdOrderByDocKeyAscSlotIndexAsc(pack.getId()).stream()
                .filter(d -> !ScreeningDocKeys.isKeyRequired(requirements, d.getDocKey(), stillEmployed))
                .toList();
        hardDeleteDocs(orphaned);

        if (candidate.getStatus() == CandidateStatus.DOCUMENTS_SUBMITTED
                && !isComplete(pack, requirements, stillEmployed)) {
            candidate.setStatus(CandidateStatus.DOCUMENT_INVITATION_SENT);
            candidateRepository.save(candidate);
        }
        packRepository.save(pack);
    }

    public List<ScreeningDocumentViewDTO> listDocuments(UUID candidateId) {
        requireCandidate(candidateId);
        CandidateScreeningPackEntity pack = requirePack(candidateId);
        return sortedDocs(pack.getId()).stream().map(this::toDocView).toList();
    }

    @Transactional
    public void approve(UUID candidateId) {
        decide(candidateId, true);
    }

    @Transactional
    public void reject(UUID candidateId) {
        decide(candidateId, false);
    }

    /** Approve / Reject. The recruiter can switch the decision until the candidate moves to Compensation. */
    private void decide(UUID candidateId, boolean approve) {
        CandidateScreeningPackEntity pack = lockPack(candidateId);
        CandidateEntity candidate = requireCandidate(candidateId);
        assertNotMoved(pack);
        if (!REVIEWABLE_STATUSES.contains(candidate.getStatus())) {
            throw new CommonException("Documents can only be reviewed after the candidate submits them.");
        }
        CandidateStatus target = approve ? CandidateStatus.DOCUMENTS_APPROVED : CandidateStatus.DOCUMENTS_REJECTED;
        if (candidate.getStatus() == target) {
            return;
        }
        if (approve && !isComplete(pack, readRequirements(pack.getRequirementsJson()),
                Boolean.TRUE.equals(pack.getStillEmployed()))) {
            throw new CommonException("Cannot approve — required documents are incomplete.");
        }
        boolean alreadyExpired = isLinkExpired(candidate, pack);
        candidate.setStatus(target);
        candidateRepository.save(candidate);
        pack.setReviewLocked(true);
        if (!alreadyExpired) {
            pack.setReviewedAt(IstTime.now());
        }
        pack.setReviewedBy(securityUtils.getCurrentUserId());
        pack.setSessionToken(null);
        pack.setSessionExpiresAt(null);
        packRepository.save(pack);
    }

    /** Undo Approve / Reject: candidate can edit again on the same link. Not possible once the link expired. */
    @Transactional
    public void reopen(UUID candidateId) {
        CandidateScreeningPackEntity pack = lockPack(candidateId);
        CandidateEntity candidate = requireCandidate(candidateId);
        assertNotMoved(pack);
        if (!DECIDED_STATUSES.contains(candidate.getStatus())) {
            throw new CommonException("Only approved or rejected documents can be reopened.");
        }
        if (isLinkExpired(candidate, pack)) {
            throw new CommonException("The candidate's link has expired. Use Restart screening to send a fresh invite — existing documents will be discarded.");
        }
        candidate.setStatus(CandidateStatus.DOCUMENTS_SUBMITTED);
        candidateRepository.save(candidate);
        pack.setReviewLocked(false);
        pack.setReviewedAt(null);
        pack.setReviewedBy(null);
        packRepository.save(pack);
    }

    /** Discard documents, expire the old link and Access Code, and send a fresh invite. */
    @Transactional
    public void restart(UUID candidateId, ScreeningRequirementsDTO requirements) {
        CandidateScreeningPackEntity pack = lockPack(candidateId);
        CandidateEntity candidate = requireCandidate(candidateId);
        assertNotMoved(pack);
        if (!RESTARTABLE_STATUSES.contains(candidate.getStatus())) {
            throw new CommonException("Screening can only be restarted from the Screening Pool statuses.");
        }
        ScreeningRequirementsDTO req = requirements != null ? requirements : readRequirements(pack.getRequirementsJson());
        validateRequirements(req);

        hardDeleteDocs(documentRepository.findByPackIdOrderByDocKeyAscSlotIndexAsc(pack.getId()));
        documentRepository.hardDeleteByPackId(pack.getId());

        String accessCode = generateAccessCode();
        UUID token = UUID.randomUUID();
        pack.setAccessToken(token);
        pack.setAccessCodeHash(passwordEncoder.encode(accessCode));
        pack.setRequirementsJson(writeRequirements(req));
        pack.setStillEmployed(null);
        pack.setReviewLocked(false);
        pack.setInvitedAt(IstTime.now());
        pack.setSubmittedAt(null);
        pack.setReviewedAt(null);
        pack.setReviewedBy(null);
        pack.setSessionToken(null);
        pack.setSessionExpiresAt(null);
        packRepository.save(pack);

        candidate.setStatus(CandidateStatus.DOCUMENT_INVITATION_SENT);
        candidateRepository.save(candidate);
        sendInviteEmail(candidate, token, accessCode);
    }

    /** Drop the screening entirely and return the candidate to the Interview Pool as QUALIFIED. */
    @Transactional
    public void cancel(UUID candidateId) {
        CandidateScreeningPackEntity pack = lockPack(candidateId);
        CandidateEntity candidate = requireCandidate(candidateId);
        assertNotMoved(pack);
        if (!EDITABLE_STATUSES.contains(candidate.getStatus())) {
            throw new CommonException("Screening can only be cancelled while the invitation is open or documents are submitted.");
        }
        hardDeleteDocs(documentRepository.findByPackIdOrderByDocKeyAscSlotIndexAsc(pack.getId()));
        documentRepository.hardDeleteByPackId(pack.getId());
        packRepository.hardDeleteById(pack.getId());

        candidate.setStatus(CandidateStatus.QUALIFIED);
        candidateRepository.save(candidate);
    }

    /** Mark packs moved when candidates leave for Compensation. */
    @Transactional
    public void markMovedFurther(List<UUID> candidateIds) {
        if (candidateIds == null || candidateIds.isEmpty()) {
            return;
        }
        for (UUID id : candidateIds) {
            packRepository.findByCandidateId(id).ifPresent(pack -> {
                pack.setMovedFurther(true);
                pack.setReviewLocked(true);
                packRepository.save(pack);
            });
        }
    }

    // ── Public portal ─────────────────────────────────────────────────────

    /** Always serves the page; the page itself shows invalid / expired states via {@link #publicMeta}. */
    public String portalHtml(UUID token) {
        try {
            Resource resource = new ClassPathResource("public/screening-portal/index.html");
            String html = StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
            return html.replace("{{TOKEN}}", token.toString())
                    .replace("{{APP_BASE}}", trimSlash(appBaseUrl));
        } catch (Exception e) {
            log.error("Failed to load screening portal HTML", e);
            throw new CommonException("Document portal is temporarily unavailable.");
        }
    }

    public Map<String, Object> publicMeta(UUID token) {
        CandidateScreeningPackEntity pack = requirePackByToken(token);
        CandidateEntity candidate = requireCandidatePublic(pack.getCandidateId());
        boolean expired = isLinkExpired(candidate, pack);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("expired", expired);
        if (!expired) {
            map.put("candidateName", candidate.getName());
            map.put("email", candidate.getEmail());
        }
        return map;
    }

    @Transactional
    public Map<String, Object> unlock(UUID token, String accessCode) {
        CandidateScreeningPackEntity pack = requirePackByToken(token);
        CandidateEntity candidate = requireCandidatePublic(pack.getCandidateId());
        assertLinkOpen(candidate, pack);
        if (accessCode == null || accessCode.isBlank()
                || !passwordEncoder.matches(accessCode.trim(), pack.getAccessCodeHash())) {
            throw new CommonException("That Access Code doesn't match. Check the code in your email and try again.");
        }
        UUID session = UUID.randomUUID();
        pack.setSessionToken(session);
        pack.setSessionExpiresAt(IstTime.now().plusHours(SESSION_HOURS));
        packRepository.save(pack);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("sessionToken", session.toString());
        map.put("expiresAt", pack.getSessionExpiresAt().toString());
        return map;
    }

    public Map<String, Object> publicRequirementsAndDocs(UUID token, UUID sessionToken) {
        CandidateScreeningPackEntity pack = requireUnlockedPack(token, sessionToken);
        CandidateEntity candidate = requireCandidatePublic(pack.getCandidateId());
        ScreeningRequirementsDTO requirements = readRequirements(pack.getRequirementsJson());
        List<Map<String, Object>> docs = sortedDocs(pack.getId()).stream()
                .map(this::toPublicDoc)
                .toList();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("candidateName", candidate.getName());
        map.put("email", candidate.getEmail());
        map.put("hasPhoto", candidate.getPhotoUrl() != null && !candidate.getPhotoUrl().isBlank());
        map.put("status", candidate.getStatus().name());
        map.put("locked", isViewOnly(candidate, pack));
        map.put("stillEmployed", pack.getStillEmployed());
        map.put("submittedAt", pack.getSubmittedAt());
        map.put("linkExpiresAt", linkExpiresAt(candidate, pack));
        map.put("maxFileBytes", MAX_FILE_BYTES);
        map.put("requirements", requirements);
        map.put("documents", docs);
        return map;
    }

    /**
     * Single submit: the browser sends every new file plus a manifest in one request. Nothing is
     * written to storage before this call, and if this call fails every file it stored is removed
     * in the background — so an interrupted candidate never leaves half a submission behind.
     */
    @Transactional
    public void submit(UUID token, UUID sessionToken, String manifestJson, Map<String, MultipartFile> files) {
        List<String> storedThisRequest = new ArrayList<>();
        fileCleanup.deleteOnRollback(storedThisRequest);

        CandidateScreeningPackEntity pack = packRepository.lockByAccessToken(token)
                .orElseThrow(() -> new ResourceNotFoundException("This document link is invalid or no longer exists."));
        CandidateEntity candidate = requireCandidatePublic(pack.getCandidateId());
        assertLinkOpen(candidate, pack);
        assertSession(pack, sessionToken);
        if (isViewOnly(candidate, pack) || !EDITABLE_STATUSES.contains(candidate.getStatus())) {
            throw new CommonException("Your documents are under review and can no longer be changed.");
        }

        ScreeningSubmitManifest manifest = readManifest(manifestJson);
        ScreeningRequirementsDTO req = readRequirements(pack.getRequirementsJson());
        boolean expLetterAsked = ScreeningDocKeys.employment(req).isExperienceLetterIfRelieved();
        Boolean still = expLetterAsked ? manifest.getStillEmployed() : null;
        if (expLetterAsked && still == null) {
            throw new CommonException("Please tell us whether you are still working at your most recent company.");
        }
        boolean stillEmployed = Boolean.TRUE.equals(still);

        Map<UUID, CandidateScreeningDocumentEntity> existing = documentRepository
                .findByPackIdOrderByDocKeyAscSlotIndexAsc(pack.getId()).stream()
                .collect(Collectors.toMap(CandidateScreeningDocumentEntity::getId, d -> d));
        Map<String, MultipartFile> parts = files == null ? Map.of() : files;

        List<ScreeningSubmitManifest.Item> items = manifest.getItems() == null ? List.of() : manifest.getItems();
        List<ScreeningSubmitManifest.Item> previous = new ArrayList<>();
        Set<String> slotsSeen = new HashSet<>();
        Set<UUID> keptIds = new HashSet<>();
        for (ScreeningSubmitManifest.Item item : items) {
            String key = item.getDocKey();
            if (key == null || !ScreeningDocKeys.isKeyRequired(req, key, stillEmployed)) {
                throw new CommonException("A document in your submission is not part of your checklist. Please refresh and try again.");
            }
            int slot = item.getSlotIndex() == null ? 0 : item.getSlotIndex();
            validateSlot(key, slot);
            if (!slotsSeen.add(key + "#" + slot)) {
                throw new CommonException("The same document was added twice. Please refresh and try again.");
            }
            if (item.getKeepDocumentId() != null) {
                CandidateScreeningDocumentEntity kept = existing.get(item.getKeepDocumentId());
                if (kept == null || !kept.getDocKey().equals(key)
                        || (!ScreeningDocKeys.PREVIOUS_COMPANY_EXPERIENCE.equals(key) && kept.getSlotIndex() != slot)) {
                    throw new CommonException("One of your earlier files is no longer available. Please refresh and upload it again.");
                }
                keptIds.add(kept.getId());
            } else {
                validateFile(parts.get(item.getFilePart()));
            }
            if (ScreeningDocKeys.PREVIOUS_COMPANY_EXPERIENCE.equals(key)) {
                previous.add(item);
            }
        }
        assertSubmissionComplete(req, stillEmployed, slotsSeen);

        // Previous-company letters are renumbered 0..n-1 in the order the candidate sees them.
        previous.sort(Comparator.comparingInt(i -> i.getSlotIndex() == null ? 0 : i.getSlotIndex()));
        Map<ScreeningSubmitManifest.Item, Integer> previousSlot = new IdentityHashMap<>();
        for (int i = 0; i < previous.size(); i++) {
            previousSlot.put(previous.get(i), i);
        }

        List<CandidateScreeningDocumentEntity> newRows = new ArrayList<>();
        LocalDateTime now = IstTime.now();
        for (ScreeningSubmitManifest.Item item : items) {
            int slot = previousSlot.getOrDefault(item, item.getSlotIndex() == null ? 0 : item.getSlotIndex());
            if (item.getKeepDocumentId() != null) {
                CandidateScreeningDocumentEntity kept = existing.get(item.getKeepDocumentId());
                if (kept.getSlotIndex() != slot) {
                    kept.setSlotIndex(slot);
                    documentRepository.save(kept);
                }
                continue;
            }
            MultipartFile file = parts.get(item.getFilePart());
            String stored = fileStorageService.store(file, SCREENING_DOCS_FOLDER);
            storedThisRequest.add(stored);
            newRows.add(CandidateScreeningDocumentEntity.builder()
                    .packId(pack.getId())
                    .docKey(item.getDocKey())
                    .slotIndex(slot)
                    .blobUrl(stored)
                    .originalFilename(safeFilename(file.getOriginalFilename()))
                    .uploadedAt(now)
                    .build());
        }

        hardDeleteDocs(existing.values().stream().filter(d -> !keptIds.contains(d.getId())).toList());
        documentRepository.saveAll(newRows);

        pack.setStillEmployed(still);
        pack.setSubmittedAt(now);
        packRepository.save(pack);
        candidate.setStatus(CandidateStatus.DOCUMENTS_SUBMITTED);
        candidateRepository.save(candidate);
    }

    public Resource loadPublicFile(UUID token, UUID sessionToken, UUID documentId) {
        CandidateScreeningPackEntity pack = requireUnlockedPack(token, sessionToken);
        CandidateScreeningDocumentEntity doc = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("Document not found"));
        if (!pack.getId().equals(doc.getPackId())) {
            throw new ResourceNotFoundException("Document not found");
        }
        return fileStorageService.load(doc.getBlobUrl());
    }

    public String publicFileName(UUID documentId) {
        return documentRepository.findById(documentId)
                .map(CandidateScreeningDocumentEntity::getOriginalFilename)
                .orElse(null);
    }

    public Resource loadPublicPhoto(UUID token, UUID sessionToken) {
        CandidateScreeningPackEntity pack = requireUnlockedPack(token, sessionToken);
        CandidateEntity candidate = requireCandidatePublic(pack.getCandidateId());
        if (candidate.getPhotoUrl() == null || candidate.getPhotoUrl().isBlank()) {
            throw new ResourceNotFoundException("Photo not found");
        }
        return fileStorageService.load(candidate.getPhotoUrl());
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private void hardDeleteDocs(List<CandidateScreeningDocumentEntity> docs) {
        if (docs == null || docs.isEmpty()) {
            return;
        }
        documentRepository.hardDeleteByIds(docs.stream().map(CandidateScreeningDocumentEntity::getId).toList());
        fileCleanup.deleteAfterCommit(docs.stream().map(CandidateScreeningDocumentEntity::getBlobUrl).toList());
    }

    private void sendInviteEmail(CandidateEntity candidate, UUID token, String accessCode) {
        String portalUrl = trimSlash(appBaseUrl) + "/api/v1/public/screening/" + token;
        emailTemplates.sendCandidateAsync(
                candidate.getEmail(),
                emailTemplates.documentSubmissionInvite(candidate.getName(), accessCode, portalUrl),
                false,
                null);
    }

    private void validateRequirements(ScreeningRequirementsDTO req) {
        if (!ScreeningDocKeys.hasAny(req)) {
            throw new CommonException("Select at least one document requirement.");
        }
        ScreeningRequirementsDTO.Education edu = ScreeningDocKeys.education(req);
        if (edu.isIntermediate() && edu.isDiploma()) {
            throw new CommonException("Choose either Intermediate or Diploma, not both.");
        }
    }

    private void validateSlot(String key, int slot) {
        if (ScreeningDocKeys.PAYSLIP.equals(key)) {
            if (slot < 1 || slot > 3) {
                throw new CommonException("Payslip slot must be 1, 2 or 3.");
            }
        } else if (ScreeningDocKeys.PREVIOUS_COMPANY_EXPERIENCE.equals(key)) {
            if (slot < 0 || slot >= MAX_PREVIOUS_LETTERS) {
                throw new CommonException("You can add up to " + MAX_PREVIOUS_LETTERS + " previous company letters.");
            }
        } else if (slot != 0) {
            throw new CommonException("Invalid document slot.");
        }
    }

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new CommonException("One of the selected files is missing or empty. Please choose it again.");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new CommonException("\"" + safeFilename(file.getOriginalFilename()) + "\" is larger than 3 MB.");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1) : "";
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new CommonException("Only PDF, JPG, PNG, DOC or DOCX files are accepted.");
        }
    }

    private void assertSubmissionComplete(ScreeningRequirementsDTO req, boolean stillEmployed, Set<String> slots) {
        for (String key : ScreeningDocKeys.requiredSingleKeys(req, stillEmployed)) {
            if (!slots.contains(key + "#0")) {
                throw new CommonException("Please add your " + ScreeningDocKeys.label(key, 0) + " before submitting.");
            }
        }
        if (ScreeningDocKeys.employment(req).isPayslipsLast3Months()) {
            for (int i = 1; i <= 3; i++) {
                if (!slots.contains(ScreeningDocKeys.PAYSLIP + "#" + i)) {
                    throw new CommonException("Please add all three payslips before submitting.");
                }
            }
        }
    }

    private boolean isComplete(CandidateScreeningPackEntity pack, ScreeningRequirementsDTO req, boolean stillEmployed) {
        Map<String, Set<Integer>> present = new HashMap<>();
        for (CandidateScreeningDocumentEntity doc : documentRepository.findByPackIdOrderByDocKeyAscSlotIndexAsc(pack.getId())) {
            present.computeIfAbsent(doc.getDocKey(), k -> new HashSet<>()).add(doc.getSlotIndex());
        }
        for (String key : ScreeningDocKeys.requiredSingleKeys(req, stillEmployed)) {
            Set<Integer> slots = present.get(key);
            if (slots == null || !slots.contains(0)) {
                return false;
            }
        }
        if (ScreeningDocKeys.employment(req).isPayslipsLast3Months()) {
            Set<Integer> slips = present.getOrDefault(ScreeningDocKeys.PAYSLIP, Set.of());
            return slips.contains(1) && slips.contains(2) && slips.contains(3);
        }
        return true;
    }

    private LocalDateTime linkExpiresAt(CandidateEntity candidate, CandidateScreeningPackEntity pack) {
        if (pack.getReviewedAt() == null) {
            return null;
        }
        boolean decided = DECIDED_STATUSES.contains(candidate.getStatus()) || Boolean.TRUE.equals(pack.getMovedFurther());
        return decided ? pack.getReviewedAt().plusHours(LINK_HOURS_AFTER_DECISION) : null;
    }

    private boolean isLinkExpired(CandidateEntity candidate, CandidateScreeningPackEntity pack) {
        LocalDateTime expiresAt = linkExpiresAt(candidate, pack);
        return expiresAt != null && IstTime.now().isAfter(expiresAt);
    }

    private void assertLinkOpen(CandidateEntity candidate, CandidateScreeningPackEntity pack) {
        if (isLinkExpired(candidate, pack)) {
            throw new ResponseStatusException(HttpStatus.GONE, "This link has expired.");
        }
    }

    private void assertSession(CandidateScreeningPackEntity pack, UUID sessionToken) {
        if (sessionToken == null || pack.getSessionToken() == null
                || !pack.getSessionToken().equals(sessionToken)
                || pack.getSessionExpiresAt() == null
                || pack.getSessionExpiresAt().isBefore(IstTime.now())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Your session has ended. Please enter your Access Code again.");
        }
    }

    private boolean isViewOnly(CandidateEntity candidate, CandidateScreeningPackEntity pack) {
        return Boolean.TRUE.equals(pack.getReviewLocked())
                || Boolean.TRUE.equals(pack.getMovedFurther())
                || !EDITABLE_STATUSES.contains(candidate.getStatus());
    }

    private void assertNotMoved(CandidateScreeningPackEntity pack) {
        if (Boolean.TRUE.equals(pack.getMovedFurther())) {
            throw new CommonException("This candidate has already moved to Compensation.");
        }
    }

    private CandidateEntity requireCandidate(UUID candidateId) {
        CandidateEntity candidate = candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
        plantDataAccess.assertPositionAccessible(candidate.getPositionId());
        return candidate;
    }

    /** Candidate lookup for public portal — token/Access Code is the auth; no recruiter session. */
    private CandidateEntity requireCandidatePublic(UUID candidateId) {
        return candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found"));
    }

    private CandidateScreeningPackEntity requirePack(UUID candidateId) {
        return packRepository.findByCandidateId(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Screening pack not found"));
    }

    private CandidateScreeningPackEntity lockPack(UUID candidateId) {
        return packRepository.lockByCandidateId(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Screening pack not found"));
    }

    private CandidateScreeningPackEntity requirePackByToken(UUID token) {
        return packRepository.findByAccessToken(token)
                .orElseThrow(() -> new ResourceNotFoundException("This document link is invalid or no longer exists."));
    }

    private CandidateScreeningPackEntity requireUnlockedPack(UUID token, UUID sessionToken) {
        CandidateScreeningPackEntity pack = requirePackByToken(token);
        assertLinkOpen(requireCandidatePublic(pack.getCandidateId()), pack);
        assertSession(pack, sessionToken);
        return pack;
    }

    private List<CandidateScreeningDocumentEntity> sortedDocs(UUID packId) {
        return documentRepository.findByPackIdOrderByDocKeyAscSlotIndexAsc(packId).stream()
                .sorted(Comparator.comparingInt((CandidateScreeningDocumentEntity d) -> ScreeningDocKeys.order(d.getDocKey()))
                        .thenComparingInt(CandidateScreeningDocumentEntity::getSlotIndex))
                .toList();
    }

    private ScreeningPoolRowDTO toRow(CandidateEntity c, CandidateScreeningPackEntity pack) {
        return ScreeningPoolRowDTO.builder()
                .candidateId(c.getId())
                .candidateName(c.getName())
                .email(c.getEmail())
                .phone(c.getPhone())
                .photoUrl(c.getPhotoUrl())
                .status(c.getStatus().name())
                .reviewLocked(pack.getReviewLocked())
                .movedFurther(pack.getMovedFurther())
                .invitedAt(pack.getInvitedAt())
                .submittedAt(pack.getSubmittedAt())
                .reviewedAt(pack.getReviewedAt())
                .requirements(readRequirements(pack.getRequirementsJson()))
                .stillEmployed(pack.getStillEmployed())
                .linkExpiresAt(linkExpiresAt(c, pack))
                .linkExpired(isLinkExpired(c, pack))
                .hasInterviewFeedback(panelMemberScoreRepository.existsByCandidateId(c.getId()))
                .build();
    }

    private ScreeningDocumentViewDTO toDocView(CandidateScreeningDocumentEntity doc) {
        return ScreeningDocumentViewDTO.builder()
                .id(doc.getId())
                .docKey(doc.getDocKey())
                .slotIndex(doc.getSlotIndex())
                .label(ScreeningDocKeys.label(doc.getDocKey(), doc.getSlotIndex()))
                .group(ScreeningDocKeys.group(doc.getDocKey()))
                .blobUrl(doc.getBlobUrl())
                .originalFilename(doc.getOriginalFilename())
                .uploadedAt(doc.getUploadedAt())
                .build();
    }

    /** Candidate-facing doc view — never exposes storage paths. */
    private Map<String, Object> toPublicDoc(CandidateScreeningDocumentEntity doc) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", doc.getId());
        map.put("docKey", doc.getDocKey());
        map.put("slotIndex", doc.getSlotIndex());
        map.put("label", ScreeningDocKeys.label(doc.getDocKey(), doc.getSlotIndex()));
        map.put("originalFilename", doc.getOriginalFilename());
        map.put("uploadedAt", doc.getUploadedAt());
        return map;
    }

    private ScreeningSubmitManifest readManifest(String json) {
        if (json == null || json.isBlank()) {
            throw new CommonException("Submission details are missing. Please try again.");
        }
        try {
            return objectMapper.readValue(json, ScreeningSubmitManifest.class);
        } catch (Exception e) {
            throw new CommonException("Submission details could not be read. Please refresh and try again.");
        }
    }

    private String writeRequirements(ScreeningRequirementsDTO dto) {
        try {
            return objectMapper.writeValueAsString(dto);
        } catch (Exception e) {
            throw new CommonException("Failed to save requirements.");
        }
    }

    private ScreeningRequirementsDTO readRequirements(String json) {
        try {
            return objectMapper.readValue(json, ScreeningRequirementsDTO.class);
        } catch (Exception e) {
            throw new CommonException("Failed to read requirements.");
        }
    }

    private String generateAccessCode() {
        StringBuilder sb = new StringBuilder(14);
        for (int i = 0; i < 14; i++) {
            sb.append(ACCESS_CODE_ALPHABET.charAt(secureRandom.nextInt(ACCESS_CODE_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String safeFilename(String name) {
        if (name == null || name.isBlank()) {
            return "document";
        }
        String base = name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        return base.length() > 200 ? base.substring(base.length() - 200) : base;
    }

    private static String maskEmail(String email) {
        if (email == null || !email.contains("@")) {
            return email;
        }
        int at = email.indexOf('@');
        String user = email.substring(0, at);
        String shown = user.length() <= 2 ? user.substring(0, 1) : user.substring(0, 2);
        return shown + "•••" + email.substring(at);
    }

    private static String trimSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
