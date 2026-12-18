package com.sentrifugo.rms.recruiterportal.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.UUID;

@Data
public class ScreeningInviteRequest {

    @NotNull
    private UUID candidateId;

    @NotNull
    private ScreeningRequirementsDTO requirements;
}
