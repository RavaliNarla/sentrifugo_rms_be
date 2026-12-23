package com.sentrifugo.rms.recruiterportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** Full candidate journey for the Candidate History page (U_13). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CandidateHistoryDTO {

    private UUID candidateId;
    private String name;
    private String email;
    private String phone;
    private String gender;
    private LocalDate dateOfBirth;
    private String photoUrl;
    private String resumeUrl;
    private String idProofUrl;
    private String status;
    private String statusLabel;

    private String requisitionCode;
    private String requisitionTitle;
    private String positionTitle;
    private String locationName;
    private String departmentName;

    private Instant addedAt;
    private String addedBy;

    /** Earliest recorded event; anything before it was not captured. */
    private Instant recordedFrom;

    private List<Milestone> milestones;
    private List<Event> timeline;
    private List<Round> rounds;
    private Screening screening;
    private Compensation compensation;
    private Offer offer;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Milestone {
        private String key;
        private String label;
        private Instant at;
        private String actor;
        private String detail;
        /** DONE, SKIPPED (not reached but the journey moved past / ended), or PENDING. */
        private String state;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Event {
        private Instant at;
        /** CANDIDATE, INTERVIEW, DOCUMENTS, COMPENSATION, OFFER, APPROVAL */
        private String category;
        private String status;
        private String title;
        private String detail;
        private String comments;
        private String actor;
        private Integer round;
        private String roundName;
        /** success, danger, warning, info, neutral — colour hint for the UI. */
        private String tone;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Round {
        private Integer round;
        private String roundName;
        private String panelName;
        private List<String> panelMembers;
        private LocalDate interviewDate;
        private LocalTime startTime;
        private LocalTime endTime;
        private Integer durationMinutes;
        private String interviewMode;
        private String interviewLocationName;
        private String meetingLink;
        private String venueAddress;
        private Instant invitedAt;
        private Instant respondedAt;
        /** INVITE_SENT, SCHEDULED, DECLINED, QUALIFIED, DISQUALIFIED */
        private String outcome;
        private Instant outcomeAt;
        private BigDecimal averageScore;
        private List<PanelMemberScoreViewDTO> scores;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Screening {
        private boolean packAvailable;
        private Instant invitedAt;
        private Instant submittedAt;
        private Instant reviewedAt;
        private String reviewedBy;
        private Integer documentCount;
        private String status;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Compensation {
        private BigDecimal currentCtc;
        private BigDecimal expectedCtc;
        private BigDecimal fixedPay;
        private BigDecimal variablePay;
        private BigDecimal bonus;
        private BigDecimal agreedCtc;
        private String comments;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Offer {
        private UUID offerId;
        private String status;
        private String statusLabel;
        private String templateName;
        private Instant initiatedAt;
        private String initiatedBy;
        private Instant sentAt;
        private Instant decidedAt;
        private LocalDate acceptBeforeDate;
        private LocalDate joiningDate;
        private String offerFileUrl;
        private String hrmsOnboardingId;
        /** Newest first, same wording as the Offer Approvals history. */
        private List<OfferApprovalHistoryDTO> approvalHistory;
    }
}
