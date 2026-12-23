package com.sentrifugo.rms.recruiterportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/**
 * One (requisition, position) pair in an approval queue — feeds the Location / Department /
 * Requisition / Position filter dropdowns across all pages of the queue.
 * A requisition with no positions yields one row with {@code positionId == null} and the
 * requisition header's location/department.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApprovalScopeRowDTO {
    private UUID requisitionId;
    private String requisitionCode;
    private String requisitionTitle;
    /** Department fixed on the requisition header (null for multi-department requisitions). */
    private String requisitionDepartmentName;
    private UUID positionId;
    private String positionTitleName;
    private UUID locationId;
    private String locationName;
    private String departmentName;
}
