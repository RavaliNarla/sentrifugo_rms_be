package com.sentrifugo.rms.common.util;

/**
 * HRMS business-unit addresses are joined for RMS as
 * {@code line, area, city, state - zip} (no country).
 */
public final class AddressFormat {

    private AddressFormat() {
    }

    /**
     * RMS display/storage shape: drop trailing country, and use
     * {@code state - pincode} instead of {@code state, pincode}.
     */
    public static String normalize(String address) {
        return withHyphenBeforePostal(withoutTrailingCountry(address));
    }

    /**
     * Drop a trailing {@code , Country} when the segment before it looks like a
     * postal code (contains a digit). Leaves addresses without that pattern unchanged.
     */
    public static String withoutTrailingCountry(String address) {
        if (address == null) {
            return null;
        }
        String s = address.trim();
        if (s.isEmpty()) {
            return s;
        }
        int lastComma = s.lastIndexOf(',');
        if (lastComma <= 0) {
            return s;
        }
        String last = s.substring(lastComma + 1).trim();
        if (last.isEmpty() || hasDigit(last)) {
            return s;
        }
        String before = s.substring(0, lastComma).trim();
        int prevComma = before.lastIndexOf(',');
        String prev = (prevComma >= 0 ? before.substring(prevComma + 1) : before).trim();
        // Prev may be "508204" or "Telangana - 508204" after a prior normalize.
        if (!hasDigit(prev)) {
            return s;
        }
        return before;
    }

    /** {@code …, 508204} → {@code … - 508204} when the last comma-segment is a postal code. */
    public static String withHyphenBeforePostal(String address) {
        if (address == null) {
            return null;
        }
        String s = address.trim();
        if (s.isEmpty()) {
            return s;
        }
        return s.replaceFirst(",\\s*(\\d[\\d\\s-]*)\\s*$", " - $1");
    }

    private static boolean hasDigit(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isDigit(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
