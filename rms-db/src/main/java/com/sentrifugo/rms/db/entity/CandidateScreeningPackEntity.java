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
@Table(name = "candidate_screening_packs", schema = "recruitment")
@Data
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
@SQLDelete(sql = "UPDATE recruitment.candidate_screening_packs SET is_active = false WHERE id = ?")
@Where(clause = "is_active = true")
public class CandidateScreeningPackEntity extends BaseEntity<UUID> {

    @Column(name = "candidate_id", nullable = false, unique = true)
    private UUID candidateId;

    @Column(name = "position_id", nullable = false)
    private UUID positionId;

    @Column(name = "access_token", nullable = false, unique = true)
    private UUID accessToken;

    @Column(name = "access_code_hash", nullable = false, length = 200)
    private String accessCodeHash;

    /** JSON checklist of required document keys. */
    @Column(name = "requirements_json", nullable = false, columnDefinition = "TEXT")
    private String requirementsJson;

    /** Candidate answered "I am still working at this company" when experience letter is required. */
    @Column(name = "still_employed")
    private Boolean stillEmployed;

    @Column(name = "review_locked", nullable = false)
    @Builder.Default
    private Boolean reviewLocked = false;

    /** True once candidate moved to Compensation (or further); Screening row stays but controls lock. */
    @Column(name = "moved_further", nullable = false)
    @Builder.Default
    private Boolean movedFurther = false;

    @Column(name = "invited_at", nullable = false)
    private LocalDateTime invitedAt;

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    /** Short-lived unlock session after Access Code succeeds. */
    @Column(name = "session_token")
    private UUID sessionToken;

    @Column(name = "session_expires_at")
    private LocalDateTime sessionExpiresAt;
}
