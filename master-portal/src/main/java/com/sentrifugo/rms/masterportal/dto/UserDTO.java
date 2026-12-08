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

    /** L1 department (required for non-generic L1). */
    private UUID approverDepartmentId;
    private String approverDepartmentName;

    /** Corporate Generic L1 (multiple allowed). */
    private Boolean approverGenericL1;

    /** L3: {@code CORPORATE_OFFICE} or {@code PLANT}. */
    private String approverL3Lane;

    /** L3: {@code REQUISITION}, {@code OFFER}, or {@code BOTH}. */
    private String approverL3Scope;

    /** Slot location (work plant for L1/L2; Corporate for Generic L1 / L3). */
    private UUID approverLocationId;
    private String approverLocationName;

    /**
     * Required when clearing/replacing a unique slot (dept L1 or L2).
     */
    private UUID replacementUserId;
}
