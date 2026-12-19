package com.akylas.enforcedoze;

import androidx.annotation.Nullable;

/**
 * Immutable daily time window for custom Doze scheduling.
 *
 * @param startMinute minute of day [0, 1440) when the window begins
 * @param endMinute   minute of day [0, 1440) when the window ends
 */
public record CustomDozePeriod(int startMinute, int endMinute) {

    public boolean containsMinute(int minuteOfDay) {
        if (startMinute < endMinute) {
            return minuteOfDay >= startMinute && minuteOfDay < endMinute;
        }
        return minuteOfDay >= startMinute || minuteOfDay < endMinute;
    }

    @Nullable
    public static CustomDozePeriod parse(@Nullable String period) {
        if (period == null) {
            return null;
        }
        String[] parts = period.split("-");
        if (parts.length != 2) {
            return null;
        }
        int start = parseTime(parts[0].trim());
        int end = parseTime(parts[1].trim());
        if (start < 0 || end < 0 || start == end) {
            return null;
        }
        return new CustomDozePeriod(start, end);
    }

    private static int parseTime(String time) {
        String[] parts = time.split(":");
        if (parts.length != 2) {
            return -1;
        }
        try {
            int hour = Integer.parseInt(parts[0].trim());
            int minute = Integer.parseInt(parts[1].trim());
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                return -1;
            }
            return hour * 60 + minute;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
