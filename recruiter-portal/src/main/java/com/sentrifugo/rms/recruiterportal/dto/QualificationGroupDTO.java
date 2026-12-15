package com.sentrifugo.rms.recruiterportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * One alternative qualification path (Plant_01 / Plant_08).
 * Groups are OR — candidate must satisfy any one group.
 * Within a group, education rows are alternatives; each row has its own specializations + certifications.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QualificationGroupDTO {
    @Builder.Default
    private List<QualificationEducationDTO> educations = new ArrayList<>();
}
