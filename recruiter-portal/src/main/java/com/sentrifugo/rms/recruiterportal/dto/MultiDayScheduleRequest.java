package com.sentrifugo.rms.recruiterportal.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;
import java.util.UUID;

/**
 * Schedule Interviews page: one round spread across several days (each day = panel + date + window).
 * All days are saved in one transaction - either every day is scheduled or none are.
 * round / roundName apply to every day and override the per-day values.
 * Interview location (when Corporate schedules a plant job) applies to the whole submit.
 */
public class MultiDayScheduleRequest {

    /** Omit or 1 = first schedule; Schedule Next Round passes current round + 1. */
    private Integer round;

    /** Optional label shown in Interview Pool as "1 (Technical)". Max 120 chars. */
    private String roundName;

    /** Where interviews are held (all days). Optional outside Corporate→plant scenario. */
    private UUID interviewLocationId;
    private String interviewLocationName;

    @NotEmpty(message = "Add at least one interview day")
    @Valid
    private List<ScheduleInterviewRequest> days;

    public Integer getRound() {
        return round;
    }

    public void setRound(Integer round) {
        this.round = round;
    }

    public String getRoundName() {
        return roundName;
    }

    public void setRoundName(String roundName) {
        this.roundName = roundName;
    }

    public UUID getInterviewLocationId() {
        return interviewLocationId;
    }

    public void setInterviewLocationId(UUID interviewLocationId) {
        this.interviewLocationId = interviewLocationId;
    }

    public String getInterviewLocationName() {
        return interviewLocationName;
    }

    public void setInterviewLocationName(String interviewLocationName) {
        this.interviewLocationName = interviewLocationName;
    }

    public List<ScheduleInterviewRequest> getDays() {
        return days;
    }

    public void setDays(List<ScheduleInterviewRequest> days) {
        this.days = days;
    }
}
