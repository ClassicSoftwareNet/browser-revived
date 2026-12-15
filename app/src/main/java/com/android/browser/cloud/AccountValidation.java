package com.android.browser.cloud;

import java.util.Calendar;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * Client-side 13+ age gate and display_name validation.
 * Runs strictly BEFORE any Supabase network call so underage data is never transmitted.
 */
public final class AccountValidation {
    // Trimmed, 1-30 chars, only A-Z, a-z, space, _, -, .
    private static final Pattern DISPLAY_NAME_ALLOWED = Pattern.compile("^[A-Za-z _.-]{1,30}$");
    private static final Pattern CONTAINS_LETTER = Pattern.compile(".*[A-Za-z].*");

    private AccountValidation() {}

    public static boolean isAtLeast13(int birthYear, int birthMonth) {
        return isAtLeast13(birthYear, birthMonth, 1);
    }

    public static boolean isAtLeast13(int birthYear, int birthMonth, int birthDay) {
        if (birthMonth < 1 || birthMonth > 12 || birthYear < 1900 || birthDay < 1 || birthDay > 31) {
            return false;
        }
        // Verify day is valid for the given year & month (e.g. reject Feb 30 / Apr 31)
        Calendar check = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        check.setLenient(false);
        try {
            check.set(birthYear, birthMonth - 1, birthDay, 0, 0, 0);
            check.getTimeInMillis();
        } catch (Exception e) {
            return false;
        }

        Calendar now = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        int curYear = now.get(Calendar.YEAR);
        int curMonth = now.get(Calendar.MONTH) + 1;
        int curDay = now.get(Calendar.DAY_OF_MONTH);
        if (birthYear > curYear) {
            return false;
        }
        int age = curYear - birthYear;
        if (age > 13) return true;
        if (age < 13) return false;
        if (curMonth > birthMonth) return true;
        if (curMonth < birthMonth) return false;
        return curDay >= birthDay;
    }

    /**
     * Returns the trimmed valid display_name, or null if invalid.
     */
    public static String validateDisplayName(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 30) return null;
        if (!DISPLAY_NAME_ALLOWED.matcher(trimmed).matches()) return null;
        if (!CONTAINS_LETTER.matcher(trimmed).matches()) return null;
        return trimmed;
    }

    public static boolean isValidEmail(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        int at = s.indexOf('@');
        int dot = s.lastIndexOf('.');
        return at > 0 && dot > at + 1 && dot < s.length() - 1 && !s.contains(" ");
    }
}
