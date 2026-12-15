package com.sentrifugo.rms.recruiterportal.dto;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobPositionDTO {
    private UUID id;
    private UUID requisitionId;

    @NotNull(message = "Department is required")
    private UUID departmentId;
    private String departmentName;

    @NotNull(message = "Location is required")
    private UUID locationId;
    private String locationName;

    @NotNull(message = "Position title is required")
    private UUID positionTitleId;
    private String positionTitleName;

    private String jobDescription;

    /** Manually-entered on the position itself - distinct from the Position Master's own copy (see Section 6 of the requirements doc). */
    private String rolesResponsibilities;

    /**
     * Plant_01 / Plant_08: alternative qualification groups (OR).
     * Each education row has optional multi-select specializations + certifications.
     */
    @Builder.Default
    private List<QualificationGroupDTO> qualificationGroups = new ArrayList<>();

    /** @deprecated Prefer minExperienceYears / maxExperienceYears (Plant_07). Still populated from min for legacy clients. */
    private Integer experienceYears;

    /** Optional minimum years of experience (Plant_07). */
    private Integer minExperienceYears;

    /** Optional maximum years of experience (Plant_07). */
    private Integer maxExperienceYears;

    /** Optional budget floor in INR (Plant_18). */
    private BigDecimal minCtc;

    /** Optional budget ceiling in INR (Plant_18). */
    private BigDecimal maxCtc;

    private Boolean medicalFitnessRequired;

    /** Only applicable/shown when employmentType = CONTRACT. */
    private String contractualPeriod;

    private String employmentType;

    /** NEW_POSITION or REPLACEMENT (Plant_02). Mandatory on create/update. */
    private String hiringType;

    private Integer vacancies;

    /** Optional Job Description document path (Plant_03). */
    private String jdDocUrl;

    private String approvalDocUrl;

    private UUID approvedById;
    private String approvedByName;

    /** Free-text approver name, used when the selected Approved-By role is "Others". */
    private String approvedByOtherText;

    private LocalDate approvedOn;

    private String status;

    /** When true on update/create, clears the stored approval document (no new file). */
    private Boolean clearApprovalDoc;

    /** When true on update/create, clears the stored JD document (no new file). */
    private Boolean clearJdDoc;
}
