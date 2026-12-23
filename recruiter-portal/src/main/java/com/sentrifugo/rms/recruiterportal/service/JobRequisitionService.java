package com.sentrifugo.rms.recruiterportal.service;

import com.sentrifugo.rms.common.approver.ApprovalPath;
import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.service.ApproverRoutingService;
import com.sentrifugo.rms.common.service.MailService;
import com.sentrifugo.rms.common.service.NotificationService;
import com.sentrifugo.rms.common.service.UserLocationService;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.DepartmentEntity;
import com.sentrifugo.rms.db.entity.JobPositionEntity;
import com.sentrifugo.rms.db.entity.JobRequisitionEntity;
import com.sentrifugo.rms.db.entity.LocationEntity;
import com.sentrifugo.rms.db.entity.PositionTitleEntity;
import com.sentrifugo.rms.db.entity.RequisitionApprovalHistoryEntity;
import com.sentrifugo.rms.db.entity.RequisitionApproverEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.enums.ApproverRole;
import com.sentrifugo.rms.db.enums.RequisitionStatus;
import com.sentrifugo.rms.db.repository.DepartmentRepository;
import com.sentrifugo.rms.db.repository.JobPositionRepository;
import com.sentrifugo.rms.db.repository.JobRequisitionRepository;
import com.sentrifugo.rms.db.repository.LocationRepository;
import com.sentrifugo.rms.db.repository.PositionTitleRepository;
import com.sentrifugo.rms.db.repository.RequisitionApprovalHistoryRepository;
import com.sentrifugo.rms.db.repository.RequisitionApproverRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import com.sentrifugo.rms.recruiterportal.dto.ApprovalActionRequest;
import com.sentrifugo.rms.recruiterportal.dto.ApprovalScopeRowDTO;
import com.sentrifugo.rms.recruiterportal.dto.JobRequisitionDTO;
import com.sentrifugo.rms.recruiterportal.dto.RequisitionApprovalHistoryDTO;
import com.sentrifugo.rms.recruiterportal.dto.RequisitionFilterOptionsDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import com.sentrifugo.rms.common.util.IstTime;
import com.sentrifugo.rms.recruiterportal.email.RmsEmailTemplates;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobRequisitionService {

    private final JobRequisitionRepository jobRequisitionRepository;
    private final JobPositionRepository jobPositionRepository;
    private final DepartmentRepository departmentRepository;
    private final PositionTitleRepository positionTitleRepository;
    private final LocationRepository locationRepository;
    private final RequisitionApproverRepository requisitionApproverRepository;
    private final RequisitionApprovalHistoryRepository approvalHistoryRepository;
    private final UserRepository userRepository;
    private final SecurityUtils securityUtils;
    private final UserLocationService userLocationService;
    private final ApproverRoutingService approverRoutingService;
    private final MailService mailService;
    private final NotificationService notificationService;
    private final RmsEmailTemplates emailTemplates;
    private final ApprovalScopeSupport approvalScopeSupport;
    private final ManageRequisitionsScope manageRequisitionsScope;

    /**
     * Null = Corporate (no filter). Plant users pass their location UUID.
     * Unsynced plant users get a never-matching sentinel so JPQL {@code IS NULL} does not open all rows.
     */
    private static final UUID NO_PLANT_MATCH = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private UUID plantScopeLocationId() {
        LocationScope scope = LocationScope.of(securityUtils.getCurrentUser());
        if (scope.corporate()) {
            return null;
        }
        return scope.locationId() != null ? scope.locationId() : NO_PLANT_MATCH;
    }

    private void assertRequisitionVisible(JobRequisitionEntity entity) {
        LocationScope scope = LocationScope.of(securityUtils.getCurrentUser());
        if (scope.corporate()) {
            return;
        }
        if (scope.locationId() == null) {
            throw new CommonException("Your work location is not set. Re-enter Recruitment from HRMS.");
        }
        // Own-location header: plant owns the approval path — always visible.
        if (scope.locationId().equals(entity.getLocationId())) {
            return;
        }
        // Corporate (or other) header that only includes this plant as a position:
        // visible only after APPROVED so plant users cannot submit/approve the wrong L1/L2 path.
        boolean hasPlantPosition = jobPositionRepository.findByRequisitionId(entity.getId()).stream()
                .anyMatch(p -> scope.locationId().equals(p.getLocationId()));
        if (hasPlantPosition
                && (entity.getStatus() == RequisitionStatus.APPROVED
                || entity.getStatus() == RequisitionStatus.FULFILLED)) {
            return;
        }
        throw new CommonException("That requisition is outside your plant scope.");
    }

    @Transactional
    public JobRequisitionDTO create(JobRequisitionDTO dto) {
        validateDates(dto);
        UUID departmentId = manageRequisitionsScope.requisitionDepartment(blankToNull(dto.getDepartmentId()));
        // Header location: Corporate may choose any; plant locked to own. Approval path is separate.
        UUID locationId = userLocationService.requireWritableLocationId(
                securityUtils.getCurrentUser(),
                manageRequisitionsScope.requisitionLocation(blankToNull(dto.getLocationId())));
        String deptCode = resolveDepartmentCode(departmentId);
        String locCode = resolveLocationCode(locationId);
        JobRequisitionEntity entity = JobRequisitionEntity.builder()
                .title(dto.getTitle())
                .description(dto.getDescription())
                .startDate(dto.getStartDate())
                .expectedFulfilmentDate(dto.getExpectedFulfilmentDate())
                .departmentId(departmentId)
                .locationId(locationId)
                .status(RequisitionStatus.NEW)
                .build();
        applyMasterSnapshots(entity, departmentId, locationId);
        ApprovalPath createPath = approverRoutingService.resolveRequisitionPath(
                approverRoutingService.isCorporateUser(securityUtils.getCurrentUserId()));
        stampApprovalLocationForPath(entity, createPath);
        entity.setRequisitionCode(generateRequisitionCode(deptCode, locCode));
        JobRequisitionEntity saved = jobRequisitionRepository.save(entity);
        return toDto(saved);
    }

    private void applyMasterSnapshots(JobRequisitionEntity entity, UUID departmentId, UUID locationId) {
        if (departmentId != null) {
            DepartmentEntity dept = departmentRepository.findById(departmentId).orElse(null);
            if (dept != null) {
                entity.setDepartmentHrmsId(dept.getHrmsId());
                entity.setDepartmentName(dept.getName());
            }
        } else {
            entity.setDepartmentHrmsId(null);
            entity.setDepartmentName(null);
        }
        if (locationId != null) {
            LocationEntity loc = locationRepository.findById(locationId).orElse(null);
            if (loc != null) {
                entity.setLocationHrmsId(loc.getHrmsId());
                entity.setLocationName(loc.getName());
            }
        } else {
            entity.setLocationHrmsId(null);
            entity.setLocationName(null);
        }
    }

    public JobRequisitionDTO update(UUID id, JobRequisitionDTO dto) {
        JobRequisitionEntity entity = jobRequisitionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Requisition not found"));
        assertRequisitionVisible(entity);
        if (entity.getStatus() != RequisitionStatus.NEW
                && entity.getStatus() != RequisitionStatus.L1_REJECTED
                && entity.getStatus() != RequisitionStatus.L2_REJECTED) {
            throw new CommonException("Only requisitions in NEW/REJECTED state can be edited.");
        }
        validateDates(dto);
        entity.setTitle(dto.getTitle());
        entity.setDescription(dto.getDescription());
        entity.setStartDate(dto.getStartDate());
        entity.setExpectedFulfilmentDate(dto.getExpectedFulfilmentDate());
        // Department / location / requisition code stay as created (scope is fixed after create).
        return toDto(jobRequisitionRepository.save(entity));
    }

    /** SCL_02: Start Date and Expected Fulfilment Date must both be future dates (and fulfilment on/after start). */
    private void validateDates(JobRequisitionDTO dto) {
        LocalDate today = IstTime.today();
        if (dto.getStartDate() != null && dto.getStartDate().isBefore(today)) {
            throw new CommonException("Start Date must be a future date.");
        }
        if (dto.getExpectedFulfilmentDate() != null && dto.getExpectedFulfilmentDate().isBefore(today)) {
            throw new CommonException("Expected Fulfilment Date must be a future date.");
        }
        if (dto.getStartDate() != null && dto.getExpectedFulfilmentDate() != null
                && dto.getExpectedFulfilmentDate().isBefore(dto.getStartDate())) {
            throw new CommonException("Expected Fulfilment Date cannot be before the Start Date.");
        }
    }

    @Transactional
    public void delete(UUID id) {
        JobRequisitionEntity entity = jobRequisitionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Requisition not found"));
        assertRequisitionVisible(entity);
        if (entity.getStatus() != RequisitionStatus.NEW) {
            throw new CommonException("Only requisitions in NEW status (not yet submitted/approved) can be deleted.");
        }
        jobPositionRepository.findByRequisitionId(id).forEach(jobPositionRepository::delete);
        jobRequisitionRepository.delete(entity);
    }

    public JobRequisitionDTO getById(UUID id) {
        JobRequisitionEntity entity = jobRequisitionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Requisition not found"));
        assertRequisitionVisible(entity);
        return toDto(entity);
    }

    public Page<JobRequisitionDTO> getAll(int page, int size) {
        return search(null, null, null, null, null, null, null, null, page, size);
    }

    /** Drives the Job Postings screen: server-side search/filter/sort/pagination, newest first. */
    public Page<JobRequisitionDTO> search(String search, RequisitionStatus status, Integer yearFrom, Integer yearTo,
                                           Integer month, String jobTitle, String department, String location,
                                           int page, int size) {
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdDate"));
        var reqScope = manageRequisitionsScope.current();
        UUID scopeLoc = plantScopeLocationId() != null ? plantScopeLocationId() : reqScope.getLocationId();
        return jobRequisitionRepository.search(
                        search, status, yearFrom, yearTo, month, jobTitle, department, location,
                        scopeLoc, reqScope.getDepartmentId(), reqScope.getPositionTitleId(), pageRequest)
                .map(this::toDto);
    }

    /** Distinct values (across existing requisitions/positions) for the Job Postings filter dropdowns. */
    public RequisitionFilterOptionsDTO getFilterOptions() {
        var reqScope = manageRequisitionsScope.current();
        UUID scopeLoc = plantScopeLocationId();
        List<String> locations = jobPositionRepository.findDistinctLocationNames();
        if (scopeLoc != null) {
            String myName = securityUtils.getCurrentUser().getLocationName();
            locations = locations.stream()
                    .filter(n -> myName != null && myName.equalsIgnoreCase(n))
                    .collect(Collectors.toList());
        } else if (reqScope.getLocationId() != null && reqScope.getLocationName() != null) {
            String scopeLocName = reqScope.getLocationName();
            locations = locations.stream()
                    .filter(n -> scopeLocName.equalsIgnoreCase(n))
                    .collect(Collectors.toList());
        }
        List<String> departments = jobPositionRepository.findDistinctDepartmentNames();
        if (reqScope.getDepartmentId() != null && reqScope.getDepartmentName() != null) {
            String scopeDeptName = reqScope.getDepartmentName();
            departments = departments.stream()
                    .filter(n -> scopeDeptName.equalsIgnoreCase(n))
                    .collect(Collectors.toList());
        }
        List<String> jobTitles = jobPositionRepository.findDistinctPositionTitleNames();
        if (reqScope.getPositionTitleId() != null && reqScope.getPositionTitleName() != null) {
            String scopeTitleName = reqScope.getPositionTitleName();
            jobTitles = jobTitles.stream()
                    .filter(n -> scopeTitleName.equalsIgnoreCase(n))
                    .collect(Collectors.toList());
        }
        return RequisitionFilterOptionsDTO.builder()
                .years(jobRequisitionRepository.findDistinctStartYears())
                .jobTitles(jobTitles)
                .departments(departments)
                .locations(locations)
                .build();
    }

    public List<JobRequisitionDTO> getApprovedForDropdown() {
        return jobRequisitionRepository
                .findApprovedForDropdownScoped(RequisitionStatus.APPROVED, plantScopeLocationId()).stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    // Statuses visible at each approval level - decided requisitions stay visible with their final
    // status (mirrors Job Postings), not just ones still awaiting this approver's action.
    private static final List<RequisitionStatus> L1_VISIBLE_STATUSES = List.of(
            RequisitionStatus.L1_PENDING, RequisitionStatus.L2_PENDING, RequisitionStatus.L3_PENDING,
            RequisitionStatus.APPROVED, RequisitionStatus.FULFILLED, RequisitionStatus.L1_REJECTED,
            RequisitionStatus.L2_REJECTED, RequisitionStatus.L3_REJECTED);
    private static final List<RequisitionStatus> L2_VISIBLE_STATUSES = List.of(
            RequisitionStatus.L2_PENDING, RequisitionStatus.L3_PENDING,
            RequisitionStatus.APPROVED, RequisitionStatus.FULFILLED, RequisitionStatus.L2_REJECTED,
            RequisitionStatus.L3_REJECTED);
    private static final List<RequisitionStatus> L3_VISIBLE_STATUSES = List.of(
            RequisitionStatus.L3_PENDING, RequisitionStatus.APPROVED, RequisitionStatus.FULFILLED,
            RequisitionStatus.L3_REJECTED);

    /**
     * Requisition Approvals queue. L1/L2 by approver work location; L3 = Corporate plant-chain.
     */
    public Page<JobRequisitionDTO> searchForApproval(String level, String search, RequisitionStatus status, int page, int size) {
        return searchForApproval(level, search, status, ApprovalScopeSupport.Filter.of(null, null, null, null), page, size);
    }

    /** U_02: approval queue narrowed by Location / Department / Requisition / Position (all optional). */
    public Page<JobRequisitionDTO> searchForApproval(String level, String search, RequisitionStatus status,
                                                     ApprovalScopeSupport.Filter filter, int page, int size) {
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdDate"));
        boolean filtered = filter != null && !filter.isEmpty();
        List<JobRequisitionEntity> queue = approvalQueue(level, search, status,
                filtered ? APPROVAL_SCOPE_FETCH : Math.max(size * 20, 200));
        if (filtered) {
            Map<UUID, List<ApprovalScopeRowDTO>> rows = approvalScopeSupport.rowsForRequisitions(queue);
            queue = queue.stream()
                    .filter(r -> filter.matchesAny(rows.get(r.getId())))
                    .collect(Collectors.toList());
        }
        List<JobRequisitionDTO> visible = queue.stream().map(this::toDto).collect(Collectors.toList());
        int from = Math.min(page * size, visible.size());
        int to = Math.min(from + size, visible.size());
        return new org.springframework.data.domain.PageImpl<>(visible.subList(from, to), pageRequest, visible.size());
    }

    /** U_02: every (requisition, position) row in this approver's queue — dropdown options across all pages. */
    public List<ApprovalScopeRowDTO> approvalScope(String level) {
        List<JobRequisitionEntity> queue = approvalQueue(level, null, null, APPROVAL_SCOPE_FETCH);
        return approvalScopeSupport.rowsForRequisitions(queue).values().stream()
                .flatMap(List::stream)
                .collect(Collectors.toList());
    }

    private static final int APPROVAL_SCOPE_FETCH = 5000;

    /** Entitlement-filtered queue for this approver slot, newest first. */
    private List<JobRequisitionEntity> approvalQueue(String level, String search, RequisitionStatus status, int fetchSize) {
        String lvl = level == null ? "L1" : level.trim().toUpperCase();
        UUID currentUserId = securityUtils.getCurrentUserId();
        RequisitionApproverEntity approver = requisitionApproverRepository.findByApproverId(currentUserId)
                .orElseThrow(() -> new CommonException("You are not configured as an approver."));

        List<RequisitionStatus> allowedStatuses;
        UUID scopeLoc;
        if ("L3".equals(lvl)) {
            if (!approverRoutingService.canActAsPlantL3(approver)) {
                throw new CommonException("Only Corporate L3 Approvers can open the L3 approval queue.");
            }
            allowedStatuses = L3_VISIBLE_STATUSES;
            scopeLoc = null;
        } else if ("L2".equals(lvl)) {
            if (approver.getApproverRole() != ApproverRole.L2) {
                throw new CommonException("You are not configured as an L2 approver.");
            }
            allowedStatuses = L2_VISIBLE_STATUSES;
            scopeLoc = approver.getLocationId();
        } else {
            if (approver.getApproverRole() != ApproverRole.L1) {
                throw new CommonException("You are not configured as an L1 approver.");
            }
            allowedStatuses = L1_VISIBLE_STATUSES;
            scopeLoc = approver.getLocationId();
        }

        Page<JobRequisitionEntity> raw = jobRequisitionRepository
                .searchForApproval(allowedStatuses, status, search, scopeLoc,
                        PageRequest.of(0, fetchSize, Sort.by(Sort.Direction.DESC, "createdDate")));
        return raw.getContent().stream()
                .filter(r -> isVisibleInApprovalQueue(approver, lvl, r))
                .collect(Collectors.toList());
    }

    /** Pending + history: only requisitions this L1/L2/L3 slot is entitled to decide. */
    private boolean isVisibleInApprovalQueue(RequisitionApproverEntity approver, String lvl, JobRequisitionEntity r) {
        ApprovalPath path = resolveApprovalPath(r, r.getCreatedBy());
        UUID l1l2Loc = approverRoutingService.resolveL1L2LocationId(path, r.getLocationId());
        if ("L3".equals(lvl)) {
            return path.needsL3() && approverRoutingService.canActAsPlantL3(approver);
        }
        if ("L2".equals(lvl)) {
            return approverRoutingService.canActAsL2(approver, l1l2Loc);
        }
        return approverRoutingService.canActAsL1(approver, l1l2Loc);
    }

    /** @deprecated use {@link #searchForApproval(String, String, RequisitionStatus, int, int)} */
    public Page<JobRequisitionDTO> searchForApproval(boolean isL2, String search, RequisitionStatus status, int page, int size) {
        return searchForApproval(isL2 ? "L2" : "L1", search, status, page, size);
    }

    /** SCL_53: chronological approval trail for the Job Postings history modal. */
    public List<RequisitionApprovalHistoryDTO> getApprovalHistory(UUID requisitionId) {
        if (!jobRequisitionRepository.existsById(requisitionId)) {
            throw new ResourceNotFoundException("Requisition not found");
        }
        List<RequisitionApprovalHistoryEntity> rows =
                approvalHistoryRepository.findByRequisitionIdOrderByCreatedDateDesc(requisitionId);
        List<String> labels = ApprovalHistoryFormatter.formatDesc(rows, RequisitionApprovalHistoryEntity::getStatus);
        List<RequisitionApprovalHistoryDTO> out = new java.util.ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            RequisitionApprovalHistoryEntity h = rows.get(i);
            out.add(RequisitionApprovalHistoryDTO.builder()
                    .id(h.getId())
                    .approverName(h.getApproverName())
                    .approvalDate(h.getOccurredAt())
                    .status(labels.get(i))
                    .comments(h.getComments())
                    .build());
        }
        return out;
    }

    @Transactional
    public void submitForApproval(List<UUID> requisitionIds) {
        UUID currentUserId = securityUtils.getCurrentUserId();
        String actorName = resolveUserName(currentUserId);

        List<JobRequisitionEntity> requisitions = jobRequisitionRepository.findAllById(requisitionIds);
        for (JobRequisitionEntity requisition : requisitions) {
            assertRequisitionVisible(requisition);
            if (requisition.getStatus() != RequisitionStatus.NEW
                    && requisition.getStatus() != RequisitionStatus.L1_REJECTED
                    && requisition.getStatus() != RequisitionStatus.L2_REJECTED
                    && requisition.getStatus() != RequisitionStatus.L3_REJECTED) {
                throw new CommonException("Requisition '" + requisition.getTitle() + "' cannot be submitted from its current state.");
            }
            List<JobPositionEntity> positions = jobPositionRepository.findByRequisitionId(requisition.getId());
            if (positions.isEmpty()) {
                throw new CommonException("Requisition '" + requisition.getTitle() + "' has no positions. Add at least one position before submitting.");
            }
            for (JobPositionEntity position : positions) {
                try {
                    manageRequisitionsScope.assertPosition(
                            position.getLocationId(), position.getDepartmentId(), position.getPositionTitleId());
                } catch (CommonException e) {
                    throw new CommonException("Requisition '" + requisition.getTitle() + "', position '"
                            + position.getPositionTitleName() + "': " + e.getMessage());
                }
            }
            if (requisition.getCreatedBy() == null) {
                requisition.setCreatedBy(currentUserId);
            }
            ApprovalPath path = resolveApprovalPath(requisition, currentUserId);
            stampApprovalLocationForPath(requisition, path);
            UUID slotLoc = approverRoutingService.resolveL1L2LocationId(path, requisition.getLocationId());
            String slotLocName = path == ApprovalPath.CORP_CHAIN
                    ? "Corporate Office" : requisition.getLocationName();
            approverRoutingService.assertCanSubmit(path, slotLoc, slotLocName);
            requisition.setStatus(RequisitionStatus.L1_PENDING);
            recordHistory(requisition.getId(), currentUserId, actorName, RequisitionStatus.L1_PENDING.name(), null);
        }
        jobRequisitionRepository.saveAll(requisitions);
        for (JobRequisitionEntity req : requisitions) {
            ApprovalPath path = resolveApprovalPath(req, currentUserId);
            notifyL1Approvers(path, req, resolveRequisitionHiringDetails(req));
        }

        // Build in-app notifications after status save; emails are async and do not block this API.
        List<JobPositionEntity> allPositions = jobPositionRepository.findByRequisitionIdIn(requisitionIds);
        Map<UUID, Long> positionCounts = allPositions.stream()
                .collect(Collectors.groupingBy(JobPositionEntity::getRequisitionId, Collectors.counting()));
        for (JobRequisitionEntity requisition : requisitions) {
            long positionCount = positionCounts.getOrDefault(requisition.getId(), 0L);
            String code = requisition.getRequisitionCode() != null ? requisition.getRequisitionCode() : requisition.getTitle();
            notificationService.notifyAdminsAndRecruiters(
                    NotificationService.TYPE_REQUISITION_SUBMITTED,
                    "New requisition submitted for approval: " + code
                            + " — " + positionCount + " position" + (positionCount == 1 ? "" : "s") + ".",
                    currentUserId);
        }
    }

    @Transactional
    public void approveOrReject(ApprovalActionRequest request) {
        if (request.getComments() == null || request.getComments().isBlank()) {
            throw new CommonException("Comments are required.");
        }
        UUID currentUserId = securityUtils.getCurrentUserId();
        RequisitionApproverEntity approver = requisitionApproverRepository.findByApproverId(currentUserId)
                .orElseThrow(() -> new CommonException("You are not configured as an approver."));
        String actorName = resolveUserName(currentUserId);

        List<JobRequisitionEntity> requisitions = jobRequisitionRepository.findAllById(request.getRequisitionIds());

        for (JobRequisitionEntity requisition : requisitions) {
            ApprovalPath path = resolveApprovalPath(requisition, requisition.getCreatedBy());
            RequisitionStatus before = requisition.getStatus();

            UUID l1l2Loc = approverRoutingService.resolveL1L2LocationId(path, requisition.getLocationId());
            if (before == RequisitionStatus.L3_PENDING) {
                if (!approverRoutingService.canActAsPlantL3(approver)) {
                    throw new CommonException("Only Corporate L3 Approvers can decide L3.");
                }
                if (!path.needsL3()) {
                    throw new CommonException("Corporate-created requisitions do not use L3.");
                }
                requisition.setStatus(request.isApprove() ? RequisitionStatus.APPROVED : RequisitionStatus.L3_REJECTED);
                if (request.isApprove()) {
                    activatePositions(requisition.getId());
                }
            } else if (approver.getApproverRole() == ApproverRole.L1) {
                if (before != RequisitionStatus.L1_PENDING) {
                    throw new CommonException("Requisition '" + requisition.getTitle() + "' is not awaiting L1 approval.");
                }
                if (!approverRoutingService.canActAsL1(approver, l1l2Loc)) {
                    throw new CommonException("You are not an L1 Approver for this requisition.");
                }
                requisition.setStatus(request.isApprove() ? RequisitionStatus.L2_PENDING : RequisitionStatus.L1_REJECTED);
            } else if (approver.getApproverRole() == ApproverRole.L2) {
                if (before != RequisitionStatus.L2_PENDING) {
                    throw new CommonException("Requisition '" + requisition.getTitle() + "' is not awaiting L2 approval.");
                }
                if (!approverRoutingService.canActAsL2(approver, l1l2Loc)) {
                    throw new CommonException("You are not an L2 Approver for this requisition.");
                }
                if (request.isApprove()) {
                    if (path.needsL3()) {
                        requisition.setStatus(RequisitionStatus.L3_PENDING);
                    } else {
                        requisition.setStatus(RequisitionStatus.APPROVED);
                        activatePositions(requisition.getId());
                    }
                } else {
                    requisition.setStatus(RequisitionStatus.L2_REJECTED);
                }
            } else if (approver.getApproverRole() == ApproverRole.L3) {
                throw new CommonException("This requisition is not awaiting L3 approval.");
            } else {
                throw new CommonException("Unsupported approver role.");
            }
            requisition.setComments(request.getComments());
            recordHistory(requisition.getId(), currentUserId, actorName, requisition.getStatus().name(), request.getComments());
        }
        jobRequisitionRepository.saveAll(requisitions);

        for (JobRequisitionEntity req : requisitions) {
            List<UUID> owners = resolveOwnerRecipients(req);
            RmsEmailTemplates.HiringDetails details = resolveRequisitionHiringDetails(req);
            String code = req.getRequisitionCode() != null ? req.getRequisitionCode() : req.getTitle();
            RequisitionStatus st = req.getStatus();
            ApprovalPath path = resolveApprovalPath(req, req.getCreatedBy());
            if (st == RequisitionStatus.L2_PENDING) {
                notifyL2Approvers(path, req, owners, details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_REQUISITION_APPROVED,
                        "Requisition approved at L1 — awaiting L2: " + code + ".",
                        currentUserId);
            } else if (st == RequisitionStatus.L3_PENDING) {
                notifyPlantL3Approvers(owners, details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_REQUISITION_APPROVED,
                        "Requisition approved at L2 — awaiting L3: " + code + ".",
                        currentUserId);
            } else if (st == RequisitionStatus.APPROVED) {
                String level = path.needsL3() ? "L3" : "L2";
                notifyUsersAboutDecision(null, null, owners, level, true, "The requisition is now approved.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_REQUISITION_APPROVED,
                        "Requisition approved: " + code + ".",
                        currentUserId);
            } else if (st == RequisitionStatus.L1_REJECTED) {
                notifyUsersAboutDecision(null, null, owners, "L1", false, "The requisition was rejected at L1.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_REQUISITION_REJECTED,
                        "Requisition rejected at L1: " + code + ".", currentUserId);
            } else if (st == RequisitionStatus.L2_REJECTED) {
                notifyUsersAboutDecision(null, null, owners, "L2", false, "The requisition was rejected at L2.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_REQUISITION_REJECTED,
                        "Requisition rejected at L2: " + code + ".", currentUserId);
            } else if (st == RequisitionStatus.L3_REJECTED) {
                notifyUsersAboutDecision(null, null, owners, "L3", false, "The requisition was rejected at L3.", details);
                notificationService.notifyAdminsAndRecruitersInApp(
                        NotificationService.TYPE_REQUISITION_REJECTED,
                        "Requisition rejected at L3: " + code + ".", currentUserId);
            }
        }
    }

    private void activatePositions(UUID requisitionId) {
        jobPositionRepository.findByRequisitionId(requisitionId).forEach(position -> {
            position.setStatus(com.sentrifugo.rms.db.enums.PositionStatus.ACTIVE);
            jobPositionRepository.save(position);
        });
    }

    private ApprovalPath resolveApprovalPath(JobRequisitionEntity requisition, UUID actorHint) {
        UUID actor = requisition.getCreatedBy() != null ? requisition.getCreatedBy() : actorHint;
        return approverRoutingService.resolveRequisitionPath(
                approverRoutingService.isCorporateUser(actor));
    }

    private UUID resolveApprovalLocationId(JobRequisitionEntity requisition) {
        if (requisition.getApprovalLocationId() != null) {
            return requisition.getApprovalLocationId();
        }
        return requisition.getLocationId();
    }

    /**
     * Stamp approval_location for L1/L2 queue scoping:
     * plant-created → job location; Corporate-created → Corporate Office.
     */
    private void stampApprovalLocationForPath(JobRequisitionEntity requisition, ApprovalPath path) {
        if (path == ApprovalPath.PLANT_CHAIN) {
            requisition.setApprovalLocationId(requisition.getLocationId());
            return;
        }
        UUID corporateId = approverRoutingService.resolveCorporateLocationId();
        if (corporateId == null) {
            throw new CommonException("Corporate location is not configured.");
        }
        requisition.setApprovalLocationId(corporateId);
    }

    private void notifyL1Approvers(ApprovalPath path, JobRequisitionEntity req,
                                   RmsEmailTemplates.HiringDetails details) {
        try {
            UUID loc = approverRoutingService.resolveL1L2LocationId(path, req.getLocationId());
            for (RequisitionApproverEntity approver : approverRoutingService.findL1Approvers(loc)) {
                userRepository.findById(approver.getApproverId()).ifPresent(u -> {
                    if (u.getEmail() != null) {
                        emailTemplates.sendAsync(u.getEmail(),
                                emailTemplates.approverSubmission(u.getName(), "Requisition", "L1", details));
                    }
                });
            }
        } catch (Exception e) {
            log.warn("Failed to notify L1 requisition approvers: {}", e.getMessage());
        }
    }

    private void notifyL2Approvers(ApprovalPath path, JobRequisitionEntity req,
                                   Collection<UUID> owners, RmsEmailTemplates.HiringDetails details) {
        try {
            Set<String> sentEmails = new HashSet<>();
            UUID loc = approverRoutingService.resolveL1L2LocationId(path, req.getLocationId());
            for (RequisitionApproverEntity approver : approverRoutingService.findL2Approvers(loc)) {
                userRepository.findById(approver.getApproverId()).ifPresent(u -> {
                    if (u.getEmail() != null && sentEmails.add(u.getEmail().trim().toLowerCase())) {
                        emailTemplates.sendAsync(u.getEmail(), emailTemplates.approvalDecisionNotice(
                                u.getName(), "Requisition", "L1", true, "Awaiting your L2 approval.", details));
                    }
                });
            }
            if (owners != null) {
                for (UUID ownerId : owners) {
                    if (ownerId == null) continue;
                    userRepository.findById(ownerId).ifPresent(u -> {
                        if (u.getEmail() != null && sentEmails.add(u.getEmail().trim().toLowerCase())) {
                            emailTemplates.sendAsync(u.getEmail(), emailTemplates.approvalDecisionNotice(
                                    u.getName(), "Requisition", "L1", true, "Awaiting L2 approval.", details));
                        }
                    });
                }
            }
        } catch (Exception e) {
            log.warn("Failed to notify L2 after L1: {}", e.getMessage());
        }
    }

    private void notifyPlantL3Approvers(Collection<UUID> owners, RmsEmailTemplates.HiringDetails details) {
        try {
            Set<String> sentEmails = new HashSet<>();
            for (RequisitionApproverEntity approver : approverRoutingService.findPlantL3()) {
                userRepository.findById(approver.getApproverId()).ifPresent(u -> {
                    if (u.getEmail() != null && sentEmails.add(u.getEmail().trim().toLowerCase())) {
                        emailTemplates.sendAsync(u.getEmail(), emailTemplates.approvalDecisionNotice(
                                u.getName(), "Requisition", "L2", true, "Awaiting your L3 approval.", details));
                    }
                });
            }
            if (owners != null) {
                for (UUID ownerId : owners) {
                    if (ownerId == null) continue;
                    userRepository.findById(ownerId).ifPresent(u -> {
                        if (u.getEmail() != null && sentEmails.add(u.getEmail().trim().toLowerCase())) {
                            emailTemplates.sendAsync(u.getEmail(), emailTemplates.approvalDecisionNotice(
                                    u.getName(), "Requisition", "L2", true, "Awaiting L3 approval.", details));
                        }
                    });
                }
            }
        } catch (Exception e) {
            log.warn("Failed to notify L3 after L2: {}", e.getMessage());
        }
    }

    private RmsEmailTemplates.HiringDetails resolveRequisitionHiringDetails(JobRequisitionEntity req) {
        String reqCode = req.getRequisitionCode() != null ? req.getRequisitionCode() : req.getTitle();
        List<JobPositionEntity> positions = jobPositionRepository.findByRequisitionId(req.getId());
        String positionNames = positions.stream()
                .map(p -> positionTitleRepository.findById(p.getPositionTitleId()).map(PositionTitleEntity::getName).orElse(null))
                .filter(n -> n != null && !n.isBlank())
                .distinct()
                .collect(Collectors.joining(", "));
        String locationNames = positions.stream()
                .map(p -> locationRepository.findById(p.getLocationId()).map(LocationEntity::getName).orElse(null))
                .filter(n -> n != null && !n.isBlank())
                .distinct()
                .collect(Collectors.joining(", "));
        return RmsEmailTemplates.HiringDetails.of(null, reqCode,
                positionNames.isBlank() ? null : positionNames,
                locationNames.isBlank() ? null : locationNames);
    }

    /**
     * Creator and/or submitter for ownership emails. When they differ, both are included (deduped).
     * Submitter = most recent L1_PENDING history actor.
     */
    private List<UUID> resolveOwnerRecipients(JobRequisitionEntity req) {
        LinkedHashSet<UUID> ids = new LinkedHashSet<>();
        if (req.getCreatedBy() != null) {
            ids.add(req.getCreatedBy());
        }
        approvalHistoryRepository.findByRequisitionIdOrderByCreatedDateDesc(req.getId()).stream()
                .filter(h -> RequisitionStatus.L1_PENDING.name().equals(h.getStatus()))
                .map(RequisitionApprovalHistoryEntity::getApproverId)
                .filter(id -> id != null)
                .findFirst()
                .ifPresent(ids::add);
        return List.copyOf(ids);
    }

    @Transactional
    public void markFulfilled(UUID id) {
        JobRequisitionEntity entity = jobRequisitionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Requisition not found"));
        if (entity.getStatus() != RequisitionStatus.APPROVED) {
            throw new CommonException("Only approved requisitions can be marked as fulfilled.");
        }
        entity.setStatus(RequisitionStatus.FULFILLED);
        jobRequisitionRepository.save(entity);
    }

    /** Undo "Mark Fulfilled" - reopens the requisition back to APPROVED. */
    @Transactional
    public void unmarkFulfilled(UUID id) {
        JobRequisitionEntity entity = jobRequisitionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Requisition not found"));
        if (entity.getStatus() != RequisitionStatus.FULFILLED) {
            throw new CommonException("Only fulfilled requisitions can be reopened.");
        }
        entity.setStatus(RequisitionStatus.APPROVED);
        jobRequisitionRepository.save(entity);
    }

    private void recordHistory(UUID requisitionId, UUID actorId, String actorName, String status, String comments) {
        approvalHistoryRepository.save(RequisitionApprovalHistoryEntity.builder()
                .requisitionId(requisitionId)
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
                                emailTemplates.approverSubmission(u.getName(), "Requisition", level, details));
                    }
                });
            }
        } catch (Exception e) {
            log.warn("Failed to notify {} requisition approvers: {}", role, e.getMessage());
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
                                    u.getName(), "Requisition", decidedByLevel, approved, nextHint, details));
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
                                    u.getName(), "Requisition", decidedByLevel, approved, nextHint, details));
                        }
                    });
                }
            }
        } catch (Exception e) {
            log.warn("Failed to send requisition decision emails: {}", e.getMessage());
        }
    }


    private String generateRequisitionCode(String departmentCode, String locationCode) {
        Long seq = jobRequisitionRepository.nextRequisitionCodeSeq();
        String year = String.valueOf(IstTime.today().getYear());
        String seqPart = String.format("%05d", seq);
        StringBuilder sb = new StringBuilder("REQ");
        if (departmentCode != null && !departmentCode.isBlank()) {
            sb.append('-').append(departmentCode.trim().toUpperCase());
        }
        if (locationCode != null && !locationCode.isBlank()) {
            sb.append('-').append(locationCode.trim().toUpperCase());
        }
        sb.append('-').append(year).append('-').append(seqPart);
        return sb.toString();
    }

    private UUID blankToNull(UUID id) {
        return id;
    }

    private String resolveDepartmentCode(UUID departmentId) {
        if (departmentId == null) {
            return null;
        }
        DepartmentEntity dept = departmentRepository.findById(departmentId)
                .orElseThrow(() -> new CommonException("Selected department was not found."));
        if (dept.getCode() == null || dept.getCode().isBlank()) {
            throw new CommonException("Selected department does not have a code. Sync departments from HRMS in Admin → Departments.");
        }
        return dept.getCode().trim().toUpperCase();
    }

    private String resolveLocationCode(UUID locationId) {
        if (locationId == null) {
            return null;
        }
        LocationEntity loc = locationRepository.findById(locationId)
                .orElseThrow(() -> new CommonException("Selected location was not found."));
        if (loc.getCode() == null || loc.getCode().isBlank()) {
            throw new CommonException("Selected location does not have a code. Sync locations from HRMS in Admin → Locations.");
        }
        return loc.getCode().trim().toUpperCase();
    }

    private JobRequisitionDTO toDto(JobRequisitionEntity entity) {
        String departmentName = entity.getDepartmentName();
        String departmentCode = null;
        if (entity.getDepartmentId() != null) {
            DepartmentEntity dept = departmentRepository.findById(entity.getDepartmentId()).orElse(null);
            if (dept != null) {
                if (departmentName == null || departmentName.isBlank()) {
                    departmentName = dept.getName();
                }
                departmentCode = dept.getCode();
            }
        }
        String locationName = entity.getLocationName();
        String locationCode = null;
        if (entity.getLocationId() != null) {
            LocationEntity loc = locationRepository.findById(entity.getLocationId()).orElse(null);
            if (loc != null) {
                if (locationName == null || locationName.isBlank()) {
                    locationName = loc.getName();
                }
                locationCode = loc.getCode();
            }
        }
        return JobRequisitionDTO.builder()
                .id(entity.getId())
                .title(entity.getTitle())
                .description(entity.getDescription())
                .startDate(entity.getStartDate())
                .expectedFulfilmentDate(entity.getExpectedFulfilmentDate())
                .status(entity.getStatus().name())
                .requisitionCode(entity.getRequisitionCode())
                .comments(entity.getComments())
                .departmentId(entity.getDepartmentId())
                .departmentName(departmentName)
                .departmentCode(departmentCode)
                .locationId(entity.getLocationId())
                .locationName(locationName)
                .locationCode(locationCode)
                .build();
    }
}
