package com.sentrifugo.rms.recruiterportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/** Current user's Manage requisitions scope; null fields mean Any / Not Fixed. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ManageRequisitionsScopeDTO {
    private UUID locationId;
    private String locationName;
    private UUID departmentId;
    private String departmentName;
    private UUID positionTitleId;
    private String positionTitleName;
    /** Department the scoped designation belongs to (master), so the FE can lock Department too. */
    private UUID positionTitleDepartmentId;
}
