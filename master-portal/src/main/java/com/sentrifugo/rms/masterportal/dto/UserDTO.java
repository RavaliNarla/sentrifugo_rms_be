package com.sentrifugo.rms.masterportal.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserDTO {
    private UUID id;

    @NotBlank(message = "Name is required")
    private String name;

    /**
     * Derived section summary for display / JWT compatibility (Admin, Recruiter, …).
     * Not accepted as source of truth on write — privileges drive it.
     */
    private String role;

    @NotBlank(message = "Email is required")
    @Email(message = "Email must be valid")
    private String email;

    /** HRMS employee code. Required when adding a user. */
    private String employeeId;

    /** HRMS business-unit id — used when adding a user to set plant scope. */
    private String locationHrmsId;
    private String locationName;
    private UUID locationId;
    private Boolean corporateAccess;

    /** Unused for HRMS-linked users. Left for older update payloads. */
    private String password;

    /* ---- Privilege flags ---- */

    private Boolean privManageUsers;
    private Boolean privManageMasters;
    private Boolean privManageRequisitions;
    private Boolean privManageCandidates;
    private Boolean privManagePanels;
    private Boolean privInterviewer;
    private Boolean privCompetencyRequired;

    /** Manage-requisitions scopes; null id = Any / Not Fixed. */
    private UUID scopeLocationId;
    private String scopeLocationName;
    private UUID scopeDepartmentId;
    private String scopeDepartmentName;
    private UUID scopePositionTitleId;
    private String scopePositionTitleName;

    /**
     * Approver level: {@code NONE}, {@code L1}, {@code L2}, or {@code L3}.
     * On write: omit/null on update means leave unchanged; on add, null means NONE.
     */
    private String approverAccess;

    /** @deprecated Plant_13 — department no longer used for L1. */
    private UUID approverDepartmentId;
    /** @deprecated Plant_13 */
    private String approverDepartmentName;

    /** @deprecated Plant_13 — Generic L1 removed. */
    private Boolean approverGenericL1;

    /** @deprecated Plant_13 — L3 always plant lane. */
    private String approverL3Lane;

    /** @deprecated Plant_13 — L3 always BOTH. */
    private String approverL3Scope;

    /** Slot location (work plant for L1/L2; Corporate for L3). */
    private UUID approverLocationId;
    private String approverLocationName;

    /** @deprecated Plant_13 — no forced replacement for multi slots. */
    private UUID replacementUserId;
}
