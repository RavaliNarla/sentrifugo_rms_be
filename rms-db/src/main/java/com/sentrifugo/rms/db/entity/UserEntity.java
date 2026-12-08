package com.sentrifugo.rms.db.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.Where;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "users", schema = "hr")
@Data
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
@SQLDelete(sql = "UPDATE hr.users SET is_active = false WHERE id = ?")
@Where(clause = "is_active = true")
public class UserEntity extends BaseEntity<UUID> {

    @Column(name = "name", nullable = false)
    private String name;

    /**
     * Legacy label kept for JWT / search compatibility. Privileges are the source of truth
     * ({@code priv_*} columns). Updated to a section summary on save (e.g. Admin, Recruiter).
     */
    @Column(name = "role", nullable = false)
    private String role;

    @Column(name = "email", nullable = false, unique = true)
    private String email;

    @Column(name = "employee_id", unique = true, length = 32)
    private String employeeId;

    @Column(name = "location_id")
    private UUID locationId;

    @Column(name = "location_hrms_id", length = 64)
    private String locationHrmsId;

    @Column(name = "location_name", length = 255)
    private String locationName;

    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    @Column(name = "reset_otp", length = 12)
    private String resetOtp;

    @Column(name = "reset_otp_expires_at")
    private LocalDateTime resetOtpExpiresAt;

    /* ---- Privilege flags (remake) ---- */

    @Column(name = "priv_manage_users", nullable = false)
    @Builder.Default
    private Boolean privManageUsers = false;

    @Column(name = "priv_manage_masters", nullable = false)
    @Builder.Default
    private Boolean privManageMasters = false;

    @Column(name = "priv_manage_requisitions", nullable = false)
    @Builder.Default
    private Boolean privManageRequisitions = false;

    @Column(name = "priv_manage_candidates", nullable = false)
    @Builder.Default
    private Boolean privManageCandidates = false;

    @Column(name = "priv_manage_panels", nullable = false)
    @Builder.Default
    private Boolean privManagePanels = false;

    @Column(name = "priv_interviewer", nullable = false)
    @Builder.Default
    private Boolean privInterviewer = false;

    @Column(name = "priv_competency_required", nullable = false)
    @Builder.Default
    private Boolean privCompetencyRequired = false;

    /** Manage-requisitions scope; null = Any / Not Fixed. */
    @Column(name = "scope_location_id")
    private UUID scopeLocationId;

    @Column(name = "scope_location_name", length = 255)
    private String scopeLocationName;

    @Column(name = "scope_department_id")
    private UUID scopeDepartmentId;

    @Column(name = "scope_department_name", length = 255)
    private String scopeDepartmentName;

    @Column(name = "scope_position_title_id")
    private UUID scopePositionTitleId;

    @Column(name = "scope_position_title_name", length = 255)
    private String scopePositionTitleName;

    public boolean hasAnyPrivilege() {
        return Boolean.TRUE.equals(privManageUsers)
                || Boolean.TRUE.equals(privManageMasters)
                || Boolean.TRUE.equals(privManageRequisitions)
                || Boolean.TRUE.equals(privManageCandidates)
                || Boolean.TRUE.equals(privManagePanels)
                || Boolean.TRUE.equals(privInterviewer);
    }

    public boolean isAdminUser() {
        return Boolean.TRUE.equals(privManageUsers) || Boolean.TRUE.equals(privManageMasters);
    }
}
