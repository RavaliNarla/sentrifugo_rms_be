package com.sentrifugo.rms.db.repository;

import com.sentrifugo.rms.db.entity.JobRequisitionEntity;
import com.sentrifugo.rms.db.enums.RequisitionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface JobRequisitionRepository extends JpaRepository<JobRequisitionEntity, UUID> {

    Page<JobRequisitionEntity> findAllByOrderByCreatedDateDesc(Pageable pageable);

    List<JobRequisitionEntity> findByStatusIn(List<RequisitionStatus> statuses);

    List<JobRequisitionEntity> findByStatus(RequisitionStatus status);

    @Query("SELECT r FROM JobRequisitionEntity r WHERE r.status = :status ORDER BY r.title ASC")
    List<JobRequisitionEntity> findApprovedForDropdown(@Param("status") RequisitionStatus status);

    /** Plant scope: requisition's own location or any position at that location. Null scope = all (Corporate). */
    @Query("SELECT r FROM JobRequisitionEntity r WHERE r.status = :status AND " +
            "(:scopeLocationId IS NULL OR r.locationId = :scopeLocationId OR EXISTS (" +
            "SELECT 1 FROM JobPositionEntity p WHERE p.requisitionId = r.id AND p.locationId = :scopeLocationId)) " +
            "ORDER BY r.title ASC")
    List<JobRequisitionEntity> findApprovedForDropdownScoped(
            @Param("status") RequisitionStatus status,
            @Param("scopeLocationId") UUID scopeLocationId);

    @Query(value = "SELECT nextval('recruitment.requisition_code_seq')", nativeQuery = true)
    Long nextRequisitionCodeSeq();

    // Drives the Job Postings screen: server-side search/filter, paginated. Job title/department/location
    // filters match if ANY position on the requisition has that value (mirrors the old client-side filter,
    // which checked each of the three independently rather than requiring one position to match all three).
    @Query("SELECT r FROM JobRequisitionEntity r WHERE " +
            "(:status IS NULL OR r.status = :status) AND " +
            "(:search IS NULL OR :search = '' OR LOWER(r.requisitionCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(r.title) LIKE LOWER(CONCAT('%', :search, '%'))) AND " +
            "(:yearFrom IS NULL OR YEAR(r.startDate) >= :yearFrom) AND " +
            "(:yearTo IS NULL OR YEAR(r.startDate) <= :yearTo) AND " +
            "(:month IS NULL OR MONTH(r.startDate) = :month) AND " +
            "(:jobTitle IS NULL OR EXISTS (SELECT 1 FROM JobPositionEntity p JOIN PositionTitleEntity pt ON pt.id = p.positionTitleId WHERE p.requisitionId = r.id AND pt.name = :jobTitle)) AND " +
            "(:department IS NULL OR EXISTS (SELECT 1 FROM JobPositionEntity p JOIN DepartmentEntity d ON d.id = p.departmentId WHERE p.requisitionId = r.id AND d.name = :department)) AND " +
            "(:location IS NULL OR EXISTS (SELECT 1 FROM JobPositionEntity p JOIN LocationEntity l ON l.id = p.locationId WHERE p.requisitionId = r.id AND l.name = :location)) AND " +
            // Plant scope (UAT_34): own-location header reqs always; other-header reqs that only
            // contain this plant as a position (e.g. Corporate-created) only after APPROVED/FULFILLED.
            "(:scopeLocationId IS NULL OR r.locationId = :scopeLocationId OR (" +
            "(r.status = com.sentrifugo.rms.db.enums.RequisitionStatus.APPROVED OR r.status = com.sentrifugo.rms.db.enums.RequisitionStatus.FULFILLED) AND EXISTS (" +
            "SELECT 1 FROM JobPositionEntity p2 WHERE p2.requisitionId = r.id AND p2.locationId = :scopeLocationId))) AND " +
            // Manage requisitions scope (U_06 / Job Postings): when dept/pos/location scope is set,
            // require at least one position matching ALL active scope fields (or an empty draft req
            // whose header matches location & department).
            "((:scopeLocationId IS NULL AND :scopeDepartmentId IS NULL AND :scopePositionTitleId IS NULL) OR " +
            "EXISTS (SELECT 1 FROM JobPositionEntity ps WHERE ps.requisitionId = r.id " +
            "AND (:scopeLocationId IS NULL OR ps.locationId = :scopeLocationId) " +
            "AND (:scopeDepartmentId IS NULL OR ps.departmentId = :scopeDepartmentId) " +
            "AND (:scopePositionTitleId IS NULL OR ps.positionTitleId = :scopePositionTitleId)) OR " +
            "(NOT EXISTS (SELECT 1 FROM JobPositionEntity pe WHERE pe.requisitionId = r.id) " +
            "AND (:scopeLocationId IS NULL OR r.locationId = :scopeLocationId) " +
            "AND (:scopeDepartmentId IS NULL OR r.departmentId = :scopeDepartmentId)))")
    Page<JobRequisitionEntity> search(
            @Param("search") String search,
            @Param("status") RequisitionStatus status,
            @Param("yearFrom") Integer yearFrom,
            @Param("yearTo") Integer yearTo,
            @Param("month") Integer month,
            @Param("jobTitle") String jobTitle,
            @Param("department") String department,
            @Param("location") String location,
            @Param("scopeLocationId") UUID scopeLocationId,
            @Param("scopeDepartmentId") UUID scopeDepartmentId,
            @Param("scopePositionTitleId") UUID scopePositionTitleId,
            Pageable pageable);

    @Query("SELECT DISTINCT YEAR(r.startDate) FROM JobRequisitionEntity r WHERE r.startDate IS NOT NULL ORDER BY 1 DESC")
    List<Integer> findDistinctStartYears();

    // Drives the Requisition Approvals (L1/L2) screen: server-side search/status-filter, paginated,
    // newest first. allowedStatuses is the fixed set of statuses visible at that approval level;
    // status further narrows within that set when the approver picks a specific status filter.
    @Query("SELECT r FROM JobRequisitionEntity r WHERE r.status IN :allowedStatuses AND " +
            "(:status IS NULL OR r.status = :status) AND " +
            "(:search IS NULL OR :search = '' OR LOWER(r.requisitionCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(r.title) LIKE LOWER(CONCAT('%', :search, '%'))) AND " +
            "(:scopeLocationId IS NULL OR COALESCE(r.approvalLocationId, r.locationId) = :scopeLocationId OR (" +
            "(r.status = com.sentrifugo.rms.db.enums.RequisitionStatus.APPROVED OR r.status = com.sentrifugo.rms.db.enums.RequisitionStatus.FULFILLED) AND EXISTS (" +
            "SELECT 1 FROM JobPositionEntity p WHERE p.requisitionId = r.id AND p.locationId = :scopeLocationId)))")
    Page<JobRequisitionEntity> searchForApproval(
            @Param("allowedStatuses") List<RequisitionStatus> allowedStatuses,
            @Param("status") RequisitionStatus status,
            @Param("search") String search,
            @Param("scopeLocationId") UUID scopeLocationId,
            Pageable pageable);
}
