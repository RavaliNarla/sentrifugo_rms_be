package com.sentrifugo.rms.db.enums;

/**
 * How an interview is conducted (Plant_10).
 * ONLINE = virtual (Teams join link);
 * OFFLINE = in person at interview location (no Teams link);
 * ANY = candidate may attend online or in person (Teams link + location).
 */
public enum InterviewMode {
    ONLINE,
    OFFLINE,
    ANY
}
