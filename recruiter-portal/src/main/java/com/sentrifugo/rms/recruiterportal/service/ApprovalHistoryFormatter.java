package com.sentrifugo.rms.recruiterportal.service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Formats stored approval-history status enums into clear human-readable labels
 * without changing any DB enum values (U_09).
 *
 * Rows arrive newest-first (DESC); we inspect the immediately preceding chronological
 * row (index + 1) to distinguish 2-level (Corporate: L2 -> APPROVED/SENT) from
 * 3-level (Plant: L3 -> APPROVED/SENT) flows dynamically.
 */
public final class ApprovalHistoryFormatter {

    private ApprovalHistoryFormatter() {
    }

    public static <T> List<String> formatDesc(List<T> rowsDesc, Function<T, String> statusExtractor) {
        List<String> result = new ArrayList<>(rowsDesc.size());
        for (int i = 0; i < rowsDesc.size(); i++) {
            String current = statusExtractor.apply(rowsDesc.get(i));
            String previous = (i + 1 < rowsDesc.size()) ? statusExtractor.apply(rowsDesc.get(i + 1)) : null;
            result.add(format(current, previous));
        }
        return result;
    }

    static String format(String status, String previousStatus) {
        if (status == null || status.isBlank()) {
            return "-";
        }
        return switch (status) {
            case "L1_PENDING" -> "Sent for approval & PENDING at L1";
            case "L2_PENDING" -> "L1 APPROVED & PENDING at L2";
            case "L3_PENDING" -> "L2 APPROVED & PENDING at L3";
            case "APPROVED" -> finalApprovedLabel(previousStatus, "APPROVED");
            case "SENT" -> finalApprovedLabel(previousStatus, "OFFER SENT");
            case "L1_REJECTED" -> "L1 REJECTED";
            case "L2_REJECTED" -> "L2 REJECTED";
            case "L3_REJECTED" -> "L3 REJECTED";
            default -> status.replace('_', ' ');
        };
    }

    private static String finalApprovedLabel(String previousStatus, String outcome) {
        if ("L3_PENDING".equals(previousStatus)) {
            return "L3 APPROVED & " + outcome;
        }
        if ("L2_PENDING".equals(previousStatus)) {
            return "L2 APPROVED & " + outcome;
        }
        if ("L1_PENDING".equals(previousStatus)) {
            return "L1 APPROVED & " + outcome;
        }
        return outcome;
    }
}
