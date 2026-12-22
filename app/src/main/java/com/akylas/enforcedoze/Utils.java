package com.akylas.enforcedoze;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.telephony.TelephonyManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.browser.customtabs.CustomTabColorSchemeParams;
import androidx.browser.customtabs.CustomTabsIntent;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static android.content.Context.BATTERY_SERVICE;
import static androidx.preference.PreferenceManager.getDefaultSharedPreferences;

public class Utils {

    private static final int DISABLED_NOTIFICATION_ID = 9876;
    private static final String CHANNEL_DISABLED = "CHANNEL_DISABLED";
    public static final String ACTION_CUSTOM_DOZE_PERIOD_BOUNDARY = "com.akylas.enforcedoze.ACTION_CUSTOM_DOZE_PERIOD_BOUNDARY";
    private static final int CUSTOM_DOZE_PERIOD_REQUEST_CODE = 9012;

    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$");

    private static final Set<String> UPDATABLE_SETTINGS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "ignoreIfHotspot",
            "turnOffDataInDoze",
            "turnOffWiFiInDoze",
            "ignoreLockscreenTimeout",
            "dozeEnterDelay",
            "autoRotateAndBrightnessFix",
            "disableMotionSensors",
            "disableWhenCharging",
            "showPersistentNotif",
            "useNonRootSensorWorkaround"
    )));

    private static final Map<String, String> LEGACY_SETTING_ALIASES;

    static {
        Map<String, String> aliases = new HashMap<>();
        aliases.put("enableSensors", "disableMotionSensors");
        aliases.put("useAutoRotateAndBrightnessFix", "autoRotateAndBrightnessFix");
        LEGACY_SETTING_ALIASES = Collections.unmodifiableMap(aliases);
    }

    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("dd MMMM yyyy HH:mm:ss", Locale.getDefault());

    private static volatile Method wifiApStateMethod;
    private static volatile boolean wifiApStateMethodResolved = false;

    static volatile boolean disableLogcat = false;
    static volatile Context applicationContext;

    private Utils() {
    }

    public static void init(@NonNull Context context) {
        applicationContext = context.getApplicationContext();
        LocalEvents.register(LocalEvents.ACTION_RELOAD_SETTINGS, intent -> reloadSettings());
        disableLogcat = getDefaultSharedPreferences(applicationContext).getBoolean("disableLogcat", false);
    }

    public static boolean isValidPackageName(@Nullable String packageName) {
        return packageName != null
                && packageName.length() <= 255
                && PACKAGE_NAME_PATTERN.matcher(packageName).matches();
    }

    public static void startForceDozeService(Context context) {
        if (isMyServiceRunning(ForceDozeService.class, context)) {
            logToLogcat("EnforceDoze", "ForceDozeService already running");
            return;
        }

        Intent serviceIntent = new Intent(context, ForceDozeService.class);
        try {
            ContextCompat.startForegroundService(context, serviceIntent);
        } catch (IllegalStateException e) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AlarmManager mgr = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
                if (mgr != null && mgr.canScheduleExactAlarms()) {
                    PendingIntent pi = PendingIntent.getForegroundService(
                            context,
                            0,
                            serviceIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    mgr.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 200, pi);
                } else {
                    Log.e("Utils", "Unable to start ForceDozeService from background: " + e.getMessage());
                }
            } else {
                Log.e("Utils", "Unable to start ForceDozeService: " + e.getMessage());
            }
        }

        hideDisabledNotification(context);
        updateTileState(context);
    }

    public static void stopForceDozeService(Context context) {
        if (isMyServiceRunning(ForceDozeService.class, context)) {
            context.stopService(new Intent(context, ForceDozeService.class));
        }

        showDisabledNotification(context);
        updateTileState(context);
    }

    public static void applyForceDozeSchedule(Context context) {
        scheduleNextCustomDozePeriodBoundary(context);
        boolean shouldRunService = isInsideCustomDozePeriod(context);

        if (shouldRunService) {
            updateSettingBool(context, "serviceEnabled", true);
            startForceDozeService(context);
        } else {
            updateSettingBool(context, "serviceEnabled", false);
            stopForceDozeService(context);
        }
    }

    public static void scheduleNextCustomDozePeriodBoundary(Context context) {
        cancelCustomDozePeriodAlarm(context);
        if (!hasCustomDozePeriods(context)) {
            return;
        }

        long delay = getMillisUntilNextCustomDozePeriodBoundary(context);
        if (delay < 0) {
            return;
        }

        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            return;
        }
        PendingIntent pendingIntent = getCustomDozePeriodPendingIntent(context);
        long triggerAtMillis = System.currentTimeMillis() + delay;
        try {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent);
        } catch (SecurityException e) {
            logToLogcat("EnforceDoze", "Exact custom period alarm not allowed, using inexact alarm");
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent);
        }
    }

    public static void cancelCustomDozePeriodAlarm(Context context) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager != null) {
            alarmManager.cancel(getCustomDozePeriodPendingIntent(context));
        }
    }

    public static boolean hasCustomDozePeriods(Context context) {
        return !getCustomDozePeriods(context).isEmpty();
    }

    public static boolean isInsideCustomDozePeriod(Context context) {
        Set<String> customDozePeriods = getCustomDozePeriods(context);
        if (customDozePeriods.isEmpty()) {
            return true;
        }

        LocalTime nowTime = LocalTime.now();
        int nowMinute = nowTime.getHour() * 60 + nowTime.getMinute();
        for (String period : customDozePeriods) {
            CustomDozePeriod parsed = CustomDozePeriod.parse(period);
            if (parsed != null && parsed.containsMinute(nowMinute)) {
                return true;
            }
        }
        return false;
    }

    private static PendingIntent getCustomDozePeriodPendingIntent(Context context) {
        Intent intent = new Intent(context, CustomDozePeriodReceiver.class);
        intent.setAction(ACTION_CUSTOM_DOZE_PERIOD_BOUNDARY);
        return PendingIntent.getBroadcast(
                context,
                CUSTOM_DOZE_PERIOD_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static Set<String> getCustomDozePeriods(Context context) {
        Set<String> stored = PreferenceManager.getDefaultSharedPreferences(context)
                .getStringSet("customDozePeriods", null);
        return stored != null ? new LinkedHashSet<>(stored) : new LinkedHashSet<>();
    }

    private static long getMillisUntilNextCustomDozePeriodBoundary(Context context) {
        ZonedDateTime now = ZonedDateTime.now();
        long nowMillis = now.toInstant().toEpochMilli();
        long nextBoundaryMillis = Long.MAX_VALUE;

        for (String period : getCustomDozePeriods(context)) {
            CustomDozePeriod parsed = CustomDozePeriod.parse(period);
            if (parsed == null) {
                continue;
            }
            nextBoundaryMillis = Math.min(nextBoundaryMillis, getNextBoundaryMillis(now, parsed.startMinute()));
            nextBoundaryMillis = Math.min(nextBoundaryMillis, getNextBoundaryMillis(now, parsed.endMinute()));
        }

        if (nextBoundaryMillis == Long.MAX_VALUE) {
            return -1;
        }
        return Math.max(1000L, nextBoundaryMillis - nowMillis);
    }

    private static long getNextBoundaryMillis(ZonedDateTime now, int minuteOfDay) {
        ZonedDateTime boundary = now.withHour(minuteOfDay / 60)
                .withMinute(minuteOfDay % 60)
                .withSecond(0)
                .withNano(0);
        if (!boundary.isAfter(now)) {
            boundary = boundary.plusDays(1);
        }
        return boundary.toInstant().toEpochMilli();
    }

    public static boolean isMyServiceRunning(Class<?> serviceClass, Context context) {
        return ForceDozeService.class.equals(serviceClass) && ForceDozeService.isRunning();
    }

    public static boolean isWriteSettingsPermissionGranted(Context context) {
        return Settings.System.canWrite(context);
    }

    public static boolean isDumpPermissionGranted(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isPostNotificationPermissionGranted(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isReadPhoneStatePermissionGranted(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressWarnings("deprecation")
    public static boolean isUsageStatsPermissionGranted(Context context) {
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) {
            return false;
        }
        int mode;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), context.getPackageName());
        } else {
            mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), context.getPackageName());
        }

        if (mode == AppOpsManager.MODE_DEFAULT) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED;
        }
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    public static boolean isReadLogsPermissionGranted(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isSecureSettingsPermissionGranted(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isConnectedToCharger(Context context) {
        Intent intent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent != null) {
            int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1);
            return plugged == BatteryManager.BATTERY_PLUGGED_AC
                    || plugged == BatteryManager.BATTERY_PLUGGED_USB
                    || plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && plugged == BatteryManager.BATTERY_PLUGGED_DOCK);
        }
        return false;
    }

    public static String getDateCurrentTimeZone(long timestamp) {
        return DATE_TIME_FORMATTER
                .withLocale(Locale.getDefault())
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(timestamp));
    }

    public static int getBatteryLevel(Context context) {
        BatteryManager bm = (BatteryManager) context.getSystemService(BATTERY_SERVICE);
        return bm != null ? bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) : 0;
    }

    public static boolean checkForAutoPowerModesFlag() {
        int id = Resources.getSystem().getIdentifier("config_enableAutoPowerModes", "bool", "android");
        return id != 0 && Resources.getSystem().getBoolean(id);
    }

    public static boolean isDeviceRunningOnN() {
        return true;
    }

    public static int diffInMins(long start, long end) {
        return (int) TimeUnit.MILLISECONDS.toMinutes(end - start);
    }

    public static String timeSpentString(long start, long end) {
        long diff = end - start;

        if (diff < 0) {
            throw new IllegalArgumentException("Duration must be greater than zero!");
        }

        long days = TimeUnit.MILLISECONDS.toDays(diff);
        diff -= TimeUnit.DAYS.toMillis(days);
        long hours = TimeUnit.MILLISECONDS.toHours(diff);
        diff -= TimeUnit.HOURS.toMillis(hours);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(diff);
        diff -= TimeUnit.MINUTES.toMillis(minutes);
        long seconds = TimeUnit.MILLISECONDS.toSeconds(diff);

        return days + " days, " + hours + " hours, " + minutes + " minutes, " + seconds + " seconds";
    }

    public static void setAutoRotateEnabled(Context context, boolean enabled) {
        Settings.System.putInt(context.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, enabled ? 1 : 0);
    }

    public static boolean isAutoRotateEnabled(Context context) {
        return Settings.System.getInt(context.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
    }

    public static boolean isAutoBrightnessEnabled(Context context) {
        try {
            return Settings.System.getInt(context.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE)
                    == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        } catch (Settings.SettingNotFoundException e) {
            return false;
        }
    }

    public static void setAutoBrightnessEnabled(Context context, boolean enabled) {
        Settings.System.putInt(
                context.getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                enabled ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
    }

    public static boolean isUserInCommunicationCall(Context context) {
        AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        return manager != null && (manager.getMode() == AudioManager.MODE_IN_CALL
                || manager.getMode() == AudioManager.MODE_IN_COMMUNICATION);
    }

    @SuppressWarnings("deprecation")
    public static boolean isUserInCall(Context context) {
        if (isReadPhoneStatePermissionGranted(context)) {
            TelephonyManager manager = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (manager == null) {
                return false;
            }
            int state = manager.getCallState();
            return state == TelephonyManager.CALL_STATE_OFFHOOK || state == TelephonyManager.CALL_STATE_RINGING;
        }
        return false;
    }

    public static boolean isMobileDataEnabled(Context context) {
        TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm != null && tm.getSimState() == TelephonyManager.SIM_STATE_READY) {
            if (isReadPhoneStatePermissionGranted(context)) {
                try {
                    return tm.isDataEnabled();
                } catch (SecurityException ignored) {
                    // Fall back to global setting below
                }
            }
            return Settings.Global.getInt(context.getContentResolver(), "mobile_data", 0) != 0;
        }
        return false;
    }

    public static boolean isWiFiEnabled(Context context) {
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        return wifi != null && wifi.isWifiEnabled();
    }

    public static boolean isBatterySaverEnabled(ContentResolver contentResolver) {
        return Settings.Global.getInt(contentResolver, "low_power", 0) >= 1;
    }

    public static boolean isAirplaneEnabled(ContentResolver contentResolver) {
        return Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
    }

    public static boolean isBluetoothEnabled(ContentResolver contentResolver) {
        return Settings.Global.getInt(contentResolver, "bluetooth_on", 0) != 0;
    }

    @SuppressWarnings("deprecation")
    public static boolean isLocationEnabled(ContentResolver contentResolver) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && applicationContext != null) {
            LocationManager lm = (LocationManager) applicationContext.getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) {
                return lm.isLocationEnabled();
            }
        }
        return Settings.Secure.getInt(contentResolver,
                Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_OFF) != Settings.Secure.LOCATION_MODE_OFF;
    }

    public static boolean isHotspotEnabled(Context context) {
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifi == null) {
            return false;
        }
        try {
            Method method = wifiApStateMethod;
            if (!wifiApStateMethodResolved) {
                synchronized (Utils.class) {
                    if (!wifiApStateMethodResolved) {
                        wifiApStateMethodResolved = true;
                        Method m = wifi.getClass().getDeclaredMethod("getWifiApState");
                        m.setAccessible(true);
                        wifiApStateMethod = m;
                    }
                    method = wifiApStateMethod;
                }
            }
            if (method == null) {
                return false;
            }
            Integer actualState = (Integer) method.invoke(wifi);
            return actualState != null && (actualState == 12 || actualState == 13);
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException | SecurityException e) {
            return false;
        }
    }

    public static boolean isLockscreenTimeoutValueTooHigh(ContentResolver contentResolver) {
        return Settings.Secure.getInt(contentResolver, "lock_screen_lock_after_timeout", 5000) >= 5000;
    }

    public static float getLockscreenTimeoutValue(ContentResolver contentResolver) {
        return ((Settings.Secure.getInt(contentResolver, "lock_screen_lock_after_timeout", 5000) / 1000f) / 60f);
    }

    public static String resolveSettingKey(@Nullable String settingName) {
        if (settingName == null) {
            return null;
        }
        return LEGACY_SETTING_ALIASES.getOrDefault(settingName, settingName);
    }

    public static boolean doesSettingExist(@Nullable String settingName) {
        String resolved = resolveSettingKey(settingName);
        return resolved != null && UPDATABLE_SETTINGS.contains(resolved);
    }

    public static void updateSettingBool(Context context, String settingName, boolean settingValue) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(settingName, settingValue).apply();
    }

    public static void updateSettingInt(Context context, String settingName, int settingValue) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putInt(settingName, settingValue).apply();
    }

    public static boolean isSettingBool(String settingName) {
        return !"dozeEnterDelay".equals(settingName);
    }

    @Nullable
    public static Boolean parseStrictBoolean(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if ("true".equalsIgnoreCase(trimmed)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(trimmed)) {
            return Boolean.FALSE;
        }
        return null;
    }

    @Nullable
    public static Integer parseValidatedDelaySeconds(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            if (parsed < 0 || parsed > 1800) {
                return null;
            }
            return parsed;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static boolean isScreenOn(Context context) {
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isInteractive();
    }

    public static boolean isDeviceLocked(Context context) {
        KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isKeyguardLocked();
    }

    public static void reloadSettings() {
        Context ctx = applicationContext;
        if (ctx != null) {
            disableLogcat = getDefaultSharedPreferences(ctx).getBoolean("disableLogcat", false);
        }
    }

    public static void logToLogcat(String tag, String message) {
        if (!disableLogcat) {
            Log.i(tag, message);
        }
    }

    public static void showDisabledNotification(Context context) {
        boolean showDisabledNotification = PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("showDisabledNotification", false);
        if (!showDisabledNotification || !isPostNotificationPermissionGranted(context)) {
            return;
        }

        NotificationManager notificationManager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager == null) {
            return;
        }

        NotificationChannel channel = notificationManager.getNotificationChannel(CHANNEL_DISABLED);
        if (channel == null) {
            CharSequence name = context.getString(R.string.notification_channel_disabled_name);
            String description = context.getString(R.string.notification_channel_disabled_description);
            channel = new NotificationChannel(CHANNEL_DISABLED, name, NotificationManager.IMPORTANCE_LOW);
            channel.setDescription(description);
            notificationManager.createNotificationChannel(channel);
        }

        Intent enableIntent = new Intent(context, EnableForceDozeService.class);
        enableIntent.setAction("com.akylas.enforcedoze.ENABLE_FORCEDOZE");
        PendingIntent pendingIntent = PendingIntent.getBroadcast(
                context,
                0,
                enableIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder =
                new NotificationCompat.Builder(context, CHANNEL_DISABLED)
                        .setSmallIcon(R.drawable.ic_battery_health)
                        .setContentTitle(context.getString(R.string.enforcedoze_disabled_notif_title))
                        .setContentText(context.getString(R.string.enforcedoze_disabled_notif_text))
                        .setPriority(NotificationCompat.PRIORITY_LOW)
                        .setContentIntent(pendingIntent)
                        .setAutoCancel(true)
                        .setOngoing(false);

        notificationManager.notify(DISABLED_NOTIFICATION_ID, builder.build());
    }

    public static void hideDisabledNotification(Context context) {
        NotificationManager notificationManager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager != null) {
            notificationManager.cancel(DISABLED_NOTIFICATION_ID);
        }
    }

    public static void updateTileState(Context context) {
        try {
            TileService.requestListeningState(
                    context,
                    new ComponentName(context, ForceDozeTileService.class));
        } catch (Exception e) {
            Log.e("Utils", "Failed to update tile state: " + e.getMessage());
        }
    }

    public static boolean isShizukuMode(Context context) {
        return "shizuku".equals(PreferenceManager.getDefaultSharedPreferences(context)
                .getString("executionMode", "root"));
    }

    public static void grantPermissionsViaShizuku(Context context) {
        ShizukuHandler shizukuHandler = ShizukuHandler.getInstance(context);
        String packageName = context.getPackageName();
        List<String> commands = new ArrayList<>(3);
        if (!isDumpPermissionGranted(context)) {
            commands.add("pm grant " + packageName + " " + Manifest.permission.DUMP);
        }
        if (!isReadPhoneStatePermissionGranted(context)) {
            commands.add("pm grant " + packageName + " " + Manifest.permission.READ_PHONE_STATE);
        }
        if (!isSecureSettingsPermissionGranted(context)) {
            commands.add("pm grant " + packageName + " " + Manifest.permission.WRITE_SECURE_SETTINGS);
        }
        if (commands.isEmpty()) {
            return;
        }
        String batched = String.join("\n", commands);
        logToLogcat("Utils", "Granting " + commands.size() + " permission(s) to " + packageName + " via Shizuku");
        shizukuHandler.executeCommand(batched,
                (commandCode, exitCode, stdout, stderr) -> {
                    if (exitCode == 0) {
                        logToLogcat("Utils", "Shizuku permissions granted successfully");
                    } else {
                        Log.e("Utils", "Failed to grant permissions via Shizuku (exitCode=" + exitCode + ")");
                    }
                }, true);
    }

    public static void openUrl(Activity activity, String url) {
        Uri uri = Uri.parse(url);
        try {
            CustomTabColorSchemeParams colorParams = new CustomTabColorSchemeParams.Builder()
                    .setToolbarColor(ContextCompat.getColor(activity, R.color.colorPrimary))
                    .build();
            CustomTabsIntent customTabsIntent = new CustomTabsIntent.Builder()
                    .setDefaultColorSchemeParams(colorParams)
                    .setShowTitle(true)
                    .setExitAnimations(activity, android.R.anim.slide_in_left, android.R.anim.slide_out_right)
                    .build();
            customTabsIntent.launchUrl(activity, uri);
        } catch (Exception e) {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (ActivityNotFoundException ignored) {
                Log.e("Utils", "No app available to open URL: " + url);
            }
        }
    }
}
