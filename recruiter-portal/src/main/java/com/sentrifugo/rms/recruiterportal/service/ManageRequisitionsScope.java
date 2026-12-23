package com.sentrifugo.rms.recruiterportal.service;

import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.PositionTitleEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.repository.PositionTitleRepository;
import com.sentrifugo.rms.recruiterportal.dto.ManageRequisitionsScopeDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Admin → Users "Manage requisitions" scope (location / department / designation).
 * A fixed scope field means the user may not pick anything else, including "Any / Not Fixed".
 * Null scope fields mean Any / Not Fixed.
 */
@Component
@RequiredArgsConstructor
public class ManageRequisitionsScope {

    private final SecurityUtils securityUtils;
    private final PositionTitleRepository positionTitleRepository;

    public ManageRequisitionsScopeDTO current() {
        UserEntity user = securityUtils.getCurrentUser();
        if (!scoped(user)) {
            return ManageRequisitionsScopeDTO.builder().build();
        }
        UUID titleDeptId = user.getScopePositionTitleId() == null ? null
                : positionTitleRepository.findById(user.getScopePositionTitleId())
                        .map(PositionTitleEntity::getDepartmentId).orElse(null);
        return ManageRequisitionsScopeDTO.builder()
                .locationId(user.getScopeLocationId())
                .locationName(user.getScopeLocationName())
                .departmentId(user.getScopeDepartmentId())
                .departmentName(user.getScopeDepartmentName())
                .positionTitleId(user.getScopePositionTitleId())
                .positionTitleName(user.getScopePositionTitleName())
                .positionTitleDepartmentId(titleDeptId)
                .build();
    }

    /** Requisition header: blank location/department fall back to the user's fixed scope. */
    public UUID requisitionLocation(UUID requested) {
        UserEntity user = securityUtils.getCurrentUser();
        return enforce(scoped(user) ? user.getScopeLocationId() : null, user.getScopeLocationName(),
                "a fixed location", requested);
    }

    public UUID requisitionDepartment(UUID requested) {
        UserEntity user = securityUtils.getCurrentUser();
        return enforce(scoped(user) ? user.getScopeDepartmentId() : null, user.getScopeDepartmentName(),
                "a fixed department", requested);
    }

    /** Position create/edit: location, department and designation must all sit inside the scope. */
    public void assertPosition(UUID locationId, UUID departmentId, UUID positionTitleId) {
        UserEntity user = securityUtils.getCurrentUser();
        if (!scoped(user)) {
            return;
        }
        requireMatch(user.getScopeLocationId(), user.getScopeLocationName(), "a fixed location", locationId);
        requireMatch(user.getScopeDepartmentId(), user.getScopeDepartmentName(), "a fixed department", departmentId);
        requireMatch(user.getScopePositionTitleId(), user.getScopePositionTitleName(), "a fixed designation", positionTitleId);
    }

    private static boolean scoped(UserEntity user) {
        return Boolean.TRUE.equals(user.getPrivManageRequisitions());
    }

    private static UUID enforce(UUID scopeId, String scopeName, String fallback, UUID requested) {
        if (scopeId == null) {
            return requested;
        }
        if (requested == null) {
            return scopeId;
        }
        requireMatch(scopeId, scopeName, fallback, requested);
        return requested;
    }

    private static void requireMatch(UUID scopeId, String scopeName, String fallback, UUID actual) {
        if (scopeId != null && !scopeId.equals(actual)) {
            throw new CommonException("Your Manage requisitions privilege is limited to "
                    + (scopeName != null ? scopeName : fallback) + ".");
        }
    }
}
