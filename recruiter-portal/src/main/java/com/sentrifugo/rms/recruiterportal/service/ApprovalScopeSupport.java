package com.sentrifugo.rms.recruiterportal.service;

import com.sentrifugo.rms.db.entity.DepartmentEntity;
import com.sentrifugo.rms.db.entity.JobPositionEntity;
import com.sentrifugo.rms.db.entity.JobRequisitionEntity;
import com.sentrifugo.rms.db.entity.LocationEntity;
import com.sentrifugo.rms.db.entity.PositionTitleEntity;
import com.sentrifugo.rms.db.repository.DepartmentRepository;
import com.sentrifugo.rms.db.repository.JobPositionRepository;
import com.sentrifugo.rms.db.repository.LocationRepository;
import com.sentrifugo.rms.db.repository.PositionTitleRepository;
import com.sentrifugo.rms.recruiterportal.dto.ApprovalScopeRowDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Location / Department / Requisition / Position filtering shared by the Requisition and Offer
 * approval queues (U_02). Department matches by name (case-insensitive) on the position, or on the
 * requisition header when the requisition is department-fixed.
 */
@Component
@RequiredArgsConstructor
public class ApprovalScopeSupport {

    private final JobPositionRepository jobPositionRepository;
    private final DepartmentRepository departmentRepository;
    private final LocationRepository locationRepository;
    private final PositionTitleRepository positionTitleRepository;

    public record Filter(UUID locationId, String department, UUID requisitionId, UUID positionId) {

        public static Filter of(UUID locationId, String department, UUID requisitionId, UUID positionId) {
            String dept = department == null || department.isBlank() ? null : department.trim();
            return new Filter(locationId, dept, requisitionId, positionId);
        }

        public boolean isEmpty() {
            return locationId == null && department == null && requisitionId == null && positionId == null;
        }

        public boolean matches(ApprovalScopeRowDTO row) {
            if (row == null) {
                return false;
            }
            if (locationId != null && !locationId.equals(row.getLocationId())) {
                return false;
            }
            if (requisitionId != null && !requisitionId.equals(row.getRequisitionId())) {
                return false;
            }
            if (positionId != null && !positionId.equals(row.getPositionId())) {
                return false;
            }
            if (department != null) {
                String d = norm(department);
                return d.equals(norm(row.getDepartmentName())) || d.equals(norm(row.getRequisitionDepartmentName()));
            }
            return true;
        }

        public boolean matchesAny(Collection<ApprovalScopeRowDTO> rows) {
            if (isEmpty()) {
                return true;
            }
            return rows != null && rows.stream().anyMatch(this::matches);
        }
    }

    /** Rows per requisition id (insertion order follows {@code reqs}). */
    public Map<UUID, List<ApprovalScopeRowDTO>> rowsForRequisitions(List<JobRequisitionEntity> reqs) {
        Map<UUID, List<ApprovalScopeRowDTO>> out = new LinkedHashMap<>();
        if (reqs == null || reqs.isEmpty()) {
            return out;
        }
        Names names = new Names();
        Map<UUID, List<JobPositionEntity>> positionsByReq = jobPositionRepository
                .findByRequisitionIdIn(reqs.stream().map(JobRequisitionEntity::getId).collect(Collectors.toList()))
                .stream()
                .collect(Collectors.groupingBy(JobPositionEntity::getRequisitionId));
        for (JobRequisitionEntity req : reqs) {
            List<JobPositionEntity> positions = positionsByReq.getOrDefault(req.getId(), List.of());
            List<ApprovalScopeRowDTO> rows = new ArrayList<>();
            if (positions.isEmpty()) {
                rows.add(row(req, null, names));
            } else {
                positions.forEach(p -> rows.add(row(req, p, names)));
            }
            out.put(req.getId(), rows);
        }
        return out;
    }

    public ApprovalScopeRowDTO rowFor(JobRequisitionEntity req, JobPositionEntity position) {
        return row(req, position, new Names());
    }

    private ApprovalScopeRowDTO row(JobRequisitionEntity req, JobPositionEntity pos, Names names) {
        String reqDept = req == null ? null : names.department(req.getDepartmentId(), req.getDepartmentName());
        ApprovalScopeRowDTO.ApprovalScopeRowDTOBuilder b = ApprovalScopeRowDTO.builder()
                .requisitionId(req == null ? null : req.getId())
                .requisitionCode(req == null ? null : req.getRequisitionCode())
                .requisitionTitle(req == null ? null : req.getTitle())
                .requisitionDepartmentName(reqDept);
        if (pos != null) {
            return b.positionId(pos.getId())
                    .positionTitleName(names.positionTitle(pos.getPositionTitleId(), pos.getPositionTitleName()))
                    .locationId(pos.getLocationId())
                    .locationName(names.location(pos.getLocationId(), pos.getLocationName()))
                    .departmentName(names.department(pos.getDepartmentId(), pos.getDepartmentName()))
                    .build();
        }
        return b.locationId(req == null ? null : req.getLocationId())
                .locationName(req == null ? null : names.location(req.getLocationId(), req.getLocationName()))
                .departmentName(reqDept)
                .build();
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    /** Per-call lookup cache for master names missing on denormalised columns. */
    private final class Names {
        private final Map<UUID, String> departments = new HashMap<>();
        private final Map<UUID, String> locations = new HashMap<>();
        private final Map<UUID, String> titles = new HashMap<>();

        String department(UUID id, String stored) {
            if (stored != null && !stored.isBlank()) {
                return stored;
            }
            if (id == null) {
                return null;
            }
            return departments.computeIfAbsent(id,
                    k -> departmentRepository.findById(k).map(DepartmentEntity::getName).orElse(null));
        }

        String location(UUID id, String stored) {
            if (stored != null && !stored.isBlank()) {
                return stored;
            }
            if (id == null) {
                return null;
            }
            return locations.computeIfAbsent(id,
                    k -> locationRepository.findById(k).map(LocationEntity::getName).orElse(null));
        }

        String positionTitle(UUID id, String stored) {
            if (stored != null && !stored.isBlank()) {
                return stored;
            }
            if (id == null) {
                return null;
            }
            return titles.computeIfAbsent(id,
                    k -> positionTitleRepository.findById(k).map(PositionTitleEntity::getName).orElse(null));
        }
    }
}
