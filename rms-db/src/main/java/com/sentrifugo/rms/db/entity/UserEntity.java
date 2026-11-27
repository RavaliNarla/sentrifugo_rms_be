package com.sentrifugo.rms.db.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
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

    @Column(name = "role", nullable = false)
    private String role;

    @Column(name = "email", nullable = false, unique = true)
    private String email;

    /** Stable login code shown in Admin → Users (e.g. EMP0001). */
    @Column(name = "employee_id", unique = true, length = 32)
    private String employeeId;

    /**
     * Work location = HRMS business unit, mirrored from {@code common.locations}.
     * Used for plant-level data scope (UAT_24/25). Null until synced from IAM.
     */
    @Column(name = "location_id")
    private UUID locationId;

    @Column(name = "location_hrms_id", length = 64)
    private String locationHrmsId;

    @Column(name = "location_name", length = 255)
    private String locationName;

    /** BCrypt hash — never returned in API responses. */
    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    /** Plain OTP for password reset (readable in DB for preview/testing). */
    @Column(name = "reset_otp", length = 12)
    private String resetOtp;

    @Column(name = "reset_otp_expires_at")
    private LocalDateTime resetOtpExpiresAt;
}
