package com.ticketbooking.common.util;

/**
 * Utility for redacting PII and sensitive credentials from application logs.
 */
public final class LogMaskingUtils {

    private LogMaskingUtils() {
    }

    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return "***";
        }
        int atIndex = email.indexOf('@');
        if (atIndex <= 0) {
            return "***";
        }
        String domain = email.substring(atIndex);
        return email.charAt(0) + "***" + domain;
    }
}
