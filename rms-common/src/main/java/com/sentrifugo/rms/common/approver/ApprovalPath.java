package com.sentrifugo.rms.common.approver;

/**
 * Plant_13 approval chains.
 * <ul>
 *   <li>{@link #PLANT_CHAIN} — L1 → L2 → Corporate L3 (requisitions created by plant; offers for plant positions)</li>
 *   <li>{@link #CORP_CHAIN} — L1 → L2 only (requisitions created by Corporate; offers for Corporate positions)</li>
 * </ul>
 */
public enum ApprovalPath {
    PLANT_CHAIN,
    CORP_CHAIN;

    public boolean needsL3() {
        return this == PLANT_CHAIN;
    }
}
