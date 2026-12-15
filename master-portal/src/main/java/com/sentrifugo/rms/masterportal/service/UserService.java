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

    public Page<UserDTO> getAll(String search, UUID locationId, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        boolean hasSearch = search != null && !search.isBlank();
        Page<UserEntity> entities;
        if (!hasSearch && locationId == null) {
            entities = userRepository.findAllByOrderByNameAsc(pageable);
        } else if (!hasSearch) {
            entities = userRepository.findByLocationIdOrderByNameAsc(locationId, pageable);
        } else {
            entities = userRepository.search(search.trim(), locationId, pageable);
        }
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

    /**
     * Plant_13: multi L1/L2 per location (no department / Generic); L3 Corporate-only (plant req+offer).
     * No forced replacement — clear freely. Still cannot jump L1↔L2 without clearing to None first.
     */
    private void applyApproverAccess(
            UUID userId, String desired, UserDTO dto, UUID replacementUserId, boolean required) {
        if (!required && desired == null) {
            return;
        }
        String target = desired == null ? APPROVER_NONE : desired;
        Optional<RequisitionApproverEntity> currentOpt = requisitionApproverRepository.findByApproverId(userId);
        String current = currentOpt.map(row -> row.getApproverRole().name()).orElse(APPROVER_NONE);

        if (current.equals(target)) {
            return;
        }

        if (!APPROVER_NONE.equals(current) && !APPROVER_NONE.equals(target) && !current.equals(target)) {
            throw new CommonException(
                    "Clear Approver access to None first, then assign the other level.");
        }

        if (APPROVER_NONE.equals(target)) {
            currentOpt.ifPresent(requisitionApproverRepository::delete);
            return;
        }

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        ApproverRole role = ApproverRole.valueOf(target);

        if (role == ApproverRole.L3) {
            assignL3(user, currentOpt.orElse(null));
            return;
        }

        UUID workLocationId = resolveWorkLocationId(userId);
        LocationEntity loc = locationRepository.findById(workLocationId)
                .orElseThrow(() -> new CommonException("Work location was not found for this user."));

        currentOpt.ifPresent(requisitionApproverRepository::delete);
        requisitionApproverRepository.save(RequisitionApproverEntity.builder()
                .approverId(userId)
                .approverRole(role)
                .locationId(loc.getId())
                .locationName(loc.getName())
                .departmentId(null)
                .departmentName(null)
                .isGenericL1(false)
                .l3Lane(null)
                .l3Scope(null)
                .build());
    }

    private void assignL3(UserEntity user, RequisitionApproverEntity current) {
        if (!LocationScope.of(user).corporate()) {
            throw new CommonException("L3 Approver must be a Corporate user.");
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
                .departmentId(null)
                .departmentName(null)
                .isGenericL1(false)
                .l3Lane(ApproverLane.PLANT)
                .l3Scope(ApproverScope.BOTH)
                .build());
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

    /** Plant_13: slots are multi — delete without replacement. */
    private void transferApproverSlot(RequisitionApproverEntity current, UUID fromUserId, UUID replacementUserId) {
        requisitionApproverRepository.delete(current);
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
