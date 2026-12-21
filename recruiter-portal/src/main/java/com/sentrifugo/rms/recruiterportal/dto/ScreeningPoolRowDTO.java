package com.sentrifugo.rms.recruiterportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScreeningPoolRowDTO {
    private UUID candidateId;
    private String candidateName;
    private String email;
    private String phone;
    private String photoUrl;
    /** Current candidate.status (DOCUMENT_* or later COMPENSATION_* etc.). */
    private String status;
    private Boolean reviewLocked;
    private Boolean movedFurther;
    private LocalDateTime invitedAt;
    private LocalDateTime submittedAt;
    private LocalDateTime reviewedAt;
    private ScreeningRequirementsDTO requirements;
    private Boolean stillEmployed;
    /** Candidate link closes 24h after the recruiter's Approve / Reject decision. */
    private LocalDateTime linkExpiresAt;
    private Boolean linkExpired;
    /** At least one interviewer score exists - drives the interview feedback (i) icon. */
    private boolean hasInterviewFeedback;
}
