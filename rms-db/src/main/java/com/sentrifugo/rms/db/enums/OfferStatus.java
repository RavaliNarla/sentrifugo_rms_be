package com.sentrifugo.rms.db.enums;

public enum OfferStatus {
    /** Drafted (or edited/regenerated after a rejection) - not yet submitted for approval, not sent. */
    GENERATED,
    /** Offer approval workflow (Section 12/16 of the requirements doc) - retained approval flow #2. */
    L1_PENDING,
    L2_PENDING,
    /** Plant offers only — Corporate L1 as L3 after plant L2 (UAT_34). */
    L3_PENDING,
    L1_REJECTED,
    L2_REJECTED,
    L3_REJECTED,
    /** L2-approved and automatically emailed to the candidate. */
    SENT,
    ACCEPTED,
    /** Candidate accepted the offer and was pushed into HRMS onboarding. */
    SENT_TO_ONBOARDING,
    REJECTED,
    EXPIRED
}
