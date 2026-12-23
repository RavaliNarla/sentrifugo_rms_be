package com.sentrifugo.rms.recruiterportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/** Existing candidate in RMS matching a phone number and/or email (U_03 warning popup). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CandidateDuplicateMatchDTO {
    private UUID candidateId;
    private String candidateName;
    private String phone;
    private String email;
    private String requisitionCode;
    private String requisitionTitle;
    private String positionTitleName;
    private String locationName;
    /** Candidate's latest status (offer status if an offer exists, else candidate status). */
    private String latestStatus;
    private boolean matchedPhone;
    private boolean matchedEmail;
}
