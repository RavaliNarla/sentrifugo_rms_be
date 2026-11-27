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

    @NotBlank(message = "Role is required")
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

    /**
     * Approver slot from {@code hr.requisition_approvers}: {@code NONE}, {@code L1}, or {@code L2}.
     * On write: omit/null on update means leave unchanged; on add, null means NONE.
     */
    private String approverAccess;

    /**
     * Location (BU) for the L1/L2 slot — required when assigning L1 or L2 (UAT_34).
     * One L1 and one L2 per location.
     */
    private UUID approverLocationId;
    private String approverLocationName;

    /**
     * Required when clearing this user's L1/L2 slot (or deleting them while they hold one).
     * Must be another active user who is not already an approver.
     */
    private UUID replacementUserId;
}
