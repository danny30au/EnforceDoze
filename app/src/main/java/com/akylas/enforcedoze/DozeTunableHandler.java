package com.akylas.enforcedoze;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class DozeTunableHandler {

    private record TunableSpec(@NonNull String key, @NonNull String defaultValue, boolean isFloat) {
    }

    private static final List<TunableSpec> TUNABLE_SPECS = Collections.unmodifiableList(Arrays.asList(
            new TunableSpec(DozeTunableConstants.KEY_LIGHT_IDLE_AFTER_INACTIVE_TIMEOUT, "300000", false),
            new TunableSpec(DozeTunableConstants.KEY_LIGHT_PRE_IDLE_TIMEOUT, "600000", false),
            new TunableSpec(DozeTunableConstants.KEY_LIGHT_IDLE_TIMEOUT, "300000", false),
            new TunableSpec(DozeTunableConstants.KEY_LIGHT_IDLE_FACTOR, "2", true),
            new TunableSpec(DozeTunableConstants.KEY_LIGHT_MAX_IDLE_TIMEOUT, "900000", false),
            new TunableSpec(DozeTunableConstants.KEY_LIGHT_IDLE_MAINTENANCE_MIN_BUDGET, "60000", false),
            new TunableSpec(DozeTunableConstants.KEY_LIGHT_IDLE_MAINTENANCE_MAX_BUDGET, "300000", false),
            new TunableSpec(DozeTunableConstants.KEY_MIN_LIGHT_MAINTENANCE_TIME, "5000", false),
            new TunableSpec(DozeTunableConstants.KEY_MIN_DEEP_MAINTENANCE_TIME, "30000", false),
            new TunableSpec(DozeTunableConstants.KEY_INACTIVE_TIMEOUT, "1800000", false),
            new TunableSpec(DozeTunableConstants.KEY_SENSING_TIMEOUT, "240000", false),
            new TunableSpec(DozeTunableConstants.KEY_LOCATING_TIMEOUT, "30000", false),
            new TunableSpec(DozeTunableConstants.KEY_LOCATION_ACCURACY, "20", true),
            new TunableSpec(DozeTunableConstants.KEY_MOTION_INACTIVE_TIMEOUT, "600000", false),
            new TunableSpec(DozeTunableConstants.KEY_IDLE_AFTER_INACTIVE_TIMEOUT, "1800000", false),
            new TunableSpec(DozeTunableConstants.KEY_IDLE_PENDING_TIMEOUT, "300000", false),
            new TunableSpec(DozeTunableConstants.KEY_MAX_IDLE_PENDING_TIMEOUT, "600000", false),
            new TunableSpec(DozeTunableConstants.KEY_IDLE_PENDING_FACTOR, "2", true),
            new TunableSpec(DozeTunableConstants.KEY_IDLE_TIMEOUT, "3600000", false),
            new TunableSpec(DozeTunableConstants.KEY_MAX_IDLE_TIMEOUT, "21600000", false),
            new TunableSpec(DozeTunableConstants.KEY_IDLE_FACTOR, "2", true),
            new TunableSpec(DozeTunableConstants.KEY_MIN_TIME_TO_ALARM, "3600000", false),
            new TunableSpec(DozeTunableConstants.KEY_MAX_TEMP_APP_WHITELIST_DURATION, "300000", false),
            new TunableSpec(DozeTunableConstants.KEY_MMS_TEMP_APP_WHITELIST_DURATION, "60000", false),
            new TunableSpec(DozeTunableConstants.KEY_SMS_TEMP_APP_WHITELIST_DURATION, "20000", false),
            new TunableSpec(DozeTunableConstants.KEY_NOTIFICATION_WHITELIST_DURATION, "20000", false)
    ));

    private static volatile DozeTunableHandler singleInstance;

    private volatile Map<String, String> values = Collections.emptyMap();
    private volatile boolean loaded = false;

    public static DozeTunableHandler getInstance() {
        DozeTunableHandler local = singleInstance;
        if (local == null) {
            synchronized (DozeTunableHandler.class) {
                local = singleInstance;
                if (local == null) {
                    local = new DozeTunableHandler();
                    singleInstance = local;
                }
            }
        }
        if (!local.loaded) {
            local.reloadTunables();
        }
        return local;
    }

    public synchronized void loadTunables() {
        reloadTunables();
    }

    public synchronized void reloadTunables() {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(MyApplication.getAppContext());
        Map<String, String> next = new LinkedHashMap<>(TUNABLE_SPECS.size());
        for (TunableSpec spec : TUNABLE_SPECS) {
            String raw = preferences.getString(spec.key(), spec.defaultValue());
            if (spec.isFloat()) {
                float fallback = Float.parseFloat(spec.defaultValue());
                next.put(spec.key(), Float.toString(parseFloatOrDefault(raw, fallback)));
            } else {
                long fallback = Long.parseLong(spec.defaultValue());
                next.put(spec.key(), Long.toString(parseLongOrDefault(raw, fallback)));
            }
        }
        values = Collections.unmodifiableMap(next);
        loaded = true;
    }

    public static long parseLongOrDefault(@Nullable String raw, long defaultValue) {
        if (raw == null || raw.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            return parsed >= 0 ? parsed : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public static float parseFloatOrDefault(@Nullable String raw, float defaultValue) {
        if (raw == null || raw.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            float parsed = Float.parseFloat(raw.trim());
            return Float.isFinite(parsed) && parsed >= 0f ? parsed : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    @NonNull
    public String getTunableString() {
        Map<String, String> snapshot = values;
        StringBuilder sb = new StringBuilder(TUNABLE_SPECS.size() * 36);
        for (int i = 0; i < TUNABLE_SPECS.size(); i++) {
            TunableSpec spec = TUNABLE_SPECS.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append(spec.key()).append('=').append(snapshot.getOrDefault(spec.key(), spec.defaultValue()));
        }
        return sb.toString();
    }

    @NonNull
    public ArrayList<String> getCommandsList() {
        Map<String, String> snapshot = values;
        ArrayList<String> commands = new ArrayList<>(TUNABLE_SPECS.size());
        final String prefix = "device_config put device_idle ";
        for (TunableSpec spec : TUNABLE_SPECS) {
            commands.add(prefix + spec.key() + " " + snapshot.getOrDefault(spec.key(), spec.defaultValue()));
        }
        return commands;
    }

    private long getLong(String key, long fallback) {
        return parseLongOrDefault(values.get(key), fallback);
    }

    private float getFloat(String key, float fallback) {
        return parseFloatOrDefault(values.get(key), fallback);
    }

    public long getLightAfterInactiveTo() { return getLong(DozeTunableConstants.KEY_LIGHT_IDLE_AFTER_INACTIVE_TIMEOUT, 300000L); }
    public long getLightPreIdleTo() { return getLong(DozeTunableConstants.KEY_LIGHT_PRE_IDLE_TIMEOUT, 600000L); }
    public long getLightIdleTo() { return getLong(DozeTunableConstants.KEY_LIGHT_IDLE_TIMEOUT, 300000L); }
    public float getLightIdleFactor() { return getFloat(DozeTunableConstants.KEY_LIGHT_IDLE_FACTOR, 2f); }
    public long getLightMaxIdleTo() { return getLong(DozeTunableConstants.KEY_LIGHT_MAX_IDLE_TIMEOUT, 900000L); }
    public long getLightIdleMaintenanceMinBudget() { return getLong(DozeTunableConstants.KEY_LIGHT_IDLE_MAINTENANCE_MIN_BUDGET, 60000L); }
    public long getLightIdleMaintenanceMaxBudget() { return getLong(DozeTunableConstants.KEY_LIGHT_IDLE_MAINTENANCE_MAX_BUDGET, 300000L); }
    public long getMinLightMaintenanceTime() { return getLong(DozeTunableConstants.KEY_MIN_LIGHT_MAINTENANCE_TIME, 5000L); }
    public long getMinDeepMaintenanceTime() { return getLong(DozeTunableConstants.KEY_MIN_DEEP_MAINTENANCE_TIME, 30000L); }
    public long getInactiveTo() { return getLong(DozeTunableConstants.KEY_INACTIVE_TIMEOUT, 1800000L); }
    public long getSensingTo() { return getLong(DozeTunableConstants.KEY_SENSING_TIMEOUT, 240000L); }
    public long getLocationTo() { return getLong(DozeTunableConstants.KEY_LOCATING_TIMEOUT, 30000L); }
    public float getLocationAccuracy() { return getFloat(DozeTunableConstants.KEY_LOCATION_ACCURACY, 20f); }
    public long getMotionInactiveTo() { return getLong(DozeTunableConstants.KEY_MOTION_INACTIVE_TIMEOUT, 600000L); }
    public long getIdleAfterInactiveTo() { return getLong(DozeTunableConstants.KEY_IDLE_AFTER_INACTIVE_TIMEOUT, 1800000L); }
    public long getIdlePendingTo() { return getLong(DozeTunableConstants.KEY_IDLE_PENDING_TIMEOUT, 300000L); }
    public long getMaxIdlePendingTo() { return getLong(DozeTunableConstants.KEY_MAX_IDLE_PENDING_TIMEOUT, 600000L); }
    public float getIdlePendingFactor() { return getFloat(DozeTunableConstants.KEY_IDLE_PENDING_FACTOR, 2f); }
    public long getIdleTo() { return getLong(DozeTunableConstants.KEY_IDLE_TIMEOUT, 3600000L); }
    public long getMaxIdleTo() { return getLong(DozeTunableConstants.KEY_MAX_IDLE_TIMEOUT, 21600000L); }
    public float getIdleFactor() { return getFloat(DozeTunableConstants.KEY_IDLE_FACTOR, 2f); }
    public long getMinTimeToAlarm() { return getLong(DozeTunableConstants.KEY_MIN_TIME_TO_ALARM, 3600000L); }
    public long getMaxTempAppWhitelistDuration() { return getLong(DozeTunableConstants.KEY_MAX_TEMP_APP_WHITELIST_DURATION, 300000L); }
    public long getMmsTempAppWhitelistDuration() { return getLong(DozeTunableConstants.KEY_MMS_TEMP_APP_WHITELIST_DURATION, 60000L); }
    public long getSmsTempAppWhitelistDuration() { return getLong(DozeTunableConstants.KEY_SMS_TEMP_APP_WHITELIST_DURATION, 20000L); }
    public long getNotificationWhitelistDuration() { return getLong(DozeTunableConstants.KEY_NOTIFICATION_WHITELIST_DURATION, 20000L); }
}
