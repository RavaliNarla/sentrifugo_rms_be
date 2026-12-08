package com.sentrifugo.rms.db.entity;

import com.sentrifugo.rms.db.enums.ApproverRole;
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

import java.util.UUID;

@Entity
@Table(name = "requisition_approvers", schema = "hr")
@Data
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
@SQLDelete(sql = "UPDATE hr.requisition_approvers SET is_active = false WHERE id = ?")
@Where(clause = "is_active = true")
public class RequisitionApproverEntity extends BaseEntity<UUID> {

    @Column(name = "approver_id", nullable = false)
    private UUID approverId;

    @Enumerated(EnumType.STRING)
    @Column(name = "approver_role", nullable = false)
    private ApproverRole approverRole;

    /**
     * Slot location: work plant for L1/L2; Corporate Office location for Generic L1 and L3 rows.
     */
    @Column(name = "location_id", nullable = false)
    private UUID locationId;

    @Column(name = "location_name", length = 255)
    private String locationName;

    /** L1 department slot (null when {@link #isGenericL1}). */
    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "department_name", length = 255)
    private String departmentName;

    /** Corporate Generic L1 — any plant department for corporate-created plant jobs. */
    @Column(name = "is_generic_l1", nullable = false)
    @Builder.Default
    private Boolean isGenericL1 = false;

    /** L3 only: {@code CORPORATE_OFFICE} (offers) or {@code PLANT}. */
    @Column(name = "l3_lane", length = 32)
    private String l3Lane;

    /** L3 only: {@code REQUISITION}, {@code OFFER}, or {@code BOTH}. Corporate-office lane is offer-only. */
    @Column(name = "l3_scope", length = 32)
    private String l3Scope;
}
