package com.sentrifugo.rms.recruiterportal.service;

import com.sentrifugo.rms.common.service.UserLocationService;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.JobPositionEntity;
import com.sentrifugo.rms.db.entity.JobRequisitionEntity;
import com.sentrifugo.rms.db.enums.RequisitionStatus;
import com.sentrifugo.rms.db.repository.JobPositionRepository;
import com.sentrifugo.rms.db.repository.JobRequisitionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Shared plant-scope checks for recruiter-portal services (UAT_24/25). */
@Component
@RequiredArgsConstructor
public class PlantDataAccess {

    private final SecurityUtils securityUtils;
    private final UserLocationService userLocationService;
    private final JobPositionRepository jobPositionRepository;
    private final JobRequisitionRepository jobRequisitionRepository;

    public LocationScope currentScope() {
        return LocationScope.of(securityUtils.getCurrentUser());
    }

    /** Null = Corporate (no filter). Empty set = plant with no location synced. */
    public Set<UUID> visiblePositionIdsOrNull() {
        LocationScope scope = currentScope();
        if (scope.corporate()) {
            return null;
        }
        if (scope.locationId() == null) {
            return Set.of();
        }
        return jobPositionRepository.findAll().stream()
                .filter(p -> scope.locationId().equals(p.getLocationId()))
                .map(JobPositionEntity::getId)
                .collect(Collectors.toCollection(HashSet::new));
    }

    public boolean isRequisitionVisible(JobRequisitionEntity r) {
        LocationScope scope = currentScope();
        if (scope.corporate()) {
            return true;
        }
        if (scope.locationId() == null) {
            return false;
        }
        // Plant-header req: own approval path — visible at any status.
        if (scope.locationId().equals(r.getLocationId())) {
            return true;
        }
        // Corporate/other-header with a plant position: only after APPROVED (UAT_34).
        if (r.getStatus() != RequisitionStatus.APPROVED && r.getStatus() != RequisitionStatus.FULFILLED) {
            return false;
        }
        return jobPositionRepository.findByRequisitionId(r.getId()).stream()
                .anyMatch(p -> scope.locationId().equals(p.getLocationId()));
    }

    public void assertPositionAccessible(UUID positionId) {
        if (positionId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Position is required.");
        }
        JobPositionEntity position = jobPositionRepository.findById(positionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Position not found."));
        userLocationService.assertCanAccessLocation(securityUtils.getCurrentUser(), position.getLocationId());
    }

    public List<JobRequisitionEntity> filterRequisitions(List<JobRequisitionEntity> list) {
        LocationScope scope = currentScope();
        if (scope.corporate()) {
            return list;
        }
        return list.stream().filter(this::isRequisitionVisible).collect(Collectors.toList());
    }
}
