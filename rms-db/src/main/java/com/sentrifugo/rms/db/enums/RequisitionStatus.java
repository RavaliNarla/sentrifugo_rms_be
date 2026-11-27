package com.sentrifugo.rms.db.enums;

public enum RequisitionStatus {
    NEW,
    L1_PENDING,
    L2_PENDING,
    /** Plant requisitions only — Corporate L1 acts as L3 after plant L2 (UAT_34). */
    L3_PENDING,
    APPROVED,
    L1_REJECTED,
    L2_REJECTED,
    L3_REJECTED,
    FULFILLED
}
