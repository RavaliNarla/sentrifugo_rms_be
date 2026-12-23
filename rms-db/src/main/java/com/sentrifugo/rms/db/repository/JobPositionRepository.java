package com.sentrifugo.rms.db.repository;

import com.sentrifugo.rms.db.entity.JobPositionEntity;
import com.sentrifugo.rms.db.enums.PositionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface JobPositionRepository extends JpaRepository<JobPositionEntity, UUID> {
    List<JobPositionEntity> findByRequisitionId(UUID requisitionId);
    List<JobPositionEntity> findByRequisitionIdIn(List<UUID> requisitionIds);
    List<JobPositionEntity> findByRequisitionIdAndStatus(UUID requisitionId, PositionStatus status);

    boolean existsByRequisitionIdAndDepartmentIdAndLocationIdAndPositionTitleId(
            UUID requisitionId, UUID departmentId, UUID locationId, UUID positionTitleId);

    // Distinct values actually used across positions visible to the user's Job Postings scope.
    @Query("SELECT DISTINCT pt.name FROM JobPositionEntity p JOIN PositionTitleEntity pt ON pt.id = p.positionTitleId " +
            "JOIN JobRequisitionEntity r ON r.id = p.requisitionId WHERE " +
            "(:scopeLocationId IS NULL OR (p.locationId = :scopeLocationId AND (r.locationId = :scopeLocationId OR r.status IN (com.sentrifugo.rms.db.enums.RequisitionStatus.APPROVED, com.sentrifugo.rms.db.enums.RequisitionStatus.FULFILLED)))) AND " +
            "(:scopeDepartmentId IS NULL OR p.departmentId = :scopeDepartmentId) AND " +
            "(:scopePositionTitleId IS NULL OR p.positionTitleId = :scopePositionTitleId) " +
            "ORDER BY pt.name")
    List<String> findDistinctPositionTitleNamesScoped(
            @Param("scopeLocationId") UUID scopeLocationId,
            @Param("scopeDepartmentId") UUID scopeDepartmentId,
            @Param("scopePositionTitleId") UUID scopePositionTitleId);

    @Query("SELECT DISTINCT d.name FROM JobPositionEntity p JOIN DepartmentEntity d ON d.id = p.departmentId " +
            "JOIN JobRequisitionEntity r ON r.id = p.requisitionId WHERE " +
            "(:scopeLocationId IS NULL OR (p.locationId = :scopeLocationId AND (r.locationId = :scopeLocationId OR r.status IN (com.sentrifugo.rms.db.enums.RequisitionStatus.APPROVED, com.sentrifugo.rms.db.enums.RequisitionStatus.FULFILLED)))) AND " +
            "(:scopeDepartmentId IS NULL OR p.departmentId = :scopeDepartmentId) AND " +
            "(:scopePositionTitleId IS NULL OR p.positionTitleId = :scopePositionTitleId) " +
            "ORDER BY d.name")
    List<String> findDistinctDepartmentNamesScoped(
            @Param("scopeLocationId") UUID scopeLocationId,
            @Param("scopeDepartmentId") UUID scopeDepartmentId,
            @Param("scopePositionTitleId") UUID scopePositionTitleId);

    @Query("SELECT DISTINCT l.name FROM JobPositionEntity p JOIN LocationEntity l ON l.id = p.locationId " +
            "JOIN JobRequisitionEntity r ON r.id = p.requisitionId WHERE " +
            "(:scopeLocationId IS NULL OR (p.locationId = :scopeLocationId AND (r.locationId = :scopeLocationId OR r.status IN (com.sentrifugo.rms.db.enums.RequisitionStatus.APPROVED, com.sentrifugo.rms.db.enums.RequisitionStatus.FULFILLED)))) AND " +
            "(:scopeDepartmentId IS NULL OR p.departmentId = :scopeDepartmentId) AND " +
            "(:scopePositionTitleId IS NULL OR p.positionTitleId = :scopePositionTitleId) " +
            "ORDER BY l.name")
    List<String> findDistinctLocationNamesScoped(
            @Param("scopeLocationId") UUID scopeLocationId,
            @Param("scopeDepartmentId") UUID scopeDepartmentId,
            @Param("scopePositionTitleId") UUID scopePositionTitleId);
}
