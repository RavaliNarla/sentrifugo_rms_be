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
@Table(name = "candidate_screening_documents", schema = "recruitment")
@Data
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
@SQLDelete(sql = "UPDATE recruitment.candidate_screening_documents SET is_active = false WHERE id = ?")
@Where(clause = "is_active = true")
public class CandidateScreeningDocumentEntity extends BaseEntity<UUID> {

    @Column(name = "pack_id", nullable = false)
    private UUID packId;

    /** e.g. OFFER_APPOINTMENT_LETTER, PAYSLIP, PREVIOUS_COMPANY_EXPERIENCE, EDU_TENTH */
    @Column(name = "doc_key", nullable = false, length = 64)
    private String docKey;

    /** Payslip 1–3; previous-company slots 0..n; usually 0 for single-file docs. */
    @Column(name = "slot_index", nullable = false)
    @Builder.Default
    private Integer slotIndex = 0;

    @Column(name = "blob_url", nullable = false, length = 1000)
    private String blobUrl;

    @Column(name = "original_filename", length = 500)
    private String originalFilename;

    @Column(name = "uploaded_at", nullable = false)
    private LocalDateTime uploadedAt;
}
