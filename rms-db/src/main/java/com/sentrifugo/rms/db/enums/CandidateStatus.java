package com.sentrifugo.rms.db.enums;

public enum CandidateStatus {
    /** Bulk-imported without a resume - becomes ADDED once a resume is uploaded via Edit. (Formerly DRAFT.) */
    RESUME_PENDING,
    ADDED,
    SHORTLISTED,
    /** Shortlist decision = REJECT. */
    REJECTED,
    /** Shortlist decision = ON-HOLD (display label: "ON HOLD"). */
    ON_HOLD,
    /** Interview invite emailed; awaiting Accept / Decline. Slot stays booked. */
    INVITE_SENT,
    /** Candidate accepted the interview invite. */
    SCHEDULED,
    /** Candidate declined the interview invite. Slot is freed. */
    DECLINED,
    QUALIFIED,
    DISQUALIFIED,
    /**
     * Legacy (P_19 interview-stage push). No longer set; CHECK kept + startup backfill → QUALIFIED.
     * Offer-pool onboarding uses {@code OfferStatus.SENT_TO_ONBOARDING} instead.
     */
    SENT_TO_ONBOARDING,
    /** Screening Pool — document invite emailed; awaiting candidate upload. */
    DOCUMENT_INVITATION_SENT,
    /** Screening Pool — candidate submitted required docs (editable until approve/reject). */
    DOCUMENTS_SUBMITTED,
    /** Screening Pool — recruiter rejected docs (terminal, view-only). */
    DOCUMENTS_REJECTED,
    /** Screening Pool — recruiter approved docs; eligible for Compensation. */
    DOCUMENTS_APPROVED,
    COMPENSATION_PENDING,
    /** Compensation details saved; eligible to move to Offer Pool. */
    COMPENSATION_SUBMITTED,
    MOVED_TO_OFFER
}
