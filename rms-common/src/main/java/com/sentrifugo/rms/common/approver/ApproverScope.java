package com.sentrifugo.rms.common.approver;

/** L3 scope values stored on {@code hr.requisition_approvers.l3_scope}. */
public final class ApproverScope {
    public static final String REQUISITION = "REQUISITION";
    public static final String OFFER = "OFFER";
    public static final String BOTH = "BOTH";

    private ApproverScope() {
    }

    public static boolean coversRequisition(String scope) {
        return REQUISITION.equalsIgnoreCase(scope) || BOTH.equalsIgnoreCase(scope);
    }

    public static boolean coversOffer(String scope) {
        return OFFER.equalsIgnoreCase(scope) || BOTH.equalsIgnoreCase(scope);
    }
}
