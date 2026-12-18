package com.sentrifugo.rms.recruiterportal.screening;

import com.sentrifugo.rms.recruiterportal.dto.ScreeningRequirementsDTO;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Document type keys stored on screening document rows. */
public final class ScreeningDocKeys {

    public static final String OFFER_APPOINTMENT_LETTER = "OFFER_APPOINTMENT_LETTER";
    public static final String PAYSLIP = "PAYSLIP";
    public static final String FORM16_ANNUAL_INCOME = "FORM16_ANNUAL_INCOME";
    public static final String EXPERIENCE_LETTER_CURRENT = "EXPERIENCE_LETTER_CURRENT";
    public static final String PREVIOUS_COMPANY_EXPERIENCE = "PREVIOUS_COMPANY_EXPERIENCE";
    public static final String EDU_TENTH = "EDU_TENTH";
    public static final String EDU_INTERMEDIATE = "EDU_INTERMEDIATE";
    public static final String EDU_DIPLOMA = "EDU_DIPLOMA";
    public static final String EDU_GRADUATION = "EDU_GRADUATION";
    public static final String EDU_POST_GRADUATION = "EDU_POST_GRADUATION";

    /** Display order for recruiter viewer / lists. */
    private static final Map<String, Integer> ORDER = Map.ofEntries(
            Map.entry(OFFER_APPOINTMENT_LETTER, 10),
            Map.entry(PAYSLIP, 20),
            Map.entry(FORM16_ANNUAL_INCOME, 30),
            Map.entry(EXPERIENCE_LETTER_CURRENT, 40),
            Map.entry(PREVIOUS_COMPANY_EXPERIENCE, 50),
            Map.entry(EDU_TENTH, 60),
            Map.entry(EDU_INTERMEDIATE, 70),
            Map.entry(EDU_DIPLOMA, 75),
            Map.entry(EDU_GRADUATION, 80),
            Map.entry(EDU_POST_GRADUATION, 90)
    );

    private ScreeningDocKeys() {}

    public static int order(String docKey) {
        return ORDER.getOrDefault(docKey, 999);
    }

    public static String group(String docKey) {
        if (PREVIOUS_COMPANY_EXPERIENCE.equals(docKey)) {
            return "PREVIOUS";
        }
        if (docKey != null && docKey.startsWith("EDU_")) {
            return "EDUCATION";
        }
        return "EMPLOYMENT";
    }

    public static String label(String docKey, int slotIndex) {
        return switch (docKey) {
            case OFFER_APPOINTMENT_LETTER -> "Offer / Appointment letter";
            case PAYSLIP -> "Payslip — month " + Math.max(slotIndex, 1);
            case FORM16_ANNUAL_INCOME -> "Form 16 / Annual income certificate";
            case EXPERIENCE_LETTER_CURRENT -> "Experience letter (recent company)";
            case PREVIOUS_COMPANY_EXPERIENCE -> "Previous company experience letter " + (slotIndex + 1);
            case EDU_TENTH -> "10th certificate";
            case EDU_INTERMEDIATE -> "Intermediate certificate";
            case EDU_DIPLOMA -> "Diploma certificate";
            case EDU_GRADUATION -> "Graduation certificate";
            case EDU_POST_GRADUATION -> "Post graduation certificate";
            default -> docKey;
        };
    }

    /** Single-file keys (slot 0) that must be present when required. Payslips and previous letters are separate. */
    public static List<String> requiredSingleKeys(ScreeningRequirementsDTO req, boolean stillEmployed) {
        List<String> keys = new ArrayList<>();
        if (req == null) {
            return keys;
        }
        ScreeningRequirementsDTO.Employment emp = employment(req);
        ScreeningRequirementsDTO.Education edu = education(req);
        if (emp.isOfferAppointmentLetter()) {
            keys.add(OFFER_APPOINTMENT_LETTER);
        }
        if (emp.isForm16OrAnnualIncome()) {
            keys.add(FORM16_ANNUAL_INCOME);
        }
        if (emp.isExperienceLetterIfRelieved() && !stillEmployed) {
            keys.add(EXPERIENCE_LETTER_CURRENT);
        }
        if (edu.isTenth()) {
            keys.add(EDU_TENTH);
        }
        if (edu.isIntermediate()) {
            keys.add(EDU_INTERMEDIATE);
        }
        if (edu.isDiploma()) {
            keys.add(EDU_DIPLOMA);
        }
        if (edu.isGraduation()) {
            keys.add(EDU_GRADUATION);
        }
        if (edu.isPostGraduation()) {
            keys.add(EDU_POST_GRADUATION);
        }
        return keys;
    }

    /** Whether a key (any slot) is allowed under the current checklist. */
    public static boolean isKeyRequired(ScreeningRequirementsDTO req, String docKey, boolean stillEmployed) {
        ScreeningRequirementsDTO.Employment emp = employment(req);
        if (PAYSLIP.equals(docKey)) {
            return emp.isPayslipsLast3Months();
        }
        if (PREVIOUS_COMPANY_EXPERIENCE.equals(docKey)) {
            return emp.isPreviousCompanyExperienceLetters();
        }
        return requiredSingleKeys(req, stillEmployed).contains(docKey);
    }

    public static ScreeningRequirementsDTO.Employment employment(ScreeningRequirementsDTO req) {
        return req != null && req.getEmployment() != null ? req.getEmployment() : new ScreeningRequirementsDTO.Employment();
    }

    public static ScreeningRequirementsDTO.Education education(ScreeningRequirementsDTO req) {
        return req != null && req.getEducation() != null ? req.getEducation() : new ScreeningRequirementsDTO.Education();
    }

    public static boolean hasAny(ScreeningRequirementsDTO req) {
        if (req == null) {
            return false;
        }
        ScreeningRequirementsDTO.Employment emp = employment(req);
        ScreeningRequirementsDTO.Education edu = education(req);
        return emp.isOfferAppointmentLetter() || emp.isPayslipsLast3Months() || emp.isForm16OrAnnualIncome()
                || emp.isExperienceLetterIfRelieved() || emp.isPreviousCompanyExperienceLetters()
                || edu.isTenth() || edu.isIntermediate() || edu.isDiploma()
                || edu.isGraduation() || edu.isPostGraduation();
    }

    public static ScreeningRequirementsDTO defaultsForPosition(Integer minExperienceYears) {
        boolean needsExp = minExperienceYears != null && minExperienceYears > 0;
        return ScreeningRequirementsDTO.builder()
                .employment(ScreeningRequirementsDTO.Employment.builder()
                        .offerAppointmentLetter(needsExp)
                        .payslipsLast3Months(needsExp)
                        .form16OrAnnualIncome(needsExp)
                        .experienceLetterIfRelieved(needsExp)
                        .previousCompanyExperienceLetters(needsExp)
                        .build())
                .education(ScreeningRequirementsDTO.Education.builder()
                        .tenth(true)
                        .intermediate(true)
                        .diploma(false)
                        .graduation(true)
                        .postGraduation(false)
                        .build())
                .build();
    }
}
