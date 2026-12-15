package com.sentrifugo.rms.db.enums;

/**
 * Whether a job position is for a net-new hire or a replacement of someone who left.
 * Plant_02 — stored for reporting/display; no workflow branching yet.
 */
public enum HiringType {
    NEW_POSITION,
    REPLACEMENT
}
