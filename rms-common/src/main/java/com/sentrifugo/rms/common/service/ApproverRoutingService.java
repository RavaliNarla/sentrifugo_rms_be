package com.sentrifugo.rms.common.service;

import com.sentrifugo.rms.common.approver.ApprovalPath;
import com.sentrifugo.rms.common.approver.ApproverLane;
import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.db.entity.LocationEntity;
import com.sentrifugo.rms.db.entity.RequisitionApproverEntity;
import com.sentrifugo.rms.db.enums.ApproverRole;
import com.sentrifugo.rms.db.repository.LocationRepository;
import com.sentrifugo.rms.db.repository.RequisitionApproverRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Plant_13: multi L1/L2 per location (any one), no department / Generic L1;
 * Corporate L3 for plant chains only (requisitions + offers).
 */
@Service
@RequiredArgsConstructor
public class ApproverRoutingService {

    private final RequisitionApproverRepository requisitionApproverRepository;
    private final LocationRepository locationRepository;
    private final UserRepository userRepository;

    /** Requisition path: by creator only (ignore job header location). */
    public ApprovalPath resolveRequisitionPath(boolean creatorCorporate) {
        return creatorCorporate ? ApprovalPath.CORP_CHAIN : ApprovalPath.PLANT_CHAIN;
    }

    /** Offer path: by job position location only. */
    public ApprovalPath resolveOfferPath(UUID positionLocationId, String positionLocationName) {
        return isCorporateLocation(positionLocationId, positionLocationName)
                ? ApprovalPath.CORP_CHAIN
                : ApprovalPath.PLANT_CHAIN;
    }

    /**
     * @deprecated Plant_13 — use {@link #resolveRequisitionPath(boolean)} or {@link #resolveOfferPath}.
     */
    @Deprecated
    public ApprovalPath resolvePath(boolean creatorCorporate, UUID jobLocationId, String jobLocationName) {
        return resolveRequisitionPath(creatorCorporate);
    }

    public boolean isCorporateUser(UUID userId) {
        if (userId == null) {
            return false;
        }
        return userRepository.findById(userId)
                .map(LocationScope::of)
                .map(LocationScope::corporate)
                .orElse(false);
    }

    public UUID resolveCorporateLocationId() {
        return locationRepository.findAll().stream()
                .filter(l -> LocationScope.isCorporateLocation(l.getName(), l.getCode()))
                .map(LocationEntity::getId)
                .findFirst()
                .orElse(null);
    }

    public boolean isCorporateLocation(UUID locationId, String locationName) {
        if (locationId != null) {
            LocationEntity loc = locationRepository.findById(locationId).orElse(null);
            if (loc != null) {
                return LocationScope.isCorporateLocation(loc.getName(), loc.getCode());
            }
        }
        return LocationScope.isCorporateLocation(locationName, null);
    }

    /**
     * Location used for L1/L2 slot lookup on a path.
     * Plant chain → plant location (job/header/position). Corp chain → Corporate Office.
     */
    public UUID resolveL1L2LocationId(ApprovalPath path, UUID plantOrJobLocationId) {
        if (path == ApprovalPath.CORP_CHAIN) {
            return resolveCorporateLocationId();
        }
        return plantOrJobLocationId;
    }

    public List<RequisitionApproverEntity> findL1Approvers(UUID locationId) {
        if (locationId == null) {
            return List.of();
        }
        return requisitionApproverRepository.findByApproverRoleAndLocationId(ApproverRole.L1, locationId);
    }

    public List<RequisitionApproverEntity> findL2Approvers(UUID locationId) {
        if (locationId == null) {
            return List.of();
        }
        return requisitionApproverRepository.findByApproverRoleAndLocationId(ApproverRole.L2, locationId);
    }

    /** All Corporate L3 approvers (plant req + offer). */
    public List<RequisitionApproverEntity> findPlantL3() {
        return requisitionApproverRepository.findByApproverRole(ApproverRole.L3).stream()
                .filter(a -> a.getL3Lane() == null
                        || ApproverLane.PLANT.equalsIgnoreCase(a.getL3Lane())
                        || ApproverLane.CORPORATE_OFFICE.equalsIgnoreCase(a.getL3Lane()))
                .collect(Collectors.toList());
    }

    public boolean canActAsL1(RequisitionApproverEntity approver, UUID locationId) {
        if (approver == null || approver.getApproverRole() != ApproverRole.L1 || locationId == null) {
            return false;
        }
        return locationId.equals(approver.getLocationId());
    }

    public boolean canActAsL2(RequisitionApproverEntity approver, UUID locationId) {
        if (approver == null || approver.getApproverRole() != ApproverRole.L2 || locationId == null) {
            return false;
        }
        return locationId.equals(approver.getLocationId());
    }

    public boolean canActAsPlantL3(RequisitionApproverEntity approver) {
        return approver != null && approver.getApproverRole() == ApproverRole.L3;
    }

    /** @deprecated use {@link #canActAsPlantL3} */
    @Deprecated
    public boolean canActAsPlantL3ForRequisition(RequisitionApproverEntity approver) {
        return canActAsPlantL3(approver);
    }

    /** @deprecated use {@link #canActAsPlantL3} */
    @Deprecated
    public boolean canActAsPlantL3ForOffer(RequisitionApproverEntity approver) {
        return canActAsPlantL3(approver);
    }

    public List<String> missingSlots(ApprovalPath path, UUID plantOrJobLocationId, String plantOrJobLocationName) {
        List<String> missing = new ArrayList<>();
        UUID l1l2Loc = resolveL1L2LocationId(path, plantOrJobLocationId);
        String locLabel = path == ApprovalPath.CORP_CHAIN
                ? "Corporate Office"
                : (plantOrJobLocationName != null && !plantOrJobLocationName.isBlank()
                ? plantOrJobLocationName : "this plant");

        if (findL1Approvers(l1l2Loc).isEmpty()) {
            missing.add("No L1 Approver is configured for " + locLabel
                    + ". Ask an RMS Admin to assign one or more L1 Approvers.");
        }
        if (findL2Approvers(l1l2Loc).isEmpty()) {
            missing.add("No L2 Approver is configured for " + locLabel
                    + ". Ask an RMS Admin to assign one or more L2 Approvers.");
        }
        if (path.needsL3() && findPlantL3().isEmpty()) {
            missing.add("No Corporate L3 Approver is configured for plant approvals. "
                    + "Ask an RMS Admin to assign one or more L3 Approvers at Corporate Office.");
        }
        return missing;
    }

    public void assertCanSubmit(ApprovalPath path, UUID plantOrJobLocationId, String plantOrJobLocationName) {
        List<String> missing = missingSlots(path, plantOrJobLocationId, plantOrJobLocationName);
        if (!missing.isEmpty()) {
            throw new CommonException(String.join(" ", missing));
        }
    }

    public void assertCanSubmitRequisition(ApprovalPath path, UUID jobLocationId, String jobLocationName,
                                           UUID departmentId, String departmentName) {
        assertCanSubmit(path, jobLocationId, jobLocationName);
    }

    public void assertCanSubmitOffer(ApprovalPath path, UUID jobLocationId, String jobLocationName,
                                     UUID departmentId, String departmentName) {
        assertCanSubmit(path, jobLocationId, jobLocationName);
    }

    public String labelFor(RequisitionApproverEntity row) {
        if (row.getApproverRole() == ApproverRole.L3) {
            return "L3 Approver (plant requisitions and offers)";
        }
        String loc = row.getLocationName() != null ? row.getLocationName() : "location";
        if (row.getApproverRole() == ApproverRole.L1) {
            return "L1 Approver for " + loc;
        }
        return "L2 Approver for " + loc;
    }
}
