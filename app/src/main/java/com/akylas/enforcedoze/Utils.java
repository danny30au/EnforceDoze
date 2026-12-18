package com.akylas.enforcedoze;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Resources;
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

import androidx.browser.customtabs.CustomTabColorSchemeParams;
import androidx.browser.customtabs.CustomTabsIntent;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static android.content.Context.BATTERY_SERVICE;
import static androidx.preference.PreferenceManager.getDefaultSharedPreferences;

public class Utils {

    private static final int DISABLED_NOTIFICATION_ID = 9876;
    private static final String CHANNEL_DISABLED = "CHANNEL_DISABLED";
    public static final String ACTION_CUSTOM_DOZE_PERIOD_BOUNDARY = "com.akylas.enforcedoze.ACTION_CUSTOM_DOZE_PERIOD_BOUNDARY";
    private static final int CUSTOM_DOZE_PERIOD_REQUEST_CODE = 9012;

    static boolean disableLogcat = false;
    static Context applicationContext;

    static {
        init();
    }

    private static void init() {
        applicationContext = MyApplication.getAppContext();
        if (applicationContext != null) {
            LocalEvents.register(LocalEvents.ACTION_RELOAD_SETTINGS, intent -> reloadSettings());
            disableLogcat = getDefaultSharedPreferences(applicationContext).getBoolean("disableLogcat", false);
        }
    }

    public static void startForceDozeService(Context context) {
        if (isMyServiceRunning(ForceDozeService.class, context)) {
            logToLogcat("EnforceDoze", "ForceDozeService already running");
            return;
        }

        Intent serviceIntent = new Intent(context, ForceDozeService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AlarmManager mgr = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = PendingIntent.getForegroundService(
                    context,
                    0,
                    serviceIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            if (mgr != null && mgr.canScheduleExactAlarms()) {
                mgr.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 200, pi);
            } else {
                ContextCompat.startForegroundService(context, serviceIntent);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(context, serviceIntent);
        } else {
            context.startService(serviceIntent);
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

        int now = getCurrentMinuteOfDay();
        for (String period : customDozePeriods) {
            int[] parsedPeriod = parseCustomDozePeriod(period);
            if (parsedPeriod == null) {
                continue;
            }

            int start = parsedPeriod[0];
            int end = parsedPeriod[1];
            if (start < end && now >= start && now < end) {
                return true;
            } else if (start > end && (now >= start || now < end)) {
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
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getStringSet("customDozePeriods", new LinkedHashSet<>());
    }

    private static long getMillisUntilNextCustomDozePeriodBoundary(Context context) {
        Calendar now = Calendar.getInstance();
        long nowMillis = now.getTimeInMillis();
        long nextBoundaryMillis = Long.MAX_VALUE;

        for (String period : getCustomDozePeriods(context)) {
            int[] parsedPeriod = parseCustomDozePeriod(period);
            if (parsedPeriod == null) {
                continue;
            }
            nextBoundaryMillis = Math.min(nextBoundaryMillis, getNextBoundaryMillis(now, parsedPeriod[0]));
            nextBoundaryMillis = Math.min(nextBoundaryMillis, getNextBoundaryMillis(now, parsedPeriod[1]));
        }

        if (nextBoundaryMillis == Long.MAX_VALUE) {
            return -1;
        }
        return Math.max(1000, nextBoundaryMillis - nowMillis);
    }

    private static long getNextBoundaryMillis(Calendar now, int minuteOfDay) {
        Calendar boundary = (Calendar) now.clone();
        boundary.set(Calendar.HOUR_OF_DAY, minuteOfDay / 60);
        boundary.set(Calendar.MINUTE, minuteOfDay % 60);
        boundary.set(Calendar.SECOND, 0);
        boundary.set(Calendar.MILLISECOND, 0);
        if (!boundary.after(now)) {
            boundary.add(Calendar.DAY_OF_YEAR, 1);
        }
        return boundary.getTimeInMillis();
    }

    private static int getCurrentMinuteOfDay() {
        Calendar calendar = Calendar.getInstance();
        return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
    }

    private static int[] parseCustomDozePeriod(String period) {
        if (period == null) {
            return null;
        }
        String[] parts = period.split("-");
        if (parts.length != 2) {
            return null;
        }
        int start = parseCustomDozeTime(parts[0]);
        int end = parseCustomDozeTime(parts[1]);
        if (start < 0 || end < 0 || start == end) {
            return null;
        }
        return new int[]{start, end};
    }

    private static int parseCustomDozeTime(String time) {
        String[] parts = time.split(":");
        if (parts.length != 2) {
            return -1;
        }
        try {
            int hour = Integer.parseInt(parts[0]);
            int minute = Integer.parseInt(parts[1]);
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                return -1;
            }
            return hour * 60 + minute;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static boolean isMyServiceRunning(Class<?> serviceClass, Context context) {
        if (ForceDozeService.class.equals(serviceClass)) {
            return ForceDozeService.isRunning();
        }
        return false;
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
                    || plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS;
        }
        return false;
    }

    public static String getDateCurrentTimeZone(long timestamp) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(timestamp);
        SimpleDateFormat dateFormat = new SimpleDateFormat("dd MMMM yyyy HH:mm:ss", Locale.getDefault());
        return dateFormat.format(cal.getTime());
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
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N;
    }

    public static int diffInMins(long start, long end) {
        return (int) ((end - start) / 1000) / 60;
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
            return tm.getDataState() != TelephonyManager.DATA_DISCONNECTED;
        }
        return false;
    }

    public static boolean isWiFiEnabled(Context context) {
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        return wifi != null && wifi.isWifiEnabled();
    }

    public static boolean isBatterSaverEnabled(ContentResolver contentResolver) {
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
        return Settings.Secure.getInt(contentResolver,
                Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_OFF) != Settings.Secure.LOCATION_MODE_OFF;
    }

    public static boolean isHotspotEnabled(Context context) {
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifi == null) {
            return false;
        }
        try {
            Method method = wifi.getClass().getDeclaredMethod("getWifiApState");
            method.setAccessible(true);
            Integer actualState = (Integer) method.invoke(wifi);
            return actualState != null && (actualState == 12 || actualState == 13);
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            return false;
        }
    }

    public static boolean isLockscreenTimeoutValueTooHigh(ContentResolver contentResolver) {
        return Settings.Secure.getInt(contentResolver, "lock_screen_lock_after_timeout", 5000) >= 5000;
    }

    public static float getLockscreenTimeoutValue(ContentResolver contentResolver) {
        return ((Settings.Secure.getInt(contentResolver, "lock_screen_lock_after_timeout", 5000) / 1000f) / 60f);
    }

    public static boolean doesSettingExist(String settingName) {
        String[] updatableSettings = {
                "ignoreIfHotspot", "turnOffDataInDoze", "turnOffWiFiInDoze", "ignoreLockscreenTimeout",
                "dozeEnterDelay", "useAutoRotateAndBrightnessFix", "enableSensors", "disableWhenCharging",
                "showPersistentNotif", "useNonRootSensorWorkaround"
        };
        return Arrays.asList(updatableSettings).contains(settingName);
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

    public static boolean isScreenOn(Context context) {
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isInteractive();
    }

    public static boolean isDeviceLocked(Context context) {
        KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isKeyguardLocked();
    }

    public static void reloadSettings() {
        if (applicationContext != null) {
            disableLogcat = getDefaultSharedPreferences(applicationContext).getBoolean("disableLogcat", false);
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
        if (!showDisabledNotification) {
            return;
        }

        NotificationManager notificationManager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager == null) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = notificationManager.getNotificationChannel(CHANNEL_DISABLED);
            if (channel == null) {
                CharSequence name = context.getString(R.string.notification_channel_disabled_name);
                String description = context.getString(R.string.notification_channel_disabled_description);
                channel = new NotificationChannel(CHANNEL_DISABLED, name, NotificationManager.IMPORTANCE_LOW);
                channel.setDescription(description);
                notificationManager.createNotificationChannel(channel);
            }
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                TileService.requestListeningState(
                        context,
                        new ComponentName(context, ForceDozeTileService.class));
            } catch (Exception e) {
                Log.e("Utils", "Failed to update tile state: " + e.getMessage());
            }
        }
    }

    public static boolean isShizukuMode(Context context) {
        return "shizuku".equals(PreferenceManager.getDefaultSharedPreferences(context)
                .getString("executionMode", "root"));
    }

    public static void grantPermissionsViaShizuku(Context context) {
        ShizukuHandler shizukuHandler = ShizukuHandler.getInstance(context);
        if (!isDumpPermissionGranted(context)) {
            logToLogcat("Utils", "Granting android.permission.DUMP to com.akylas.enforcedoze via Shizuku");
            shizukuHandler.executeCommand("pm grant com.akylas.enforcedoze android.permission.DUMP",
                    (commandCode, exitCode, stdout, stderr) -> {
                        if (exitCode == 0) {
                            logToLogcat("Utils", "DUMP permission granted successfully");
                        } else {
                            Log.e("Utils", "Failed to grant DUMP permission");
                        }
                    }, true);
        }
        if (!isReadPhoneStatePermissionGranted(context)) {
            logToLogcat("Utils", "Granting android.permission.READ_PHONE_STATE to com.akylas.enforcedoze via Shizuku");
            shizukuHandler.executeCommand("pm grant com.akylas.enforcedoze android.permission.READ_PHONE_STATE",
                    (commandCode, exitCode, stdout, stderr) -> {
                        if (exitCode == 0) {
                            logToLogcat("Utils", "READ_PHONE_STATE permission granted successfully");
                        } else {
                            Log.e("Utils", "Failed to grant READ_PHONE_STATE permission");
                        }
                    }, true);
        }
        if (!isSecureSettingsPermissionGranted(context) && isDeviceRunningOnN()) {
            logToLogcat("Utils", "Granting android.permission.WRITE_SECURE_SETTINGS to com.akylas.enforcedoze via Shizuku");
            shizukuHandler.executeCommand("pm grant com.akylas.enforcedoze android.permission.WRITE_SECURE_SETTINGS",
                    (commandCode, exitCode, stdout, stderr) -> {
                        if (exitCode == 0) {
                            logToLogcat("Utils", "WRITE_SECURE_SETTINGS permission granted successfully");
                        } else {
                            Log.e("Utils", "Failed to grant WRITE_SECURE_SETTINGS permission");
                        }
                    }, true);
        }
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
            activity.startActivity(new Intent(Intent.ACTION_VIEW, uri));
        }
    }
}
