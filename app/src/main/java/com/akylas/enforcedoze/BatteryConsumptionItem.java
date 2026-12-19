package com.akylas.enforcedoze;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Immutable parsed entry from the legacy CSV Doze battery consumption log.
 */
public record BatteryConsumptionItem(
        long timestampMs,
        float batteryLevel,
        @NonNull String eventType,
        @NonNull String raw) {

    @Nullable
    public static BatteryConsumptionItem parse(@Nullable String rawEntry) {
        if (rawEntry == null || rawEntry.isEmpty()) {
            return null;
        }
        String[] parts = rawEntry.split(",");
        if (parts.length < 3) {
            return null;
        }
        try {
            long timestamp = Long.parseLong(parts[0].trim());
            float level = Float.parseFloat(parts[1].trim());
            String type = parts[2].trim();
            return new BatteryConsumptionItem(timestamp, level, type, rawEntry);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}