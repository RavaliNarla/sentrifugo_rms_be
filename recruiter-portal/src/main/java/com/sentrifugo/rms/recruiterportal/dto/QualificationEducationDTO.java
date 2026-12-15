package com.sentrifugo.rms.recruiterportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One education line inside a qualification group (Plant_01 / Plant_08). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QualificationEducationDTO {
    private UUID educationQualificationId;
    private String educationQualificationName;

    /** Optional multi-select specializations for this education. */
    @Builder.Default
    private List<UUID> specializationIds = new ArrayList<>();

    @Builder.Default
    private List<String> specializationNames = new ArrayList<>();

    /** Optional multi-select certifications for this education row (not group-level). */
    @Builder.Default
    private List<UUID> certificationIds = new ArrayList<>();

    @Builder.Default
    private List<String> certificationNames = new ArrayList<>();
}
