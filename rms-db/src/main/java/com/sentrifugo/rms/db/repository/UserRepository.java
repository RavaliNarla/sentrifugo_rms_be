package com.sentrifugo.rms.db.repository;

import com.sentrifugo.rms.db.entity.UserEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<UserEntity, UUID> {
    Optional<UserEntity> findByEmailIgnoreCase(String email);

    /** Bypasses soft-delete @Where so we can reactivate or detect unique clashes. */
    @Query(value = "SELECT * FROM hr.users WHERE LOWER(email) = LOWER(:email) LIMIT 1", nativeQuery = true)
    Optional<UserEntity> findIncludingInactiveByEmailIgnoreCase(@Param("email") String email);

    @Query(value = "SELECT * FROM hr.users WHERE id = :id LIMIT 1", nativeQuery = true)
    Optional<UserEntity> findIncludingInactiveById(@Param("id") UUID id);

    @Query(value = "SELECT * FROM hr.users WHERE LOWER(employee_id) = LOWER(:employeeId) LIMIT 1", nativeQuery = true)
    Optional<UserEntity> findIncludingInactiveByEmployeeIdIgnoreCase(@Param("employeeId") String employeeId);

    @Query(value = """
            SELECT * FROM hr.users
            WHERE (priv_manage_users = true OR priv_manage_masters = true OR LOWER(role) = 'admin')
            ORDER BY name ASC
            """, nativeQuery = true)
    List<UserEntity> findAdminsIncludingInactive();

    @Query("""
            SELECT COUNT(u) FROM UserEntity u
            WHERE u.privManageUsers = true
            """)
    long countManageUsersAdmins();

    @Query("""
            SELECT u FROM UserEntity u
            WHERE u.privInterviewer = true
            ORDER BY u.name ASC
            """)
    List<UserEntity> findInterviewers();

    Optional<UserEntity> findByEmployeeIdIgnoreCase(String employeeId);

    @Query("""
        SELECT u FROM UserEntity u
        WHERE LOWER(u.email) = LOWER(:username)
           OR LOWER(u.employeeId) = LOWER(:username)
        """)
    Optional<UserEntity> findByEmailOrEmployeeIdIgnoreCase(@Param("username") String username);

    List<UserEntity> findByRoleIn(List<String> roles);

    // Paginated - drives the Users admin screen.
    Page<UserEntity> findAllByOrderByNameAsc(Pageable pageable);

    @Query("""
        SELECT u FROM UserEntity u
        WHERE u.locationId = :locationId
        ORDER BY u.name ASC
        """)
    Page<UserEntity> findByLocationIdOrderByNameAsc(@Param("locationId") UUID locationId, Pageable pageable);

    // Also match work location_name and approver slot location_name (e.g. "mat" → Mattampally).
    @Query("""
        SELECT u FROM UserEntity u
        WHERE (:locationId IS NULL OR u.locationId = :locationId)
          AND (
                LOWER(u.name) LIKE LOWER(CONCAT('%', :search, '%'))
             OR LOWER(u.role) LIKE LOWER(CONCAT('%', :search, '%'))
             OR LOWER(u.email) LIKE LOWER(CONCAT('%', :search, '%'))
             OR LOWER(COALESCE(u.employeeId, '')) LIKE LOWER(CONCAT('%', :search, '%'))
             OR LOWER(COALESCE(u.locationName, '')) LIKE LOWER(CONCAT('%', :search, '%'))
             OR EXISTS (
                  SELECT 1 FROM RequisitionApproverEntity a
                  WHERE a.approverId = u.id
                    AND LOWER(COALESCE(a.locationName, '')) LIKE LOWER(CONCAT('%', :search, '%'))
             )
          )
        ORDER BY u.name ASC
        """)
    Page<UserEntity> search(@Param("search") String search,
                            @Param("locationId") UUID locationId,
                            Pageable pageable);

    @Query(value = "SELECT MAX(CAST(SUBSTRING(employee_id FROM 4) AS INTEGER)) FROM hr.users WHERE employee_id ~ '^EMP[0-9]+$'", nativeQuery = true)
    Integer findMaxEmployeeSequence();
}
