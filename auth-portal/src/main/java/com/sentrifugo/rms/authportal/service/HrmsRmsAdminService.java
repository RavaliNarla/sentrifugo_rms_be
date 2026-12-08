package com.sentrifugo.rms.authportal.service;

import com.sentrifugo.rms.authportal.dto.RmsAdminActiveRequest;
import com.sentrifugo.rms.authportal.dto.RmsAdminCreateRequest;
import com.sentrifugo.rms.authportal.dto.RmsAdminDTO;
import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.service.UserLocationService;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.db.entity.LocationEntity;
import com.sentrifugo.rms.db.entity.RequisitionApproverEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.enums.ApproverRole;
import com.sentrifugo.rms.db.repository.LocationRepository;
import com.sentrifugo.rms.db.repository.RequisitionApproverRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class HrmsRmsAdminService {

    private static final String ROLE_ADMIN = "Admin";

    private final HrmsLinkService hrmsLinkService;
    private final UserRepository userRepository;
    private final RequisitionApproverRepository requisitionApproverRepository;
    private final LocationRepository locationRepository;
    private final UserLocationService userLocationService;

    public List<RmsAdminDTO> list(String authorization) {
        hrmsLinkService.requireValidSession(authorization);
        return userRepository.findAdminsIncludingInactive().stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public RmsAdminDTO add(String authorization, RmsAdminCreateRequest request) {
        hrmsLinkService.requireValidSession(authorization);

        String employeeId = request.getEmployeeId() == null ? "" : request.getEmployeeId().trim();
        if (employeeId.isBlank()) {
            throw new CommonException("Employee Id from HRMS is required.");
        }
        if (employeeId.length() > 32) {
            throw new CommonException("Employee Id must be 32 characters or fewer.");
        }
        String email = request.getEmail().trim();
        String name = request.getName().trim();
        assertCorporateEmployee(request.getLocationHrmsId(), request.getLocationName());

        UserEntity byEmail = userRepository.findIncludingInactiveByEmailIgnoreCase(email).orElse(null);
        if (byEmail != null) {
            if (Boolean.TRUE.equals(byEmail.getIsActive())) {
                throwAlreadyInRms(byEmail);
            }
            assertNotApprover(byEmail.getId(), "reactivated as RMS Admin");
            assertEmployeeIdAvailable(employeeId, byEmail.getId());
            byEmail.setIsActive(true);
            byEmail.setName(name);
            byEmail.setRole(ROLE_ADMIN);
            byEmail.setEmail(email);
            byEmail.setEmployeeId(employeeId);
            byEmail.setPasswordHash(null);
            applyDualAdminPrivileges(byEmail);
            UserEntity saved = userRepository.save(byEmail);
            return toDto(applyAdminLocation(saved, request));
        }

        UserEntity byEmp = userRepository.findIncludingInactiveByEmployeeIdIgnoreCase(employeeId).orElse(null);
        if (byEmp != null) {
            if (Boolean.TRUE.equals(byEmp.getIsActive())) {
                throwAlreadyInRms(byEmp);
            }
            assertNotApprover(byEmp.getId(), "reactivated as RMS Admin");
            byEmp.setIsActive(true);
            byEmp.setName(name);
            byEmp.setRole(ROLE_ADMIN);
            byEmp.setEmail(email);
            byEmp.setEmployeeId(employeeId);
            byEmp.setPasswordHash(null);
            applyDualAdminPrivileges(byEmp);
            UserEntity saved = userRepository.save(byEmp);
            return toDto(applyAdminLocation(saved, request));
        }

        UserEntity entity = UserEntity.builder()
                .name(name)
                .role(ROLE_ADMIN)
                .email(email)
                .employeeId(employeeId)
                .build();
        applyDualAdminPrivileges(entity);
        UserEntity saved = userRepository.save(entity);
        return toDto(applyAdminLocation(saved, request));
    }

    /** Org Admins → Add RMS Admin = both Admin privileges (Manage users + Manage master data). */
    private void applyDualAdminPrivileges(UserEntity entity) {
        entity.setPrivManageUsers(true);
        entity.setPrivManageMasters(true);
        entity.setRole(ROLE_ADMIN);
    }

    @Transactional
    public RmsAdminDTO setActive(String authorization, UUID id, RmsAdminActiveRequest request) {
        hrmsLinkService.requireValidSession(authorization);
        UserEntity entity = userRepository.findIncludingInactiveById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        boolean isAdmin = Boolean.TRUE.equals(entity.getPrivManageUsers())
                || Boolean.TRUE.equals(entity.getPrivManageMasters())
                || (entity.getRole() != null && ROLE_ADMIN.equalsIgnoreCase(entity.getRole()));
        if (!isAdmin) {
            throw new CommonException("Only RMS Admin users can be toggled here.");
        }
        if (!Boolean.TRUE.equals(request.getActive())) {
            assertNotApprover(id, "deactivated here");
        }
        entity.setIsActive(Boolean.TRUE.equals(request.getActive()));
        return toDto(userRepository.save(entity));
    }

    private UserEntity applyAdminLocation(UserEntity saved, RmsAdminCreateRequest request) {
        if (request.getLocationHrmsId() != null && !request.getLocationHrmsId().isBlank()) {
            return userLocationService.applyHrmsBusinessUnit(
                    saved, request.getLocationHrmsId(), request.getLocationName());
        }
        // Fallback: stamp Corporate Office when BU not sent
        Optional<LocationEntity> corporate = locationRepository.findAll().stream()
                .filter(l -> LocationScope.isCorporateLocation(l.getName(), l.getCode()))
                .findFirst();
        if (corporate.isPresent()) {
            LocationEntity loc = corporate.get();
            return userLocationService.applyHrmsBusinessUnit(saved, loc.getHrmsId(), loc.getName());
        }
        return saved;
    }

    /**
     * RMS Admins must belong to Corporate (UAT_34). Prefer resolving against synced locations;
     * fall back to name/code heuristics from the HRMS employee card.
     */
    private void assertCorporateEmployee(String locationHrmsId, String locationName) {
        if (locationHrmsId != null && !locationHrmsId.isBlank()) {
            LocationEntity loc = locationRepository.findIncludingInactiveByHrmsId(locationHrmsId.trim()).orElse(null);
            if (loc != null) {
                if (!LocationScope.isCorporateLocation(loc.getName(), loc.getCode())) {
                    throw new CommonException(
                            "RMS Admins must be from Corporate Office. Selected employee is at "
                                    + loc.getName() + ".");
                }
                return;
            }
        }
        if (locationName != null && !locationName.isBlank()
                && !LocationScope.isCorporateLocation(locationName, null)) {
            throw new CommonException(
                    "RMS Admins must be from Corporate Office. Selected employee is at "
                            + locationName.trim() + ".");
        }
    }

    private void throwAlreadyInRms(UserEntity existing) {
        String role = existing.getRole() != null ? existing.getRole() : "user";
        Optional<RequisitionApproverEntity> slot =
                requisitionApproverRepository.findByApproverId(existing.getId());
        if (ROLE_ADMIN.equalsIgnoreCase(role)) {
            throw new CommonException("This employee is already an RMS Admin.");
        }
        if (slot.isPresent()) {
            throw new CommonException(
                    "This employee is already in RMS as " + role + " and is the "
                            + labelFor(slot.get())
                            + ". Clear Approver access under RMS Users before adding them as Admin.");
        }
        throw new CommonException(
                "This employee is already in RMS as " + role
                        + ". Change or remove them under RMS Users before adding as Admin.");
    }

    private void assertNotApprover(UUID userId, String actionPhrase) {
        requisitionApproverRepository.findByApproverId(userId).ifPresent(row -> {
            throw new CommonException(
                    "This user is currently the " + labelFor(row)
                            + ". Ask an RMS Admin to assign another Approver under Users before they are "
                            + actionPhrase + ".");
        });
    }

    private static String labelFor(RequisitionApproverEntity row) {
        ApproverRole role = row.getApproverRole();
        String level = role == null ? "Approver" : role.name();
        if (role == ApproverRole.L1 && Boolean.TRUE.equals(row.getIsGenericL1())) {
            return "Generic L1 Approver";
        }
        String loc = row.getLocationName();
        if (loc == null || loc.isBlank()) {
            return level + " Approver in Recruitment";
        }
        return level + " Approver for " + loc;
    }

    private void assertEmployeeIdAvailable(String employeeId, UUID selfId) {
        userRepository.findIncludingInactiveByEmployeeIdIgnoreCase(employeeId).ifPresent(other -> {
            if (!other.getId().equals(selfId)) {
                throw new CommonException("A user with this Employee Id already exists.");
            }
        });
    }

    private RmsAdminDTO toDto(UserEntity entity) {
        return RmsAdminDTO.builder()
                .id(entity.getId())
                .name(entity.getName())
                .email(entity.getEmail())
                .employeeId(entity.getEmployeeId())
                .locationName(entity.getLocationName())
                .isActive(entity.getIsActive())
                .build();
    }
}
