package com.sentrifugo.rms.common.service;

import com.sentrifugo.rms.common.approver.ApprovalPath;
import com.sentrifugo.rms.common.approver.ApproverLane;
import com.sentrifugo.rms.common.approver.ApproverScope;
import com.sentrifugo.rms.common.exception.CommonException;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Resolves L1/L2/L3 slots for the privilege remake (dept L1, Generic L1, multi L3).
 */
@Service
@RequiredArgsConstructor
public class ApproverRoutingService {

    private final RequisitionApproverRepository requisitionApproverRepository;
    private final LocationRepository locationRepository;
    private final UserRepository userRepository;

    public ApprovalPath resolvePath(boolean creatorCorporate, UUID jobLocationId, String jobLocationName) {
        boolean jobCorporate = isCorporateLocation(jobLocationId, jobLocationName);
        if (creatorCorporate) {
            return jobCorporate ? ApprovalPath.CORP_FOR_CORP : ApprovalPath.CORP_FOR_PLANT;
        }
        return ApprovalPath.PLANT_CREATED;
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

    /** L1 holders who should be notified / can decide for this requisition at L1. */
    public List<RequisitionApproverEntity> findL1Approvers(
            ApprovalPath path, UUID jobLocationId, UUID departmentId, String departmentName) {
        UUID corporateId = resolveCorporateLocationId();
        return switch (path) {
            case PLANT_CREATED, CORP_FOR_CORP -> findDeptL1(jobLocationId, departmentId, departmentName);
            case CORP_FOR_PLANT -> findGenericL1(corporateId);
        };
    }

    public List<RequisitionApproverEntity> findL2Approvers(ApprovalPath path, UUID jobLocationId) {
        UUID loc = switch (path) {
            case PLANT_CREATED -> jobLocationId;
            case CORP_FOR_PLANT, CORP_FOR_CORP -> resolveCorporateLocationId();
        };
        if (loc == null) {
            return List.of();
        }
        return requisitionApproverRepository.findByApproverRoleAndLocationId(ApproverRole.L2, loc).stream()
                .filter(a -> !Boolean.TRUE.equals(a.getIsGenericL1()))
                .collect(Collectors.toList());
    }

    /** Plant-lane L3 for requisitions (REQUISITION or BOTH). */
    public List<RequisitionApproverEntity> findPlantLaneL3ForRequisition() {
        return requisitionApproverRepository.findByApproverRole(ApproverRole.L3).stream()
                .filter(a -> ApproverLane.PLANT.equalsIgnoreCase(a.getL3Lane()))
                .filter(a -> ApproverScope.coversRequisition(a.getL3Scope()))
                .collect(Collectors.toList());
    }

    public List<RequisitionApproverEntity> findPlantLaneL3ForOffer() {
        return requisitionApproverRepository.findByApproverRole(ApproverRole.L3).stream()
                .filter(a -> ApproverLane.PLANT.equalsIgnoreCase(a.getL3Lane()))
                .filter(a -> ApproverScope.coversOffer(a.getL3Scope()))
                .collect(Collectors.toList());
    }

    public List<RequisitionApproverEntity> findCorporateOfficeL3ForOffer() {
        return requisitionApproverRepository.findByApproverRole(ApproverRole.L3).stream()
                .filter(a -> ApproverLane.CORPORATE_OFFICE.equalsIgnoreCase(a.getL3Lane()))
                .filter(a -> ApproverScope.coversOffer(a.getL3Scope()))
                .collect(Collectors.toList());
    }

    public boolean canActAsL1(RequisitionApproverEntity approver, ApprovalPath path,
                              UUID jobLocationId, UUID departmentId, String departmentName) {
        if (approver == null || approver.getApproverRole() != ApproverRole.L1) {
            return false;
        }
        return findL1Approvers(path, jobLocationId, departmentId, departmentName).stream()
                .anyMatch(a -> a.getApproverId().equals(approver.getApproverId()));
    }

    public boolean canActAsL2(RequisitionApproverEntity approver, ApprovalPath path, UUID jobLocationId) {
        if (approver == null || approver.getApproverRole() != ApproverRole.L2) {
            return false;
        }
        return findL2Approvers(path, jobLocationId).stream()
                .anyMatch(a -> a.getApproverId().equals(approver.getApproverId()));
    }

    public boolean canActAsPlantL3ForRequisition(RequisitionApproverEntity approver) {
        if (approver == null || approver.getApproverRole() != ApproverRole.L3) {
            return false;
        }
        return ApproverLane.PLANT.equalsIgnoreCase(approver.getL3Lane())
                && ApproverScope.coversRequisition(approver.getL3Scope());
    }

    public boolean canActAsPlantL3ForOffer(RequisitionApproverEntity approver) {
        if (approver == null || approver.getApproverRole() != ApproverRole.L3) {
            return false;
        }
        return ApproverLane.PLANT.equalsIgnoreCase(approver.getL3Lane())
                && ApproverScope.coversOffer(approver.getL3Scope());
    }

    public boolean canActAsCorpOfficeL3ForOffer(RequisitionApproverEntity approver) {
        if (approver == null || approver.getApproverRole() != ApproverRole.L3) {
            return false;
        }
        return ApproverLane.CORPORATE_OFFICE.equalsIgnoreCase(approver.getL3Lane())
                && ApproverScope.coversOffer(approver.getL3Scope());
    }

    /**
     * Pre-submit checks. Returns human-readable missing-slot messages (empty = OK).
     */
    public List<String> missingSlotsForRequisition(
            ApprovalPath path, UUID jobLocationId, String jobLocationName,
            UUID departmentId, String departmentName) {
        List<String> missing = new ArrayList<>();
        String locLabel = jobLocationName != null && !jobLocationName.isBlank() ? jobLocationName : "this location";
        String deptLabel = departmentName != null && !departmentName.isBlank() ? departmentName : "this department";

        if (findL1Approvers(path, jobLocationId, departmentId, departmentName).isEmpty()) {
            missing.add(switch (path) {
                case PLANT_CREATED ->
                        "No L1 Approver is configured for " + locLabel + " / " + deptLabel
                                + ". Ask an RMS Admin to assign a department L1.";
                case CORP_FOR_PLANT ->
                        "No Corporate Generic L1 Approver is configured. Ask an RMS Admin to add one "
                                + "(needed when Corporate creates jobs for a plant).";
                case CORP_FOR_CORP ->
                        "No L1 Approver is configured for Corporate Office / " + deptLabel
                                + ". Ask an RMS Admin to assign a department L1.";
            });
        }
        if (findL2Approvers(path, jobLocationId).isEmpty()) {
            String l2Loc = path == ApprovalPath.PLANT_CREATED ? locLabel : "Corporate Office";
            missing.add("No L2 Approver is configured for " + l2Loc
                    + ". Ask an RMS Admin to assign an L2 for that location.");
        }
        if (path != ApprovalPath.CORP_FOR_CORP && findPlantLaneL3ForRequisition().isEmpty()) {
            missing.add("No Corporate plant-lane L3 Approver (Requisition or Both) is configured. "
                    + "Ask an RMS Admin to add an L3 for plant locations.");
        }
        return missing;
    }

    public List<String> missingSlotsForOffer(
            ApprovalPath path, UUID jobLocationId, String jobLocationName,
            UUID departmentId, String departmentName) {
        List<String> missing = missingSlotsForRequisition(path, jobLocationId, jobLocationName, departmentId, departmentName);
        // Corp-for-corp offers need office L3; plant paths need plant-lane offer L3 (req check only covers req/both).
        if (path == ApprovalPath.CORP_FOR_CORP) {
            if (findCorporateOfficeL3ForOffer().isEmpty()) {
                missing.add("No Corporate-office L3 Approver (Offer) is configured. "
                        + "Ask an RMS Admin to add an L3 for Corporate Office offers.");
            }
            // Remove plant-lane L3 message if it was added (corp-for-corp req path doesn't need it)
            missing.removeIf(m -> m.contains("plant-lane L3"));
        } else if (findPlantLaneL3ForOffer().isEmpty()) {
            boolean already = missing.stream().anyMatch(m -> m.contains("plant-lane L3"));
            if (!already) {
                missing.add("No Corporate plant-lane L3 Approver (Offer or Both) is configured. "
                        + "Ask an RMS Admin to add an L3 for plant offers.");
            }
        }
        return missing;
    }

    public void assertCanSubmitRequisition(ApprovalPath path, UUID jobLocationId, String jobLocationName,
                                           UUID departmentId, String departmentName) {
        List<String> missing = missingSlotsForRequisition(path, jobLocationId, jobLocationName, departmentId, departmentName);
        if (!missing.isEmpty()) {
            throw new CommonException(String.join(" ", missing));
        }
    }

    public void assertCanSubmitOffer(ApprovalPath path, UUID jobLocationId, String jobLocationName,
                                     UUID departmentId, String departmentName) {
        List<String> missing = missingSlotsForOffer(path, jobLocationId, jobLocationName, departmentId, departmentName);
        if (!missing.isEmpty()) {
            throw new CommonException(String.join(" ", missing));
        }
    }

    private List<RequisitionApproverEntity> findDeptL1(UUID locationId, UUID departmentId, String departmentName) {
        if (locationId == null) {
            return List.of();
        }
        return requisitionApproverRepository.findByApproverRoleAndLocationId(ApproverRole.L1, locationId).stream()
                .filter(a -> !Boolean.TRUE.equals(a.getIsGenericL1()))
                .filter(a -> matchesDepartment(a, departmentId, departmentName))
                .collect(Collectors.toList());
    }

    private List<RequisitionApproverEntity> findGenericL1(UUID corporateLocationId) {
        if (corporateLocationId == null) {
            return List.of();
        }
        return requisitionApproverRepository.findByApproverRoleAndLocationId(ApproverRole.L1, corporateLocationId).stream()
                .filter(a -> Boolean.TRUE.equals(a.getIsGenericL1()))
                .collect(Collectors.toList());
    }

    private boolean matchesDepartment(RequisitionApproverEntity a, UUID departmentId, String departmentName) {
        if (departmentId != null && a.getDepartmentId() != null) {
            return departmentId.equals(a.getDepartmentId());
        }
        if (departmentName != null && a.getDepartmentName() != null) {
            return departmentName.trim().equalsIgnoreCase(a.getDepartmentName().trim());
        }
        return departmentId == null && departmentName == null;
    }

    public String labelFor(RequisitionApproverEntity row) {
        if (row.getApproverRole() == ApproverRole.L3) {
            String lane = ApproverLane.CORPORATE_OFFICE.equalsIgnoreCase(row.getL3Lane())
                    ? "Corporate Office" : "Plant";
            String scope = row.getL3Scope() != null ? row.getL3Scope().toLowerCase(Locale.ROOT) : "";
            return "L3 Approver (" + lane + " / " + scope + ")";
        }
        if (row.getApproverRole() == ApproverRole.L1 && Boolean.TRUE.equals(row.getIsGenericL1())) {
            return "Generic L1 Approver";
        }
        if (row.getApproverRole() == ApproverRole.L1) {
            String dept = row.getDepartmentName() != null ? " / " + row.getDepartmentName() : "";
            String loc = row.getLocationName() != null ? row.getLocationName() : "location";
            return "L1 Approver for " + loc + dept;
        }
        String loc = row.getLocationName() != null ? row.getLocationName() : "location";
        return "L2 Approver for " + loc;
    }
}
