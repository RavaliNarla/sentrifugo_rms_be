package com.sentrifugo.rms.common.approver;

/**
 * How a requisition/offer routes through L1 → L2 → (optional) L3.
 */
public enum ApprovalPath {
    /** Plant user created a plant-location job: plant dept L1 → plant L2 → plant-lane L3. */
    PLANT_CREATED,
    /** Corporate user created for a plant location: Generic L1 → corp L2 → plant-lane L3. */
    CORP_FOR_PLANT,
    /** Corporate user created for Corporate Office: corp dept L1 → corp L2 (req ends; offer → office L3). */
    CORP_FOR_CORP
}
