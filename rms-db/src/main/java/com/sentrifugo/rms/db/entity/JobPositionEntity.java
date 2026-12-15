package com.sentrifugo.rms.db.entity;

import com.sentrifugo.rms.db.enums.EmploymentType;
import com.sentrifugo.rms.db.enums.HiringType;
import com.sentrifugo.rms.db.enums.PositionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.Where;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "job_positions", schema = "recruitment")
@Data
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
@SQLDelete(sql = "UPDATE recruitment.job_positions SET is_active = false WHERE id = ?")
@Where(clause = "is_active = true")
public class JobPositionEntity extends BaseEntity<UUID> {

    @Column(name = "requisition_id", nullable = false)
    private UUID requisitionId;

    @Column(name = "department_id", nullable = false)
    private UUID departmentId;

    @Column(name = "department_hrms_id")
    private String departmentHrmsId;

    @Column(name = "department_name")
    private String departmentName;

    @Column(name = "location_id", nullable = false)
    private UUID locationId;

    @Column(name = "location_hrms_id")
    private String locationHrmsId;

    @Column(name = "location_name")
    private String locationName;

    @Column(name = "position_title_id", nullable = false)
    private UUID positionTitleId;

    @Column(name = "position_title_hrms_id")
    private String positionTitleHrmsId;

    @Column(name = "position_title_name")
    private String positionTitleName;

    @Column(name = "job_description", columnDefinition = "TEXT")
    private String jobDescription;

    @Column(name = "roles_responsibilities", columnDefinition = "TEXT")
    private String rolesResponsibilities;

    /**
     * Plant_01 / Plant_08: JSON array of qualification groups (OR).
     * Each education row may include specializationIds + certificationIds.
     */
    @Column(name = "qualification_groups", columnDefinition = "TEXT")
    private String qualificationGroupsJson;

    /**
     * Legacy single experience value. Prefer {@link #minExperienceYears} / {@link #maxExperienceYears}
     * (Plant_07). Kept for older rows; new writes mirror min into this column.
     */
    @Column(name = "experience_years")
    private Integer experienceYears;

    /** Optional minimum years of experience (Plant_07). */
    @Column(name = "min_experience_years")
    private Integer minExperienceYears;

    /** Optional maximum years of experience (Plant_07). */
    @Column(name = "max_experience_years")
    private Integer maxExperienceYears;

    /** Optional budget floor in INR (Plant_18). */
    @Column(name = "min_ctc", precision = 12, scale = 2)
    private BigDecimal minCtc;

    /** Optional budget ceiling in INR (Plant_18). */
    @Column(name = "max_ctc", precision = 12, scale = 2)
    private BigDecimal maxCtc;

    @Column(name = "medical_fitness_required")
    @Builder.Default
    private Boolean medicalFitnessRequired = false;

    @Column(name = "contractual_period")
    private String contractualPeriod;

    @Enumerated(EnumType.STRING)
    @Column(name = "employment_type")
    @Builder.Default
    private EmploymentType employmentType = EmploymentType.REGULAR;

    /** New hire vs replacement (Plant_02). Required on create/update; backfilled NEW_POSITION for legacy rows. */
    @Enumerated(EnumType.STRING)
    @Column(name = "hiring_type")
    @Builder.Default
    private HiringType hiringType = HiringType.NEW_POSITION;

    @Column(name = "vacancies")
    @Builder.Default
    private Integer vacancies = 1;

    /** Optional Job Description document (Plant_03); distinct from Roles & Responsibilities text. */
    @Column(name = "jd_doc_url")
    private String jdDocUrl;

    @Column(name = "approval_doc_url")
    private String approvalDocUrl;

    @Column(name = "approved_by_id")
    private UUID approvedById;

    @Column(name = "approved_by_other_text")
    private String approvedByOtherText;

    @Column(name = "approved_on")
    private LocalDate approvedOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    @Builder.Default
    private PositionStatus status = PositionStatus.NEW;
}
