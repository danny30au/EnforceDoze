package com.akylas.enforcedoze;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import com.topjohnwu.superuser.Shell;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.Timer;
import java.util.TimerTask;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.akylas.enforcedoze.Utils.logToLogcat;

public class ForceDozeService extends Service {

    private static final String CHANNEL_STATS = "CHANNEL_STATS";
    private static final String CHANNEL_TIPS = "CHANNEL_TIPS";
    private static final String CHANNEL_SILENT = "CHANNEL_SILENT";
    private static final int PERSISTENT_NOTIF_ID = 1234;
    private static final String TAG = "ForceDozeService";
    private static final Pattern FOCUSED_APP_PATTERN = Pattern.compile("\\{[a-z0-9]+\\s[a-z0-9]+\\s(.*)\\/");

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    public static boolean isRunning() {
        return RUNNING.get();
    }

    boolean isSuAvailable = false;
    boolean isShizukuAvailable = false;
    ShizukuHandler shizukuHandler;
    boolean disableWhenCharging = true;
    boolean disableMotionSensors = true;
    boolean useAutoRotateAndBrightnessFix = false;
    boolean showPersistentNotif = false;
    boolean ignoreLockscreenTimeout = false;
    boolean waitForUnlock = false;
    boolean turnOffAllSensorsInDoze = false;
    boolean turnOffBiometricsInDoze = false;
    boolean turnOnBatterySaverInDoze = false;
    boolean turnOnAirplaneInDoze = false;
    boolean turnOffBluetoothInDoze = false;
    boolean turnOffGPSInDoze = false;
    boolean turnOffWiFiInDoze = false;
    boolean ignoreIfHotspot = false;
    boolean turnOffDataInDoze = false;
    boolean whitelistMusicAppNetwork = false;
    boolean whitelistCurrentApp = false;
    boolean wasBatterSaverOn = false;
    boolean wasWiFiTurnedOn = false;
    boolean wasMobileDataTurnedOn = false;
    boolean wasAirplaneOn = false;
    boolean wasBluetoothOn = false;
    boolean wasGPSOn = false;
    boolean wasHotSpotTurnedOn = false;
    boolean maintenance = false;
    boolean disableStats = false;
    boolean disableLogcat = false;
    int dozeEnterDelay = 0;
    Timer enterDozeTimer;
    Timer disableSensorsTimer;
    Timer enableSensorsTimer;
    DozeReceiver localDozeReceiver;
    NotificationCompat.Builder mStatsBuilder;
    PowerManager pm;
    PowerManager.WakeLock tempWakeLock;
    Set<String> dozeUsageData;
    Set<String> dozeNotificationBlocklist;
    Set<String> dozeAppBlocklist;
    String sensorWhitelistPackage = "";
    volatile String state = "";
    Long timeEnterDoze = 0L;
    Long timeExitDoze = 0L;
    String lastScreenOff = "Unknown";
    int lastDozeEnterBatteryLife = 0;
    int lastDozeExitBatteryLife = 0;
    String lastKnownState = "null";

    private final LocalEvents.Listener reloadSettingsListener = intent -> {
        log("User changed a setting, loading new settings into service");
        reloadSettings();
    };

    private final LocalEvents.Listener reloadNotificationBlocklistListener = intent -> {
        log("User modified Notification blocklist, loading new packages into service");
        reloadNotificationBlockList();
    };

    private final LocalEvents.Listener reloadAppsBlocklistListener = intent -> {
        log("User modified Doze app blocklist, loading new packages into service");
        reloadAppsBlockList();
    };

    private final LocalEvents.Listener ignoreBatteryResultListener = intent -> {
        boolean ignored = intent.getBooleanExtra(RequestIgnoreBatteryActivity.EXTRA_IGNORED, false);
        String packageName = getPackageName();
        if (!ignored && pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            log("Service still optimized after user prompt, showing notification...");
            Intent notificationIntent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            PendingIntent pi = PendingIntent.getActivity(getApplicationContext(), 0,
                    notificationIntent, PendingIntent.FLAG_IMMUTABLE);
            Notification n = new NotificationCompat.Builder(ForceDozeService.this, CHANNEL_TIPS)
                    .setContentTitle("EnforceDoze")
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(
                            "EnforceDoze needs to be added to the Doze whitelist in order to work reliably. Please open the battery optimisation view and select 'Don't optimize' for EnforceDoze."))
                    .setSmallIcon(R.drawable.ic_battery_health)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setContentIntent(pi)
                    .setOngoing(false)
                    .build();
            NotificationManager notificationManager =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (notificationManager != null) {
                notificationManager.notify(8765, n);
            }
        } else {
            log("User granted ignore battery optimizations for service.");
        }
    };

    private void log(String message) {
        logToLogcat(TAG, message);
    }

    public ForceDozeService() {
    }

    @Override
    public void onCreate() {
        super.onCreate();
        RUNNING.set(true);
        localDozeReceiver = new DozeReceiver();
        enterDozeTimer = new Timer();
        enableSensorsTimer = new Timer();
        disableSensorsTimer = new Timer();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            CharSequence statsName = getString(R.string.notification_channel_stats_name);
            String statsDescription = getString(R.string.notification_channel_stats_description);
            NotificationChannel statsChannel = new NotificationChannel(CHANNEL_STATS, statsName, NotificationManager.IMPORTANCE_MIN);
            statsChannel.setDescription(statsDescription);

            CharSequence tipsName = getString(R.string.notification_channel_tips_name);
            String tipsDescription = getString(R.string.notification_channel_tips_description);
            NotificationChannel tipsChannel = new NotificationChannel(CHANNEL_TIPS, tipsName, NotificationManager.IMPORTANCE_DEFAULT);
            tipsChannel.setDescription(tipsDescription);

            CharSequence silentName = getString(R.string.notification_channel_silent_name);
            String silentDescription = getString(R.string.notification_channel_silent_description);
            NotificationChannel silentChannel = new NotificationChannel(CHANNEL_SILENT, silentName, NotificationManager.IMPORTANCE_MIN);
            silentChannel.setDescription(silentDescription);
            silentChannel.setSound(null, null);
            silentChannel.setShowBadge(false);

            NotificationManager notificationManager = getSystemService(NotificationManager.class);
            if (notificationManager != null) {
                notificationManager.createNotificationChannel(statsChannel);
                notificationManager.createNotificationChannel(tipsChannel);
                notificationManager.createNotificationChannel(silentChannel);
            }
        }

        mStatsBuilder = new NotificationCompat.Builder(this, CHANNEL_STATS);
        pm = (PowerManager) getSystemService(POWER_SERVICE);
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        if (Utils.isDeviceRunningOnN()) {
            filter.addAction("android.os.action.LIGHT_DEVICE_IDLE_MODE_CHANGED");
        }

        LocalEvents.register(LocalEvents.ACTION_RELOAD_SETTINGS, reloadSettingsListener);
        LocalEvents.register(LocalEvents.ACTION_RELOAD_NOTIFICATION_BLOCKLIST, reloadNotificationBlocklistListener);
        LocalEvents.register(LocalEvents.ACTION_RELOAD_APP_BLOCKLIST, reloadAppsBlocklistListener);
        LocalEvents.register(RequestIgnoreBatteryActivity.ACTION_IGNORE_RESULT, ignoreBatteryResultListener);
        ContextCompat.registerReceiver(this, localDozeReceiver, filter, ContextCompat.RECEIVER_EXPORTED);

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        turnOffDataInDoze = prefs.getBoolean("turnOffDataInDoze", false);
        ignoreIfHotspot = prefs.getBoolean("ignoreIfHotspot", true);
        turnOffWiFiInDoze = prefs.getBoolean("turnOffWiFiInDoze", false);
        turnOffAllSensorsInDoze = prefs.getBoolean("turnOffAllSensorsInDoze", false);
        turnOffBiometricsInDoze = prefs.getBoolean("turnOffBiometricsInDoze", false);
        turnOnBatterySaverInDoze = prefs.getBoolean("turnOnBatterySaverInDoze", false);
        turnOnAirplaneInDoze = prefs.getBoolean("turnOnAirplaneInDoze", false);
        turnOffBluetoothInDoze = prefs.getBoolean("turnOffBluetoothInDoze", false);
        turnOffGPSInDoze = prefs.getBoolean("turnOffGPSInDoze", false);
        whitelistMusicAppNetwork = prefs.getBoolean("whitelistMusicAppNetwork", false);
        whitelistCurrentApp = prefs.getBoolean("whitelistCurrentApp", false);
        ignoreLockscreenTimeout = prefs.getBoolean("ignoreLockscreenTimeout", true);
        waitForUnlock = prefs.getBoolean("waitForUnlock", false);
        dozeEnterDelay = prefs.getInt("dozeEnterDelay", 0);
        useAutoRotateAndBrightnessFix = prefs.getBoolean("autoRotateAndBrightnessFix", false);
        sensorWhitelistPackage = prefs.getString("sensorWhitelistPackage", "");
        disableMotionSensors = prefs.getBoolean("disableMotionSensors", true);
        disableStats = prefs.getBoolean("disableStats", false);
        disableLogcat = prefs.getBoolean("disableLogcat", false);
        disableWhenCharging = prefs.getBoolean("disableWhenCharging", true);
        isSuAvailable = prefs.getBoolean("isSuAvailable", false);
        showPersistentNotif = prefs.getBoolean("showPersistentNotif", false);
        dozeUsageData = new LinkedHashSet<>(prefs.getStringSet("dozeUsageDataAdvanced", new LinkedHashSet<>()));
        dozeNotificationBlocklist = new LinkedHashSet<>(prefs.getStringSet("notificationBlockList", new LinkedHashSet<>()));
        dozeAppBlocklist = new LinkedHashSet<>(prefs.getStringSet("dozeAppBlockList", new LinkedHashSet<>()));

        shizukuHandler = ShizukuHandler.getInstance(getApplicationContext());
        boolean useShizuku = Utils.isShizukuMode(getApplicationContext());
        isShizukuAvailable = false;
        if (useShizuku) {
            shizukuHandler.checkShizukuAvailability();
            shizukuHandler.setOnAvailibilityChangeListener(value -> isShizukuAvailable = value);
            isShizukuAvailable = shizukuHandler.isShizukuAvailable();
            log("Shizuku mode enabled, available: " + isShizukuAvailable);
        }

        if (!Utils.isDumpPermissionGranted(getApplicationContext())) {
            if (isShizukuAvailable) {
                grantDumpPermissionViaShizuku();
            } else if (isSuAvailable) {
                grantDumpPermission();
            }
        }

        if (Utils.isDeviceRunningOnN() && !Utils.isSecureSettingsPermissionGranted(getApplicationContext())) {
            if (isShizukuAvailable) {
                grantSecureSettingsPermissionViaShizuku();
            } else if (isSuAvailable) {
                grantSecureSettingsPermission();
            }
        }

        if (!Utils.isReadPhoneStatePermissionGranted(getApplicationContext())) {
            if (isShizukuAvailable) {
                grantReadPhoneStatePermissionViaShizuku();
            } else if (isSuAvailable) {
                grantReadPhoneStatePermission();
            }
        }

        if (useShizuku && isShizukuAvailable) {
            shizukuHandler.executeCommand("whoami", (commandCode, exitCode, stdout, stderr) ->
                    log("Shizuku test command executed"), true);
        } else if (isSuAvailable) {
            executeCommandWithRoot("whoami");
        } else {
            executeCommand("whoami");
        }

        if (!dozeAppBlocklist.isEmpty()) {
            log("Re-enabling apps that are in the Doze app blocklist");
            for (String pkg : dozeAppBlocklist) {
                setPackageState(getApplicationContext(), pkg, true);
            }
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        throw new UnsupportedOperationException("Not yet implemented");
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        RUNNING.set(false);
        log("Stopping service and enabling sensors");
        try {
            unregisterReceiver(localDozeReceiver);
        } catch (IllegalArgumentException ignored) {
            // Receiver was not registered
        }
        LocalEvents.unregister(LocalEvents.ACTION_RELOAD_SETTINGS, reloadSettingsListener);
        LocalEvents.unregister(LocalEvents.ACTION_RELOAD_NOTIFICATION_BLOCKLIST, reloadNotificationBlocklistListener);
        LocalEvents.unregister(LocalEvents.ACTION_RELOAD_APP_BLOCKLIST, reloadAppsBlocklistListener);
        LocalEvents.unregister(RequestIgnoreBatteryActivity.ACTION_IGNORE_RESULT, ignoreBatteryResultListener);

        if (enterDozeTimer != null) {
            enterDozeTimer.cancel();
        }
        if (disableSensorsTimer != null) {
            disableSensorsTimer.cancel();
        }
        if (enableSensorsTimer != null) {
            enableSensorsTimer.cancel();
        }
        if (tempWakeLock != null && tempWakeLock.isHeld()) {
            tempWakeLock.release();
        }

        if (disableMotionSensors) {
            executeCommand("dumpsys sensorservice enable");
        }
        exitDoze(getDeviceIdleState());
        if (!PreferenceManager.getDefaultSharedPreferences(getApplicationContext()).getBoolean("serviceEnabled", false)) {
            Utils.showDisabledNotification(getApplicationContext());
        }
        Utils.updateTileState(getApplicationContext());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        super.onStartCommand(intent, flags, startId);
        log("Service has now started");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (showPersistentNotif) {
                showPersistentNotification();
            } else {
                showSilentNotification();
            }
        } else {
            if (showPersistentNotif) {
                showPersistentNotification();
            } else {
                hidePersistentNotification();
            }
        }
        addSelfToDozeWhitelist();
        enterDoze(this);
        lastKnownState = getDeviceIdleState();
        Utils.hideDisabledNotification(getApplicationContext());
        Utils.updateTileState(getApplicationContext());
        return START_STICKY;
    }

    public void reloadSettings() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        log("EnforceDoze settings reloaded ----------------------------------");
        dozeUsageData = new LinkedHashSet<>(prefs.getStringSet("dozeUsageDataAdvanced", new LinkedHashSet<>()));
        log("dozeUsageData: Total Entries -> " + dozeUsageData.size());
        turnOffDataInDoze = prefs.getBoolean("turnOffDataInDoze", false);
        log("turnOffDataInDoze: " + turnOffDataInDoze);
        ignoreIfHotspot = prefs.getBoolean("ignoreIfHotspot", true);
        log("ignoreIfHotspot: " + ignoreIfHotspot);
        turnOffWiFiInDoze = prefs.getBoolean("turnOffWiFiInDoze", false);
        log("turnOffWiFiInDoze: " + turnOffWiFiInDoze);
        turnOffAllSensorsInDoze = prefs.getBoolean("turnOffAllSensorsInDoze", false);
        log("turnOffAllSensorsInDoze: " + turnOffAllSensorsInDoze);
        turnOffBiometricsInDoze = prefs.getBoolean("turnOffBiometricsInDoze", false);
        log("turnOffBiometricsInDoze: " + turnOffBiometricsInDoze);
        turnOnBatterySaverInDoze = prefs.getBoolean("turnOnBatterySaverInDoze", false);
        log("turnOnBatterySaverInDoze: " + turnOnBatterySaverInDoze);
        turnOnAirplaneInDoze = prefs.getBoolean("turnOnAirplaneInDoze", false);
        log("turnOnAirplaneInDoze: " + turnOnAirplaneInDoze);
        turnOffBluetoothInDoze = prefs.getBoolean("turnOffBluetoothInDoze", false);
        log("turnOffBluetoothInDoze: " + turnOffBluetoothInDoze);
        turnOffGPSInDoze = prefs.getBoolean("turnOffGPSInDoze", false);
        log("turnOffGPSInDoze: " + turnOffGPSInDoze);
        whitelistMusicAppNetwork = prefs.getBoolean("whitelistMusicAppNetwork", false);
        log("whitelistMusicAppNetwork: " + whitelistMusicAppNetwork);
        whitelistCurrentApp = prefs.getBoolean("whitelistCurrentApp", false);
        log("whitelistCurrentApp: " + whitelistCurrentApp);
        ignoreLockscreenTimeout = prefs.getBoolean("ignoreLockscreenTimeout", true);
        log("ignoreLockscreenTimeout: " + ignoreLockscreenTimeout);
        waitForUnlock = prefs.getBoolean("waitForUnlock", false);
        log("waitForUnlock: " + waitForUnlock);
        dozeEnterDelay = prefs.getInt("dozeEnterDelay", 0);
        log("dozeEnterDelay: " + dozeEnterDelay);
        useAutoRotateAndBrightnessFix = prefs.getBoolean("autoRotateAndBrightnessFix", false);
        log("useAutoRotateAndBrightnessFix: " + useAutoRotateAndBrightnessFix);
        sensorWhitelistPackage = prefs.getString("sensorWhitelistPackage", "");
        log("sensorWhitelistPackage: " + sensorWhitelistPackage);
        disableMotionSensors = prefs.getBoolean("disableMotionSensors", true);
        log("disableMotionSensors: " + disableMotionSensors);
        disableStats = prefs.getBoolean("disableStats", false);
        log("disableStats: " + disableStats);
        disableLogcat = prefs.getBoolean("disableLogcat", false);
        log("disableLogcat: " + disableLogcat);
        disableWhenCharging = prefs.getBoolean("disableWhenCharging", true);
        log("disableWhenCharging: " + disableWhenCharging);
        showPersistentNotif = prefs.getBoolean("showPersistentNotif", false);
        log("showPersistentNotif: " + showPersistentNotif);
        log("EnforceDoze settings reloaded ----------------------------------");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (showPersistentNotif) {
                showPersistentNotification();
            } else {
                showSilentNotification();
            }
        } else {
            if (showPersistentNotif) {
                showPersistentNotification();
            } else {
                hidePersistentNotification();
            }
        }
    }

    public void reloadNotificationBlockList() {
        log("Notification blocklist reloaded ----------------------------------");
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        dozeNotificationBlocklist = new LinkedHashSet<>(prefs.getStringSet("notificationBlockList", new LinkedHashSet<>()));
        log("notificationBlockList: " + dozeNotificationBlocklist.size() + " items");
        log("Notification blocklist reloaded ----------------------------------");
    }

    public void reloadAppsBlockList() {
        log("Apps blocklist reloaded ----------------------------------");
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        dozeAppBlocklist = new LinkedHashSet<>(prefs.getStringSet("dozeAppBlockList", new LinkedHashSet<>()));
        log("dozeAppBlockList: " + dozeAppBlocklist.size() + " items");
        log("Apps blocklist reloaded ----------------------------------");
    }

    public void grantDumpPermission() {
        log("Granting android.permission.DUMP to com.akylas.enforcedoze");
        executeCommandWithRoot("pm grant com.akylas.enforcedoze android.permission.DUMP");
    }

    public void grantDumpPermissionViaShizuku() {
        log("Granting android.permission.DUMP to com.akylas.enforcedoze via Shizuku");
        shizukuHandler.executeCommand("pm grant com.akylas.enforcedoze android.permission.DUMP",
                (commandCode, exitCode, stdout, stderr) -> {
                    if (exitCode == 0) {
                        log("DUMP permission granted successfully");
                    }
                }, true);
    }

    public void grantSecureSettingsPermission() {
        log("Granting android.permission.WRITE_SECURE_SETTINGS to com.akylas.enforcedoze");
        executeCommandWithRoot("pm grant com.akylas.enforcedoze android.permission.WRITE_SECURE_SETTINGS");
    }

    public void grantSecureSettingsPermissionViaShizuku() {
        log("Granting android.permission.WRITE_SECURE_SETTINGS to com.akylas.enforcedoze via Shizuku");
        shizukuHandler.executeCommand("pm grant com.akylas.enforcedoze android.permission.WRITE_SECURE_SETTINGS",
                (commandCode, exitCode, stdout, stderr) -> {
                    if (exitCode == 0) {
                        log("WRITE_SECURE_SETTINGS permission granted successfully");
                    }
                }, true);
    }

    public void grantReadPhoneStatePermission() {
        log("Granting android.permission.READ_PHONE_STATE to com.akylas.enforcedoze");
        executeCommandWithRoot("pm grant com.akylas.enforcedoze android.permission.READ_PHONE_STATE");
    }

    public void grantReadPhoneStatePermissionViaShizuku() {
        log("Granting android.permission.READ_PHONE_STATE to com.akylas.enforcedoze via Shizuku");
        shizukuHandler.executeCommand("pm grant com.akylas.enforcedoze android.permission.READ_PHONE_STATE",
                (commandCode, exitCode, stdout, stderr) -> {
                    if (exitCode == 0) {
                        log("READ_PHONE_STATE permission granted successfully");
                    }
                }, true);
    }

    public void addSelfToDozeWhitelist() {
        log("Checking self-whitelist capability....");
        log("Nougat: " + Utils.isDeviceRunningOnN());
        log("SU available: " + isSuAvailable);
        String packageName = getPackageName();
        if (pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            if (!Utils.isDeviceRunningOnN()) {
                log("Adding service to Doze whitelist for stability");
                executeCommand("dumpsys deviceidle whitelist +com.akylas.enforcedoze");
            } else if (isSuAvailable || isShizukuAvailable) {
                log("Adding service to Doze whitelist for stability");
                executeCommandWithRoot("dumpsys deviceidle whitelist +com.akylas.enforcedoze");
            } else {
                log("Requesting user to disable battery optimizations via system dialog...");
                try {
                    Intent reqActivity = new Intent(this, RequestIgnoreBatteryActivity.class);
                    reqActivity.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(reqActivity);
                } catch (Exception e) {
                    log("Failed to launch RequestIgnoreBatteryActivity: " + e.getMessage());
                    Intent notificationIntent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                    PendingIntent intent = PendingIntent.getActivity(getApplicationContext(), 0,
                            notificationIntent, PendingIntent.FLAG_IMMUTABLE);
                    Notification n = new NotificationCompat.Builder(this, CHANNEL_TIPS)
                            .setContentTitle("EnforceDoze")
                            .setStyle(new NotificationCompat.BigTextStyle().bigText(
                                    "EnforceDoze needs to be added to the Doze whitelist in order to work reliably. Please click on this notification to open the battery optimisation view, click on 'EnforceDoze' and select 'Don't Optimize'"))
                            .setSmallIcon(R.drawable.ic_battery_health)
                            .setPriority(NotificationCompat.PRIORITY_HIGH)
                            .setContentIntent(intent)
                            .setOngoing(false)
                            .build();
                    NotificationManager notificationManager =
                            (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                    if (notificationManager != null) {
                        notificationManager.notify(8765, n);
                    }
                }
            }
        } else {
            log("Service already in Doze whitelist for stability");
        }
    }

    public void applyDoze() {
        if (Utils.isDeviceRunningOnN()) {
            if (isSuAvailable || isShizukuAvailable) {
                executeCommandWithRoot("dumpsys deviceidle force-idle deep");
            } else {
                DozeTunableHandler handler = DozeTunableHandler.getInstance();
                log("Unrooted device, putting custom values in device_idle_constants...");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ArrayList<String> commands = handler.getCommandsList();
                    for (String cmd : commands) {
                        executeCommand(cmd);
                    }
                } else {
                    Settings.Global.putString(getContentResolver(), "device_idle_constants", handler.getTunableString());
                }
            }
        } else {
            executeCommand("dumpsys deviceidle force-idle");
        }
    }

    public void leaveDoze() {
        if (Utils.isDeviceRunningOnN()) {
            if (isSuAvailable || isShizukuAvailable) {
                executeCommandWithRoot("dumpsys deviceidle unforce");
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    executeCommand("device_config reset trusted_defaults device_idle");
                    executeCommand("dumpsys deviceidle step");
                } else {
                    Settings.Global.putString(getContentResolver(), "device_idle_constants", null);
                }
            }
        } else {
            executeCommand("dumpsys deviceidle step");
        }
    }

    public void enterDoze(Context context) {
        if (!Utils.isInsideCustomDozePeriod(context)) {
            log("Outside custom Doze periods, skip entering Doze");
            return;
        }
        if (!getDeviceIdleState().equals("IDLE") || !lastKnownState.equals("IDLE")) {
            if (!Utils.isScreenOn(context)) {
                lastKnownState = "IDLE";
                if (tempWakeLock != null && tempWakeLock.isHeld()) {
                    log("Releasing ForceDozeTempWakelock");
                    tempWakeLock.release();
                }
                if (!dozeAppBlocklist.isEmpty()) {
                    log("Disabling apps that are in the Doze app blocklist");
                    if (whitelistCurrentApp) {
                        if (isSuAvailable || isShizukuAvailable) {
                            try {
                                getFocusedApps(packageNames -> {
                                    for (String pkg : dozeAppBlocklist) {
                                        if (!packageNames.contains(pkg)) {
                                            setPackageState(context, pkg, false);
                                        }
                                    }
                                });
                            } catch (Exception e) {
                                log("Failed to query focused apps: " + e.getMessage());
                            }
                        } else {
                            String currentlyFocused = getNonRootFocusedPackageName();
                            for (String pkg : dozeAppBlocklist) {
                                if (!pkg.equals(currentlyFocused)) {
                                    setPackageState(context, pkg, false);
                                }
                            }
                        }
                    } else {
                        for (String pkg : dozeAppBlocklist) {
                            setPackageState(context, pkg, false);
                        }
                    }
                }

                if (!dozeNotificationBlocklist.isEmpty()) {
                    log("Disabling notifications for apps in the Notification blocklist");
                    for (String pkg : dozeNotificationBlocklist) {
                        if (!dozeAppBlocklist.contains(pkg)) {
                            setNotificationEnabledForPackage(pkg, false);
                        }
                    }
                }
                timeEnterDoze = System.currentTimeMillis();
                if (Utils.isConnectedToCharger(getApplicationContext())) {
                    lastDozeEnterBatteryLife = 0;
                } else {
                    lastDozeEnterBatteryLife = Utils.getBatteryLevel(getApplicationContext());
                }
                log("Entering Doze");
                applyDoze();
                lastScreenOff = Utils.getDateCurrentTimeZone(System.currentTimeMillis());

                if (!disableStats) {
                    dozeUsageData.add(System.currentTimeMillis()
                            + ","
                            + (Utils.isConnectedToCharger(getApplicationContext()) ? 0.0f : (float) Utils.getBatteryLevel(getApplicationContext()))
                            + ",ENTER");
                    saveDozeDataStats();
                }

                if (disableMotionSensors) {
                    disableSensorsTimer = new Timer();
                    disableSensorsTimer.schedule(new TimerTask() {
                        @Override
                        public void run() {
                            log("Disabling motion sensors");
                            if (sensorWhitelistPackage.isEmpty()) {
                                executeCommand("dumpsys sensorservice restrict");
                            } else {
                                log("Package " + sensorWhitelistPackage + " is whitelisted from sensorservice");
                                executeCommand("dumpsys sensorservice restrict " + sensorWhitelistPackage);
                            }
                        }
                    }, 2000);
                } else {
                    log("Not disabling motion sensors because disableMotionSensors=false");
                }
                enterDozeHandleNetwork(context);
            } else {
                log("Screen is on, skip entering Doze");
            }
        } else {
            log("enterDoze() received but skipping because device is already Dozing");
        }
    }

    private void reEnableBlockedAppsAndNotifications() {
        if (!dozeAppBlocklist.isEmpty()) {
            log("Re-enabling apps that are in the Doze app blocklist");
            for (String pkg : dozeAppBlocklist) {
                setPackageState(getApplicationContext(), pkg, true);
            }
        }

        if (!dozeNotificationBlocklist.isEmpty()) {
            log("Re-enabling notifications for apps in the Notification blocklist");
            for (String pkg : dozeNotificationBlocklist) {
                if (!dozeAppBlocklist.contains(pkg)) {
                    setNotificationEnabledForPackage(pkg, true);
                }
            }
        }
    }

    public void exitDoze(String newDeviceIdleState) {
        timeExitDoze = System.currentTimeMillis();
        if (Utils.isConnectedToCharger(getApplicationContext())) {
            lastDozeExitBatteryLife = 0;
        } else {
            lastDozeExitBatteryLife = Utils.getBatteryLevel(getApplicationContext());
        }
        lastKnownState = "ACTIVE";
        leaveDoze();

        log("exitDoze current Doze state: " + newDeviceIdleState);

        if (!disableStats) {
            dozeUsageData.add(System.currentTimeMillis()
                    + ","
                    + (Utils.isConnectedToCharger(getApplicationContext()) ? 0.0f : (float) Utils.getBatteryLevel(getApplicationContext()))
                    + ",EXIT");
            saveDozeDataStats();
        }

        reEnableBlockedAppsAndNotifications();

        if (disableMotionSensors) {
            enableSensorsTimer = new Timer();
            enableSensorsTimer.schedule(new TimerTask() {
                @Override
                public void run() {
                    log("Re-enabling motion sensors");
                    executeCommand("dumpsys sensorservice enable");
                    autoRotateBrightnessFix();
                }
            }, 2000);
        }

        if (showPersistentNotif) {
            Timer updateNotif = new Timer();
            updateNotif.schedule(new TimerTask() {
                @Override
                public void run() {
                    updatePersistentNotification(
                            lastScreenOff,
                            Utils.diffInMins(timeEnterDoze, timeExitDoze),
                            lastDozeEnterBatteryLife - lastDozeExitBatteryLife);
                }
            }, 2000);
        }
    }

    public void executeCommand(@NonNull final String command) {
        executeCommand(command, null, false);
    }

    public void executeCommand(
            @NonNull final String command,
            @Nullable ShellHelper.ResultCallback onResult,
            boolean printOutput) {
        ShellHelper.runNonRootAsync(getApplicationContext(), command, (exitCode, stdout, stderr) -> {
            if (onResult != null) {
                onResult.onResult(exitCode, stdout, stderr);
            }
            if (printOutput) {
                printShellOutput(stdout);
                printShellOutput(stderr);
            }
        });
    }

    public interface OnGetFocusedApp {
        void onGetFocusedApps(HashSet<String> result);
    }

    public HashSet<String> parseFocusedApps(String services) {
        if (services != null && !services.isEmpty()) {
            return new HashSet<>(Arrays.asList(services.split("\\r?\\n")));
        }
        return new HashSet<>();
    }

    @Nullable
    public String getNonRootFocusedPackageName() {
        UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        if (usm == null) {
            return null;
        }
        long time = System.currentTimeMillis();
        List<UsageStats> appList = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, time - 10000, time);
        if (appList != null && !appList.isEmpty()) {
            SortedMap<Long, UsageStats> mySortedMap = new TreeMap<>();
            for (UsageStats usageStats : appList) {
                mySortedMap.put(usageStats.getLastTimeUsed(), usageStats);
            }
            if (!mySortedMap.isEmpty()) {
                return Objects.requireNonNull(mySortedMap.get(mySortedMap.lastKey())).getPackageName();
            }
        }
        return null;
    }

    public void getFocusedApps(OnGetFocusedApp callback) {
        executeCommandWithRoot("dumpsys activity activities | grep -E 'CurrentFocus|ResumedActivity|FocusedApp'",
                (exitCode, stdout, stderr) -> {
                    String result = "";
                    if (exitCode == 0 && !stdout.isEmpty()) {
                        Matcher m = FOCUSED_APP_PATTERN.matcher(stdout.get(0));
                        if (m.find()) {
                            result = m.group(1);
                        }
                    }
                    callback.onGetFocusedApps(parseFocusedApps(result));
                });
    }

    public void executeCommandWithRoot(@NonNull final String command) {
        executeCommandWithRoot(command, null);
    }

    public void executeCommandWithRoot(
            @NonNull final String command,
            @Nullable ShellHelper.ResultCallback onResult) {
        ShellHelper.runRootAsync(getApplicationContext(), command, (exitCode, stdout, stderr) -> {
            if (onResult != null) {
                onResult.onResult(exitCode, stdout, stderr);
            }
            printShellOutput(stdout);
            printShellOutput(stderr);
        });
    }

    public void printShellOutput(@Nullable List<String> output) {
        if (disableLogcat || output == null || output.isEmpty()) {
            return;
        }
        for (String s : output) {
            log(s);
        }
    }

    public void saveDozeDataStats() {
        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        sharedPreferences.edit()
                .putStringSet("dozeUsageDataAdvanced", new LinkedHashSet<>(dozeUsageData))
                .apply();
    }

    public void autoRotateBrightnessFix() {
        if (useAutoRotateAndBrightnessFix && Utils.isWriteSettingsPermissionGranted(getApplicationContext())) {
            log("Executing auto-rotate fix by doing a toggle");
            boolean initialAutoRotate = Utils.isAutoRotateEnabled(getApplicationContext());
            Utils.setAutoRotateEnabled(getApplicationContext(), !initialAutoRotate);
            sleepQuietly(100);
            Utils.setAutoRotateEnabled(getApplicationContext(), initialAutoRotate);
            sleepQuietly(100);
            log("Executing auto-brightness fix by doing a toggle");
            boolean initialAutoBrightness = Utils.isAutoBrightnessEnabled(getApplicationContext());
            Utils.setAutoBrightnessEnabled(getApplicationContext(), !initialAutoBrightness);
            sleepQuietly(100);
            Utils.setAutoBrightnessEnabled(getApplicationContext(), initialAutoBrightness);
        }
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void startForegroundCompat(@NonNull Notification notification) {
        int foregroundServiceType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                : 0;
        ServiceCompat.startForeground(this, PERSISTENT_NOTIF_ID, notification, foregroundServiceType);
    }

    public void showPersistentNotification() {
        Context context = getApplicationContext();
        Intent notificationIntent = new Intent(context, MainActivity.class);
        notificationIntent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent intent = PendingIntent.getActivity(context, 0,
                notificationIntent, PendingIntent.FLAG_IMMUTABLE);
        Notification n = mStatsBuilder
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(getString(R.string.stats_no_data)))
                .setSmallIcon(R.drawable.ic_battery_health)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setContentIntent(intent)
                .setOngoing(true)
                .build();
        startForegroundCompat(n);
    }

    public void updatePersistentNotification(String lastScreenOff, int timeSpentDozing, int batteryUsage) {
        Intent notificationIntent = new Intent(getApplicationContext(), MainActivity.class);
        notificationIntent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent intent = PendingIntent.getActivity(getApplicationContext(), 0,
                notificationIntent, PendingIntent.FLAG_IMMUTABLE);
        Notification n = mStatsBuilder
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(getString(R.string.stats_long_text, lastScreenOff, timeSpentDozing, batteryUsage))
                        .setSummaryText(getString(R.string.stats_summary_text, batteryUsage)))
                .setShowWhen(false)
                .setSmallIcon(R.drawable.ic_battery_health)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setContentIntent(intent)
                .setOngoing(true)
                .build();
        startForegroundCompat(n);
    }

    public void hidePersistentNotification() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
    }

    public void showSilentNotification() {
        Intent notificationIntent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
        notificationIntent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        notificationIntent.putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_SILENT);
        notificationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        PendingIntent intent = PendingIntent.getActivity(getApplicationContext(), 0,
                notificationIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification n = new NotificationCompat.Builder(this, CHANNEL_SILENT)
                .setSmallIcon(R.drawable.ic_battery_health)
                .setContentTitle(getString(R.string.silent_notification_title))
                .setContentText(getString(R.string.silent_notification_text))
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setContentIntent(intent)
                .setOngoing(true)
                .setSilent(true)
                .setShowWhen(false)
                .build();

        startForegroundCompat(n);
    }

    @SuppressLint("MissingPermission")
    public void setMobileNetwork(Context context, int targetState) {
        if (!Utils.isReadPhoneStatePermissionGranted(context)) {
            grantReadPhoneStatePermission();
        }
        try {
            String transactionCode = getTransactionCode(context);
            SubscriptionManager subscriptionManager =
                    (SubscriptionManager) context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            if (subscriptionManager == null || TextUtils.isEmpty(transactionCode)) {
                return;
            }
            List<SubscriptionInfo> activeList = subscriptionManager.getActiveSubscriptionInfoList();
            if (activeList == null) {
                return;
            }
            for (SubscriptionInfo info : activeList) {
                String command = "service call phone " + transactionCode
                        + " i32 " + info.getSubscriptionId()
                        + " i32 " + targetState;
                executeCommandWithRoot(command);
            }
        } catch (Exception e) {
            log("Failed to toggle mobile data: " + e.getMessage());
        }
    }

    private static String getTransactionCode(Context context) {
        try {
            final TelephonyManager telephonyManager = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (telephonyManager == null) {
                return null;
            }
            final Class<?> telephonyClass = Class.forName(telephonyManager.getClass().getName());
            final Method telephonyMethod = telephonyClass.getDeclaredMethod("getITelephony");
            telephonyMethod.setAccessible(true);
            final Object telephonyStub = telephonyMethod.invoke(telephonyManager);
            if (telephonyStub == null) {
                return null;
            }
            final Class<?> telephonyStubClass = Class.forName(telephonyStub.getClass().getName());
            final Class<?> parentClass = telephonyStubClass.getDeclaringClass();
            if (parentClass == null) {
                return null;
            }
            final Field field = parentClass.getDeclaredField("TRANSACTION_setDataEnabled");
            field.setAccessible(true);
            return String.valueOf(field.getInt(null));
        } catch (Exception e) {
            Log.e(TAG, "Failed to read TRANSACTION_setDataEnabled", e);
            return null;
        }
    }

    public void setNotificationEnabledForPackage(String packageName, boolean enabled) {
        int command = 0;
        try {
            @SuppressLint("PrivateApi") Field field = Class.forName("android.app.INotificationManager")
                    .getDeclaredClasses()[0]
                    .getDeclaredField("TRANSACTION_setNotificationsEnabledForPackage");
            field.setAccessible(true);
            command = field.getInt(null);
        } catch (ClassNotFoundException | NoSuchFieldException | IllegalAccessException e) {
            log(e.toString());
        }

        List<PackageInfo> packageInfos = getPackageManager().getInstalledPackages(PackageManager.GET_META_DATA);
        for (PackageInfo p : packageInfos) {
            if (p.packageName.equals(packageName) && p.applicationInfo != null) {
                log((enabled ? "Turning on " : "Turning off ") + "notifications for " + packageName);
                String exec = String.format(
                        Locale.US,
                        "service call notification %d s16 %s i32 %d i32 %d",
                        command,
                        packageName,
                        p.applicationInfo.uid,
                        enabled ? 1 : 0);
                executeCommandWithRoot(exec);
            }
        }
    }

    public void setPackageState(Context context, String packageName, boolean enabled) {
        log((enabled ? "Enabling " : "Disabling ") + packageName);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            executeCommandWithRoot("pm " + (enabled ? "unsuspend " : "suspend ") + packageName);
        } else {
            executeCommandWithRoot("pm " + (enabled ? "enable " : "disable ") + packageName);
        }
    }

    private String parseDeviceIdleState(@Nullable List<String> output) {
        if (output != null && !output.isEmpty()) {
            String outputString = TextUtils.join(", ", output);
            if (outputString.contains("mState=ACTIVE")) {
                return "ACTIVE";
            } else if (outputString.contains("mState=INACTIVE")) {
                return "INACTIVE";
            } else if (outputString.contains("mState=IDLE_PENDING")) {
                return "IDLE_PENDING";
            } else if (outputString.contains("mState=SENSING")) {
                return "SENSING";
            } else if (outputString.contains("mState=LOCATING")) {
                return "LOCATING";
            } else if (outputString.contains("mState=IDLE_MAINTENANCE")) {
                return "IDLE_MAINTENANCE";
            } else if (outputString.contains("mState=IDLE")) {
                return "IDLE";
            } else if (outputString.contains("mState=PRE_IDLE")) {
                return "PRE_IDLE";
            } else if (outputString.contains("mState=WAITING_FOR_NETWORK")) {
                return "WAITING_FOR_NETWORK";
            } else if (outputString.contains("mState=OVERRIDE")) {
                return "OVERRIDE";
            }
        }
        return (pm != null && pm.isDeviceIdleMode()) ? "IDLE" : "ACTIVE";
    }

    public String getDeviceIdleState() {
        log("Fetching Device Idle state...");
        if (Utils.isDeviceRunningOnN()) {
            if (isSuAvailable || isShizukuAvailable) {
                executeCommandWithRoot("dumpsys deviceidle", (exitCode, stdout, stderr) ->
                        state = parseDeviceIdleState(stdout));
                if (state.isEmpty()) {
                    state = (pm != null && pm.isDeviceIdleMode()) ? "IDLE" : "ACTIVE";
                }
            } else {
                state = (pm != null && pm.isDeviceIdleMode()) ? "IDLE" : "ACTIVE";
            }
        } else {
            Shell.Result result = ShellHelper.runRootSync("dumpsys deviceidle");
            state = parseDeviceIdleState(result.getOut());
        }
        return state;
    }

    public void disableMobileData() {
        executeCommandWithRoot("svc data disable", (exitCode, stdout, stderr) ->
                log("disableMobileData: " + Utils.isMobileDataEnabled(getApplicationContext())));
    }

    public void enableMobileData() {
        executeCommandWithRoot("svc data enable", (exitCode, stdout, stderr) ->
                log("enableMobileData: " + Utils.isMobileDataEnabled(getApplicationContext())));
    }

    @SuppressWarnings("deprecation")
    public void disableWiFi() {
        if (isSuAvailable || isShizukuAvailable) {
            executeCommandWithRoot("svc wifi disable", (exitCode, stdout, stderr) ->
                    log("disableWiFi: " + Utils.isWiFiEnabled(getApplicationContext())));
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                wifi.setWifiEnabled(false);
            }
            boolean stillEnabled = Utils.isWiFiEnabled(getApplicationContext());
            log("disableWiFi: " + stillEnabled);
            if (stillEnabled) {
                Log.e(TAG, "disableWiFi failed, wifi still active");
            }
        }
    }

    public void setAllSensorsState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        int transactionCode = 4;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            transactionCode = 9;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            transactionCode = 8;
        }
        executeCommandWithRoot("service call sensor_privacy " + transactionCode + " i32 " + (enabled ? 0 : 1));
    }

    public void setBiometricsSensorState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        if (!Utils.isSecureSettingsPermissionGranted(context)) {
            grantSecureSettingsPermission();
        }
        executeCommandWithRoot("settings put secure biometric_keyguard_enabled " + (enabled ? 1 : 0));
    }

    public void setBatterSaverState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        executeCommandWithRoot("settings put global low_power " + (enabled ? 1 : 0));
    }

    public void setAirplaneState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        executeCommandWithRoot("settings put global airplane_mode_on " + (enabled ? 1 : 0));
        executeCommandWithRoot("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state " + (enabled ? "true" : "false"));
    }

    public void setBluetoothState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        if (enabled) {
            executeCommandWithRoot("svc bluetooth enable", (exitCode, stdout, stderr) ->
                    log("enableBluetooth: " + Utils.isBluetoothEnabled(getContentResolver())));
        } else {
            executeCommandWithRoot("svc bluetooth disable", (exitCode, stdout, stderr) ->
                    log("disableBluetooth: " + Utils.isBluetoothEnabled(getContentResolver())));
        }
    }

    @SuppressWarnings("deprecation")
    public void setGPSState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        int locationMode = enabled ? Settings.Secure.LOCATION_MODE_HIGH_ACCURACY : Settings.Secure.LOCATION_MODE_OFF;
        executeCommandWithRoot("settings put secure location_mode " + locationMode);
    }

    @SuppressWarnings("deprecation")
    public void enableWiFi() {
        if (isSuAvailable || isShizukuAvailable) {
            executeCommandWithRoot("svc wifi enable", (exitCode, stdout, stderr) ->
                    log("enableWiFi: " + Utils.isWiFiEnabled(getApplicationContext())));
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                wifi.setWifiEnabled(true);
            }
            boolean enabled = Utils.isWiFiEnabled(getApplicationContext());
            log("enableWiFi: " + enabled);
            if (!enabled) {
                Log.e(TAG, "enableWiFi failed, wifi still inactive");
            }
        }
    }

    public void actualEnterDozeHandleNetwork(Context context, @Nullable String packageName) {
        log("playingPackageName: " + packageName);
        wasWiFiTurnedOn = Utils.isWiFiEnabled(context);
        wasMobileDataTurnedOn = Utils.isMobileDataEnabled(context);
        wasAirplaneOn = Utils.isAirplaneEnabled(getContentResolver());
        wasBluetoothOn = Utils.isBluetoothEnabled(getContentResolver());
        wasGPSOn = Utils.isLocationEnabled(getContentResolver());
        wasHotSpotTurnedOn = Utils.isHotspotEnabled(context);
        wasBatterSaverOn = Utils.isBatterSaverEnabled(getContentResolver());

        if (turnOffAllSensorsInDoze) {
            log("Disabling All sensors");
            setAllSensorsState(context, false);
        }
        if (turnOffBiometricsInDoze) {
            log("Disabling Biometrics");
            setBiometricsSensorState(context, false);
        }
        if (turnOnBatterySaverInDoze) {
            log("Enabling Battery Saver");
            setBatterSaverState(context, true);
        }

        if (turnOnAirplaneInDoze && (ignoreIfHotspot || !wasHotSpotTurnedOn) && !wasAirplaneOn && packageName == null) {
            log("Enabling airplane");
            setAirplaneState(context, true);
        }

        if (turnOffBluetoothInDoze && wasBluetoothOn && packageName == null) {
            log("Disabling Bluetooth");
            setBluetoothState(context, false);
        }

        if (turnOffGPSInDoze && wasGPSOn && packageName == null) {
            log("Disabling GPS/Location");
            setGPSState(context, false);
        }

        if (turnOffWiFiInDoze && (ignoreIfHotspot || !wasHotSpotTurnedOn) && wasWiFiTurnedOn && packageName == null) {
            log("Disabling WiFi");
            disableWiFi();
        }

        if (turnOffDataInDoze && wasMobileDataTurnedOn && (ignoreIfHotspot || !wasHotSpotTurnedOn) && (packageName == null || wasWiFiTurnedOn)) {
            log("Disabling mobile data");
            disableMobileData();
        }
    }

    public void enterDozeHandleNetwork(Context context) {
        if (whitelistMusicAppNetwork) {
            try {
                NotificationService notifService = NotificationService.Companion.getInstance();
                if (notifService != null) {
                    notifService.getPlayingPackageName((String packageName) -> {
                        actualEnterDozeHandleNetwork(context, packageName);
                        return null;
                    });
                    return;
                }
            } catch (Exception e) {
                log("Failed to inspect playing media session: " + e.getMessage());
            }
        }
        actualEnterDozeHandleNetwork(context, null);
    }

    public void leaveDozeHandleNetwork(Context context) {
        if (turnOnAirplaneInDoze) {
            log("wasAirplaneOn: " + wasAirplaneOn);
            if (!wasAirplaneOn) {
                log("disabling Airplane");
                setAirplaneState(context, false);
            }
        }
        if (turnOffBluetoothInDoze) {
            log("wasBluetoothOn: " + wasBluetoothOn);
            if (wasBluetoothOn) {
                log("Enabling Bluetooth");
                setBluetoothState(context, true);
            }
        }
        if (turnOffGPSInDoze) {
            log("wasGPSOn: " + wasGPSOn);
            if (wasGPSOn) {
                log("Enabling GPS/Location");
                setGPSState(context, true);
            }
        }
        if (turnOffWiFiInDoze) {
            log("wasWiFiTurnedOn: " + wasWiFiTurnedOn);
            if (wasWiFiTurnedOn) {
                log("Enabling WiFi");
                enableWiFi();
            }
        }
        if (turnOffAllSensorsInDoze) {
            log("Enabling All sensors");
            setAllSensorsState(context, true);
        }
        if (turnOnBatterySaverInDoze) {
            log("Disabling battery saver");
            setBatterSaverState(context, false);
        }
        if (turnOffDataInDoze) {
            log("wasDataTurnedOn: " + wasMobileDataTurnedOn);
            if (wasMobileDataTurnedOn) {
                log("Enabling mobile data");
                enableMobileData();
            }
        }
    }

    public void handleScreenOn(Context context, int time, int delay) {
        log("handleScreenOn");
        log("Last known Doze state: " + lastKnownState);

        if (tempWakeLock != null && tempWakeLock.isHeld()) {
            log("Releasing ForceDozeTempWakelock");
            tempWakeLock.release();
        }

        leaveDozeHandleNetwork(context);

        wasWiFiTurnedOn = false;
        wasBatterSaverOn = false;
        wasMobileDataTurnedOn = false;
        wasAirplaneOn = false;
        wasBluetoothOn = false;
        wasGPSOn = false;

        String newDeviceIdleState = getDeviceIdleState();
        if (!newDeviceIdleState.equals("ACTIVE") || !lastKnownState.equals("ACTIVE")) {
            log("Exiting Doze");
            exitDoze(newDeviceIdleState);
        } else {
            if (ignoreLockscreenTimeout) {
                log("Cancelling enterDoze() because user turned on screen and " + delay + "ms has not passed OR disableWhenCharging=true");
            } else {
                log("Cancelling enterDoze() because user turned on screen and " + time + "ms has not passed OR disableWhenCharging=true");
            }
            enterDozeTimer.cancel();
            reEnableBlockedAppsAndNotifications();
        }
    }

    class DozeReceiver extends BroadcastReceiver {

        @Override
        public void onReceive(final Context context, Intent intent) {
            String action = intent != null ? intent.getAction() : null;
            if (action == null) {
                return;
            }
            int time = Settings.Secure.getInt(getContentResolver(), "lock_screen_lock_after_timeout", 5000);
            if (time == 0) {
                time = 1000;
            }
            int delay = dozeEnterDelay * 1000;
            time = time + delay;

            if (Intent.ACTION_AIRPLANE_MODE_CHANGED.equals(action)) {
                log("airplane mode changed " + Utils.isAirplaneEnabled(getContentResolver()));
            } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                log("UNLOCK received " + waitForUnlock);
                if (waitForUnlock) {
                    handleScreenOn(context, time, delay);
                }
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                log("Screen ON received " + waitForUnlock);
                if (!Utils.isDeviceLocked(context) || !waitForUnlock) {
                    handleScreenOn(context, time, delay);
                }
                if (turnOffBiometricsInDoze) {
                    log("Enabling biometrics");
                    setBiometricsSensorState(context, true);
                }
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                log("Screen OFF received");
                if (disableWhenCharging && Utils.isConnectedToCharger(getApplicationContext())) {
                    log("Connected to charger and disableWhenCharging=true, skip entering Doze");
                } else if (Utils.isUserInCommunicationCall(context)) {
                    log("User is in a VOIP call or an audio/video chat, skip entering Doze");
                } else if (Utils.isUserInCall(context)) {
                    log("User is in a phone call, skip entering Doze");
                } else {
                    log("Doze delay: " + delay + "ms");
                    if (ignoreLockscreenTimeout) {
                        if (dozeEnterDelay == 0) {
                            log("Ignoring lockscreen timeout value and entering Doze immediately");
                            enterDoze(context);
                        } else {
                            log("Waiting for " + delay + "ms and then entering Doze");
                            tempWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "forcedoze:tempWakelock");
                            log("Acquiring temporary wakelock (ForceDozeTempWakelock)");
                            tempWakeLock.acquire(10 * 60 * 1000L);
                            enterDozeTimer = new Timer();
                            enterDozeTimer.schedule(new TimerTask() {
                                @Override
                                public void run() {
                                    enterDoze(context);
                                }
                            }, delay);
                        }
                    } else {
                        log("Waiting for " + time + "ms and then entering Doze");
                        if (Utils.isLockscreenTimeoutValueTooHigh(getContentResolver())) {
                            tempWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "forcedoze:tempWakelock");
                            log("Acquiring temporary wakelock (ForceDozeTempWakelock)");
                            tempWakeLock.acquire(10 * 60 * 1000L);
                        }
                        enterDozeTimer = new Timer();
                        enterDozeTimer.schedule(new TimerTask() {
                            @Override
                            public void run() {
                                enterDoze(context);
                            }
                        }, time);
                    }
                }
            } else if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
                String newDeviceIdleState = getDeviceIdleState();
                if (disableWhenCharging && (newDeviceIdleState.equals("IDLE") || !Utils.isScreenOn(context))) {
                    log("Charger connected, exiting Doze mode");
                    enterDozeTimer.cancel();
                    exitDoze(newDeviceIdleState);
                }
            } else if (PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action)) {
                if (!Utils.isScreenOn(context)) {
                    log("ACTION_DEVICE_IDLE_MODE_CHANGED received");
                    lastKnownState = getDeviceIdleState();
                    log("Current (Deep) state: " + lastKnownState);
                    if (lastKnownState.equals("IDLE_MAINTENANCE")) {
                        if (!maintenance) {
                            log("Device exited Doze for maintenance");
                            if (!disableStats) {
                                dozeUsageData.add(System.currentTimeMillis()
                                        + ","
                                        + (float) Utils.getBatteryLevel(getApplicationContext())
                                        + ",EXIT_MAINTENANCE");
                                saveDozeDataStats();
                            }
                            leaveDozeHandleNetwork(context);
                            maintenance = true;
                        }
                    } else if (lastKnownState.equals("IDLE")) {
                        if (maintenance) {
                            log("Device entered Doze after maintenance");
                            if (!disableStats) {
                                dozeUsageData.add(System.currentTimeMillis()
                                        + ","
                                        + (float) Utils.getBatteryLevel(getApplicationContext())
                                        + ",ENTER_MAINTENANCE");
                                saveDozeDataStats();
                            }
                            enterDozeHandleNetwork(context);
                            maintenance = false;
                        }
                    }
                }
            } else if ("android.os.action.LIGHT_DEVICE_IDLE_MODE_CHANGED".equals(action)) {
                if (!Utils.isScreenOn(context)) {
                    log("LIGHT_DEVICE_IDLE_MODE_CHANGED received");
                    lastKnownState = getDeviceIdleState();
                    log("Current (Light) state: " + lastKnownState);
                }
            }
        }
    }
}
