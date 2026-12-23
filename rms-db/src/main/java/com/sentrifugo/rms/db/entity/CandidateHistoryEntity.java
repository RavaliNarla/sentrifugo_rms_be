package com.sentrifugo.rms.db.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.GenericGenerator;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only candidate journey log (U_13): one row per candidate or offer status the candidate
 * reaches. Never updated or deleted, so dates survive later overwrites of the live rows.
 * Does <strong>not</strong> extend {@link BaseEntity} so writes are not audited.
 */
@Entity
@Table(name = "candidate_history", schema = "recruitment",
        indexes = @Index(name = "idx_candidate_history_candidate", columnList = "candidate_id, occurred_at"))
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CandidateHistoryEntity {

    public static final String CATEGORY_CANDIDATE = "CANDIDATE";
    public static final String CATEGORY_OFFER = "OFFER";

    public static final String SOURCE_LIVE = "LIVE";
    public static final String SOURCE_BACKFILL = "BACKFILL";

    @Id
    @GeneratedValue(generator = "UUID")
    @GenericGenerator(name = "UUID", strategy = "org.hibernate.id.UUIDGenerator")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "candidate_id", nullable = false)
    private UUID candidateId;

    /** CANDIDATE (CandidateStatus) or OFFER (OfferStatus). */
    @Column(name = "category", nullable = false, length = 16)
    private String category;

    @Column(name = "status", nullable = false, length = 48)
    private String status;

    /** Interview round for interview statuses (INVITE_SENT, SCHEDULED, DECLINED, QUALIFIED, DISQUALIFIED). */
    @Column(name = "round")
    private Integer round;

    /** Short extra context, e.g. final score or agreed CTC at that moment. */
    @Column(name = "detail", length = 500)
    private String detail;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "actor_name", length = 255)
    private String actorName;

    /** LIVE (recorded as it happened) or BACKFILL (rebuilt from hr.audit_events). */
    @Column(name = "source", nullable = false, length = 16)
    private String source;
}
