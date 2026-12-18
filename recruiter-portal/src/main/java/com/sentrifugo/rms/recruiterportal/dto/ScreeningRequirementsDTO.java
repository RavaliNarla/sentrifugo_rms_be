package com.sentrifugo.rms.recruiterportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScreeningRequirementsDTO {

    @Builder.Default
    private Employment employment = new Employment();

    @Builder.Default
    private Education education = new Education();

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Employment {
        @Builder.Default
        private boolean offerAppointmentLetter = true;
        @Builder.Default
        private boolean payslipsLast3Months = true;
        @Builder.Default
        private boolean form16OrAnnualIncome = true;
        @Builder.Default
        private boolean experienceLetterIfRelieved = false;
        @Builder.Default
        private boolean previousCompanyExperienceLetters = false;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Education {
        @Builder.Default
        private boolean tenth = true;
        @Builder.Default
        private boolean intermediate = true;
        /** Alternative to Intermediate — the two are mutually exclusive. */
        @Builder.Default
        private boolean diploma = false;
        @Builder.Default
        private boolean graduation = true;
        @Builder.Default
        private boolean postGraduation = false;
    }
}
