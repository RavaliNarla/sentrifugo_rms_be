package com.sentrifugo.rms.db.entity;

import com.sentrifugo.rms.db.enums.ApproverRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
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
     * Work location (BU) this L1/L2 slot covers. One L1 and one L2 per location (UAT_34).
     * Corporate location's L1 also acts as L3 for plant requisitions.
     */
    @Column(name = "location_id", nullable = false)
    private UUID locationId;

    @Column(name = "location_name", length = 255)
    private String locationName;
}
