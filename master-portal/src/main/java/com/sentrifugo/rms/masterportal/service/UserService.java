package com.sentrifugo.rms.masterportal.service;

import com.sentrifugo.rms.common.approver.ApproverLane;
import com.sentrifugo.rms.common.approver.ApproverScope;
import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.service.ApproverRoutingService;
import com.sentrifugo.rms.common.service.PrivilegeLabels;
import com.sentrifugo.rms.common.service.UserLocationService;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.db.entity.LocationEntity;
import com.sentrifugo.rms.db.entity.RequisitionApproverEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.enums.ApproverRole;
import com.sentrifugo.rms.db.repository.LocationRepository;
import com.sentrifugo.rms.db.repository.RequisitionApproverRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import com.sentrifugo.rms.masterportal.dto.UserDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class UserService {

    public static final String APPROVER_NONE = "NONE";
    public static final String APPROVER_L1 = "L1";
    public static final String APPROVER_L2 = "L2";
    public static final String APPROVER_L3 = "L3";

    private final UserRepository userRepository;
    private final RequisitionApproverRepository requisitionApproverRepository;
    private final LocationRepository locationRepository;
    private final PasswordEncoder passwordEncoder;
    private final UserLocationService userLocationService;
    private final ApproverRoutingService approverRoutingService;

    public Page<UserDTO> getAll(String search, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        Page<UserEntity> entities = (search == null || search.isBlank())
                ? userRepository.findAllByOrderByNameAsc(pageable)
                : userRepository.search(search.trim(), pageable);
        return entities.map(this::toDto);
    }

    @Transactional
    public UserDTO add(UserDTO dto) {
        String employeeId = dto.getEmployeeId() == null ? "" : dto.getEmployeeId().trim();
        if (employeeId.isBlank()) {
            throw new CommonException("Employee Id from HRMS is required.");
        }
        if (employeeId.length() > 32) {
            throw new CommonException("Employee Id must be 32 characters or fewer.");
        }
        String email = dto.getEmail().trim();
        userRepository.findByEmployeeIdIgnoreCase(employeeId).ifPresent(existing -> {
            throw new CommonException("A user with this Employee Id already exists.");
        });

        UserEntity saved;
        UserEntity inactiveMatch = userRepository.findIncludingInactiveByEmailIgnoreCase(email).orElse(null);
        if (inactiveMatch != null) {
            if (Boolean.TRUE.equals(inactiveMatch.getIsActive())) {
                throw new CommonException("A user with this email already exists.");
            }
            inactiveMatch.setIsActive(true);
            inactiveMatch.setName(dto.getName().trim());
            inactiveMatch.setEmail(email);
            inactiveMatch.setEmployeeId(employeeId);
            inactiveMatch.setPasswordHash(null);
            applyPrivileges(inactiveMatch, dto, true);
            saved = userRepository.save(inactiveMatch);
        } else {
            UserEntity entity = UserEntity.builder()
                    .name(dto.getName().trim())
                    .role("User")
                    .email(email)
                    .employeeId(employeeId)
                    .build();
            applyPrivileges(entity, dto, true);
            saved = userRepository.save(entity);
        }
        if (dto.getLocationHrmsId() != null && !dto.getLocationHrmsId().isBlank()) {
            saved = userLocationService.applyHrmsBusinessUnit(saved, dto.getLocationHrmsId(), dto.getLocationName());
        }
        assertAdminSectionCorporate(saved, dto);

        applyApproverAccess(saved.getId(), normalizeApproverAccess(dto.getApproverAccess(), APPROVER_NONE),
                dto, dto.getReplacementUserId(), true);
        refreshRoleSummary(saved.getId());
        return toDto(userRepository.findById(saved.getId()).orElse(saved));
    }

    @Transactional
    public UserDTO update(UUID id, UserDTO dto) {
        UserEntity entity = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        ensureManageUsersRemains(entity, dto);
        entity.setName(dto.getName().trim());
        applyPrivileges(entity, dto, true);
        assertAdminSectionCorporate(entity, dto);
        if (dto.getPassword() != null && !dto.getPassword().isBlank()) {
            if (dto.getPassword().length() < 8) {
                throw new CommonException("Password must be at least 8 characters.");
            }
            entity.setPasswordHash(passwordEncoder.encode(dto.getPassword()));
        }
        UserEntity saved = userRepository.save(entity);

        if (dto.getApproverAccess() != null) {
            applyApproverAccess(saved.getId(), normalizeApproverAccess(dto.getApproverAccess(), APPROVER_NONE),
                    dto, dto.getReplacementUserId(), true);
        }
        refreshRoleSummary(saved.getId());
        return toDto(userRepository.findById(saved.getId()).orElse(saved));
    }

    @Transactional
    public void delete(UUID id, UUID replacementUserId) {
        UserEntity entity = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        ensureManageUsersRemains(entity, null);

        Optional<RequisitionApproverEntity> current = requisitionApproverRepository.findByApproverId(id);
        if (current.isPresent()) {
            transferApproverSlot(current.get(), id, replacementUserId);
        }

        String originalEmail = entity.getEmail();
        String originalEmp = entity.getEmployeeId();
        entity.setEmail("deleted." + id + "." + originalEmail);
        if (originalEmp != null && !originalEmp.isBlank()) {
            String suffix = id.toString().replace("-", "");
            String freed = "DEL-" + suffix.substring(0, Math.min(8, suffix.length())) + "-" + originalEmp;
            entity.setEmployeeId(freed.length() > 32 ? freed.substring(0, 32) : freed);
        }
        clearPrivileges(entity);
        userRepository.save(entity);
        userRepository.delete(entity);
    }

    private void applyPrivileges(UserEntity entity, UserDTO dto, boolean requireAtLeastOne) {
        boolean manageUsers = Boolean.TRUE.equals(dto.getPrivManageUsers());
        boolean manageMasters = Boolean.TRUE.equals(dto.getPrivManageMasters());
        boolean manageReqs = Boolean.TRUE.equals(dto.getPrivManageRequisitions());
        boolean manageCands = Boolean.TRUE.equals(dto.getPrivManageCandidates());
        boolean managePanels = Boolean.TRUE.equals(dto.getPrivManagePanels());
        boolean interviewer = Boolean.TRUE.equals(dto.getPrivInterviewer());
        boolean competency = Boolean.TRUE.equals(dto.getPrivCompetencyRequired());

        if (competency && !interviewer) {
            throw new CommonException("Must fill competency assessment requires the Interviewer privilege.");
        }

        String approver = normalizeApproverAccess(
                dto.getApproverAccess() != null ? dto.getApproverAccess() : APPROVER_NONE, APPROVER_NONE);
        boolean hasApprover = !APPROVER_NONE.equals(approver);
        boolean anyPriv = manageUsers || manageMasters || manageReqs || manageCands || managePanels
                || interviewer || hasApprover;
        if (requireAtLeastOne && !anyPriv) {
            throw new CommonException("Select at least one privilege (Admin, Recruitment, Interviewer, or Approver).");
        }

        entity.setPrivManageUsers(manageUsers);
        entity.setPrivManageMasters(manageMasters);
        entity.setPrivManageRequisitions(manageReqs);
        entity.setPrivManageCandidates(manageCands);
        entity.setPrivManagePanels(managePanels);
        entity.setPrivInterviewer(interviewer);
        entity.setPrivCompetencyRequired(competency && interviewer);

        if (manageReqs) {
            entity.setScopeLocationId(dto.getScopeLocationId());
            entity.setScopeLocationName(blankToNull(dto.getScopeLocationName()));
            entity.setScopeDepartmentId(dto.getScopeDepartmentId());
            entity.setScopeDepartmentName(blankToNull(dto.getScopeDepartmentName()));
            entity.setScopePositionTitleId(dto.getScopePositionTitleId());
            entity.setScopePositionTitleName(blankToNull(dto.getScopePositionTitleName()));
        } else {
            entity.setScopeLocationId(null);
            entity.setScopeLocationName(null);
            entity.setScopeDepartmentId(null);
            entity.setScopeDepartmentName(null);
            entity.setScopePositionTitleId(null);
            entity.setScopePositionTitleName(null);
        }
    }

    private void clearPrivileges(UserEntity entity) {
        entity.setPrivManageUsers(false);
        entity.setPrivManageMasters(false);
        entity.setPrivManageRequisitions(false);
        entity.setPrivManageCandidates(false);
        entity.setPrivManagePanels(false);
        entity.setPrivInterviewer(false);
        entity.setPrivCompetencyRequired(false);
        entity.setScopeLocationId(null);
        entity.setScopeLocationName(null);
        entity.setScopeDepartmentId(null);
        entity.setScopeDepartmentName(null);
        entity.setScopePositionTitleId(null);
        entity.setScopePositionTitleName(null);
        entity.setRole("User");
    }

    private void assertAdminSectionCorporate(UserEntity entity, UserDTO dto) {
        boolean wantsAdmin = Boolean.TRUE.equals(dto.getPrivManageUsers())
                || Boolean.TRUE.equals(dto.getPrivManageMasters());
        if (!wantsAdmin) {
            return;
        }
        LocationScope scope = LocationScope.of(entity);
        if (!scope.corporate()) {
            throw new CommonException(
                    "Admin privileges (Manage users / Manage master data) are Corporate-only. "
                            + "Selected employee is not at Corporate Office.");
        }
    }

    /** Blocks removing Manage-users from the last such admin. */
    private void ensureManageUsersRemains(UserEntity entity, UserDTO dtoOrNullOnDelete) {
        if (!Boolean.TRUE.equals(entity.getPrivManageUsers())) {
            return;
        }
        boolean staying = dtoOrNullOnDelete != null && Boolean.TRUE.equals(dtoOrNullOnDelete.getPrivManageUsers());
        if (staying) {
            return;
        }
        long remaining = userRepository.countManageUsersAdmins();
        if (remaining <= 1) {
            throw new CommonException(
                    "At least one user with Admin → Manage users privilege must remain at all times.");
        }
    }

    private void applyApproverAccess(
            UUID userId, String desired, UserDTO dto, UUID replacementUserId, boolean required) {
        if (!required && desired == null) {
            return;
        }
        String target = desired == null ? APPROVER_NONE : desired;
        Optional<RequisitionApproverEntity> currentOpt = requisitionApproverRepository.findByApproverId(userId);
        String current = currentOpt.map(row -> row.getApproverRole().name()).orElse(APPROVER_NONE);

        if (current.equals(target) && !needsSlotRefresh(currentOpt.orElse(null), dto, target)) {
            return;
        }

        if (!APPROVER_NONE.equals(current) && !APPROVER_NONE.equals(target) && !current.equals(target)) {
            throw new CommonException(
                    "Clear Approver access to None first (and choose a replacement if required), then assign the other level.");
        }

        if (APPROVER_NONE.equals(target)) {
            if (currentOpt.isPresent()) {
                transferOrClearSlot(currentOpt.get(), userId, replacementUserId);
            }
            return;
        }

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        ApproverRole role = ApproverRole.valueOf(target);

        if (role == ApproverRole.L3) {
            assignL3(user, dto, currentOpt.orElse(null));
            return;
        }

        if (role == ApproverRole.L1 && Boolean.TRUE.equals(dto.getApproverGenericL1())) {
            assignGenericL1(user, currentOpt.orElse(null));
            return;
        }

        UUID workLocationId = resolveWorkLocationId(userId);
        LocationEntity loc = locationRepository.findById(workLocationId)
                .orElseThrow(() -> new CommonException("Work location was not found for this user."));

        if (role == ApproverRole.L1) {
            UUID deptId = dto.getApproverDepartmentId();
            String deptName = blankToNull(dto.getApproverDepartmentName());
            if (deptId == null && (deptName == null || deptName.isBlank())) {
                throw new CommonException("Department is required for L1 Approver.");
            }
            assertUniqueDeptL1(workLocationId, deptId, deptName, userId);
            if (currentOpt.isPresent()) {
                transferOrClearSlot(currentOpt.get(), userId, replacementUserId);
            }
            requisitionApproverRepository.save(RequisitionApproverEntity.builder()
                    .approverId(userId)
                    .approverRole(ApproverRole.L1)
                    .locationId(loc.getId())
                    .locationName(loc.getName())
                    .departmentId(deptId)
                    .departmentName(deptName)
                    .isGenericL1(false)
                    .build());
            return;
        }

        // L2 — unique per location
        assertUniqueL2(workLocationId, userId);
        if (currentOpt.isPresent()) {
            transferOrClearSlot(currentOpt.get(), userId, replacementUserId);
        }
        requisitionApproverRepository.save(RequisitionApproverEntity.builder()
                .approverId(userId)
                .approverRole(ApproverRole.L2)
                .locationId(loc.getId())
                .locationName(loc.getName())
                .isGenericL1(false)
                .build());
    }

    private boolean needsSlotRefresh(RequisitionApproverEntity current, UserDTO dto, String target) {
        if (current == null || APPROVER_NONE.equals(target)) {
            return false;
        }
        if (APPROVER_L1.equals(target)) {
            boolean wantGeneric = Boolean.TRUE.equals(dto.getApproverGenericL1());
            if (wantGeneric != Boolean.TRUE.equals(current.getIsGenericL1())) {
                return true;
            }
            if (!wantGeneric) {
                UUID deptId = dto.getApproverDepartmentId();
                if (deptId != null && !deptId.equals(current.getDepartmentId())) {
                    return true;
                }
            }
        }
        if (APPROVER_L3.equals(target)) {
            if (dto.getApproverL3Lane() != null
                    && !dto.getApproverL3Lane().equalsIgnoreCase(current.getL3Lane())) {
                return true;
            }
            if (dto.getApproverL3Scope() != null
                    && !dto.getApproverL3Scope().equalsIgnoreCase(current.getL3Scope())) {
                return true;
            }
        }
        return false;
    }

    private void assignGenericL1(UserEntity user, RequisitionApproverEntity current) {
        if (!LocationScope.of(user).corporate()) {
            throw new CommonException("Generic L1 is Corporate-only.");
        }
        UUID corporateId = approverRoutingService.resolveCorporateLocationId();
        if (corporateId == null) {
            throw new CommonException("Corporate location is not configured.");
        }
        LocationEntity loc = locationRepository.findById(corporateId)
                .orElseThrow(() -> new CommonException("Corporate location was not found."));
        if (current != null) {
            requisitionApproverRepository.delete(current);
        }
        requisitionApproverRepository.save(RequisitionApproverEntity.builder()
                .approverId(user.getId())
                .approverRole(ApproverRole.L1)
                .locationId(loc.getId())
                .locationName(loc.getName())
                .isGenericL1(true)
                .build());
    }

    private void assignL3(UserEntity user, UserDTO dto, RequisitionApproverEntity current) {
        if (!LocationScope.of(user).corporate()) {
            throw new CommonException("L3 Approver must be a Corporate user.");
        }
        String lane = dto.getApproverL3Lane() == null ? "" : dto.getApproverL3Lane().trim().toUpperCase(Locale.ROOT);
        String scope = dto.getApproverL3Scope() == null ? "" : dto.getApproverL3Scope().trim().toUpperCase(Locale.ROOT);
        if (!ApproverLane.CORPORATE_OFFICE.equals(lane) && !ApproverLane.PLANT.equals(lane)) {
            throw new CommonException("L3 lane must be Corporate Office or Plant locations.");
        }
        if (ApproverLane.CORPORATE_OFFICE.equals(lane)) {
            scope = ApproverScope.OFFER; // office lane is offer-only
        } else if (!ApproverScope.REQUISITION.equals(scope)
                && !ApproverScope.OFFER.equals(scope)
                && !ApproverScope.BOTH.equals(scope)) {
            throw new CommonException("L3 scope must be Requisition, Offer, or Both.");
        }
        UUID corporateId = approverRoutingService.resolveCorporateLocationId();
        if (corporateId == null) {
            throw new CommonException("Corporate location is not configured.");
        }
        LocationEntity loc = locationRepository.findById(corporateId)
                .orElseThrow(() -> new CommonException("Corporate location was not found."));
        if (current != null) {
            requisitionApproverRepository.delete(current);
        }
        requisitionApproverRepository.save(RequisitionApproverEntity.builder()
                .approverId(user.getId())
                .approverRole(ApproverRole.L3)
                .locationId(loc.getId())
                .locationName(loc.getName())
                .isGenericL1(false)
                .l3Lane(lane)
                .l3Scope(scope)
                .build());
    }

    private void assertUniqueDeptL1(UUID locationId, UUID departmentId, String departmentName, UUID forUserId) {
        for (RequisitionApproverEntity holder :
                requisitionApproverRepository.findByApproverRoleAndLocationId(ApproverRole.L1, locationId)) {
            if (Boolean.TRUE.equals(holder.getIsGenericL1())) {
                continue;
            }
            if (holder.getApproverId().equals(forUserId)) {
                continue;
            }
            boolean sameDept = departmentId != null && departmentId.equals(holder.getDepartmentId());
            if (!sameDept && departmentName != null && holder.getDepartmentName() != null) {
                sameDept = departmentName.equalsIgnoreCase(holder.getDepartmentName());
            }
            if (sameDept) {
                String name = userRepository.findById(holder.getApproverId())
                        .map(UserEntity::getName).orElse("another user");
                throw new CommonException(
                        "L1 Approver for this location and department is already assigned to " + name + ".");
            }
        }
    }

    private void assertUniqueL2(UUID locationId, UUID forUserId) {
        for (RequisitionApproverEntity holder :
                requisitionApproverRepository.findByApproverRoleAndLocationId(ApproverRole.L2, locationId)) {
            if (!holder.getApproverId().equals(forUserId)) {
                String name = userRepository.findById(holder.getApproverId())
                        .map(UserEntity::getName).orElse("another user");
                String loc = holder.getLocationName() != null ? holder.getLocationName() : "this location";
                throw new CommonException("L2 Approver for " + loc + " is already assigned to " + name + ".");
            }
        }
    }

    private UUID resolveWorkLocationId(UUID userId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (user.getLocationId() == null) {
            throw new CommonException(
                    "Work location is not set for this user. Sync Locations from HRMS, then re-add or update the user from the employee directory.");
        }
        return user.getLocationId();
    }

    private void transferOrClearSlot(RequisitionApproverEntity current, UUID fromUserId, UUID replacementUserId) {
        boolean unique = isUniqueSlot(current);
        if (unique) {
            transferApproverSlot(current, fromUserId, replacementUserId);
        } else {
            requisitionApproverRepository.delete(current);
        }
    }

    private boolean isUniqueSlot(RequisitionApproverEntity row) {
        if (row.getApproverRole() == ApproverRole.L2) {
            return true;
        }
        if (row.getApproverRole() == ApproverRole.L1 && !Boolean.TRUE.equals(row.getIsGenericL1())) {
            return true;
        }
        return false; // Generic L1 and L3 are multi
    }

    private void transferApproverSlot(RequisitionApproverEntity current, UUID fromUserId, UUID replacementUserId) {
        if (!isUniqueSlot(current)) {
            requisitionApproverRepository.delete(current);
            return;
        }
        if (replacementUserId == null) {
            throw new CommonException(
                    "Select a replacement " + approverRoutingService.labelFor(current)
                            + " before removing this Approver access.");
        }
        if (replacementUserId.equals(fromUserId)) {
            throw new CommonException("Replacement must be a different user.");
        }
        UserEntity replacement = userRepository.findById(replacementUserId)
                .orElseThrow(() -> new CommonException("Replacement user was not found or is inactive."));
        if (requisitionApproverRepository.findByApproverId(replacement.getId()).isPresent()) {
            throw new CommonException(
                    replacement.getName() + " is already an Approver. Choose someone who is not L1, L2, or L3.");
        }
        ApproverRole role = current.getApproverRole();
        UUID locationId = current.getLocationId();
        String locationName = current.getLocationName();
        UUID departmentId = current.getDepartmentId();
        String departmentName = current.getDepartmentName();
        requisitionApproverRepository.delete(current);
        requisitionApproverRepository.save(RequisitionApproverEntity.builder()
                .approverId(replacement.getId())
                .approverRole(role)
                .locationId(locationId)
                .locationName(locationName)
                .departmentId(departmentId)
                .departmentName(departmentName)
                .isGenericL1(false)
                .build());
        refreshRoleSummary(replacement.getId());
    }

    private void refreshRoleSummary(UUID userId) {
        userRepository.findById(userId).ifPresent(u -> {
            boolean isApprover = requisitionApproverRepository.findByApproverId(userId).isPresent();
            u.setRole(PrivilegeLabels.summarizeRole(u, isApprover));
            userRepository.save(u);
        });
    }

    private static String normalizeApproverAccess(String raw, String defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("NONE".equals(normalized) || "L1".equals(normalized) || "L2".equals(normalized) || "L3".equals(normalized)) {
            return normalized;
        }
        if (normalized.startsWith("L1")) {
            return APPROVER_L1;
        }
        if (normalized.startsWith("L2")) {
            return APPROVER_L2;
        }
        if (normalized.startsWith("L3")) {
            return APPROVER_L3;
        }
        throw new CommonException("Approver access must be None, L1, L2, or L3.");
    }

    private static String blankToNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return s.trim();
    }

    private UserDTO toDto(UserEntity entity) {
        Optional<RequisitionApproverEntity> slot = requisitionApproverRepository.findByApproverId(entity.getId());
        String access = slot.map(row -> row.getApproverRole().name()).orElse(APPROVER_NONE);
        LocationScope scope = LocationScope.of(entity);
        return UserDTO.builder()
                .id(entity.getId())
                .name(entity.getName())
                .role(entity.getRole())
                .email(entity.getEmail())
                .employeeId(entity.getEmployeeId())
                .locationId(entity.getLocationId())
                .locationHrmsId(entity.getLocationHrmsId())
                .locationName(entity.getLocationName())
                .corporateAccess(scope.corporate())
                .privManageUsers(Boolean.TRUE.equals(entity.getPrivManageUsers()))
                .privManageMasters(Boolean.TRUE.equals(entity.getPrivManageMasters()))
                .privManageRequisitions(Boolean.TRUE.equals(entity.getPrivManageRequisitions()))
                .privManageCandidates(Boolean.TRUE.equals(entity.getPrivManageCandidates()))
                .privManagePanels(Boolean.TRUE.equals(entity.getPrivManagePanels()))
                .privInterviewer(Boolean.TRUE.equals(entity.getPrivInterviewer()))
                .privCompetencyRequired(Boolean.TRUE.equals(entity.getPrivCompetencyRequired()))
                .scopeLocationId(entity.getScopeLocationId())
                .scopeLocationName(entity.getScopeLocationName())
                .scopeDepartmentId(entity.getScopeDepartmentId())
                .scopeDepartmentName(entity.getScopeDepartmentName())
                .scopePositionTitleId(entity.getScopePositionTitleId())
                .scopePositionTitleName(entity.getScopePositionTitleName())
                .approverAccess(access)
                .approverLocationId(slot.map(RequisitionApproverEntity::getLocationId).orElse(null))
                .approverLocationName(slot.map(RequisitionApproverEntity::getLocationName).orElse(null))
                .approverDepartmentId(slot.map(RequisitionApproverEntity::getDepartmentId).orElse(null))
                .approverDepartmentName(slot.map(RequisitionApproverEntity::getDepartmentName).orElse(null))
                .approverGenericL1(slot.map(r -> Boolean.TRUE.equals(r.getIsGenericL1())).orElse(false))
                .approverL3Lane(slot.map(RequisitionApproverEntity::getL3Lane).orElse(null))
                .approverL3Scope(slot.map(RequisitionApproverEntity::getL3Scope).orElse(null))
                .build();
    }
}
