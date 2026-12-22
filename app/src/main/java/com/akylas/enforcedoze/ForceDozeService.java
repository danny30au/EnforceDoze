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
import android.content.pm.ApplicationInfo;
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

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.akylas.enforcedoze.Utils.logToLogcat;

public class ForceDozeService extends Service {

    private static final String CHANNEL_STATS = "CHANNEL_STATS";
    private static final String CHANNEL_TIPS = "CHANNEL_TIPS";
    private static final String CHANNEL_SILENT = "CHANNEL_SILENT";
    private static final int PERSISTENT_NOTIF_ID = 1234;
    private static final long TEMP_WAKELOCK_TIMEOUT_MS = 10 * 60 * 1000L;
    private static final long SENSOR_TOGGLE_DELAY_MS = 2000L;
    private static final String TAG = "ForceDozeService";
    private static final Pattern FOCUSED_APP_PATTERN = Pattern.compile("\\{[a-z0-9]+\\s[a-z0-9]+\\s(.*)\\/");

    private static final Pattern DEVICE_IDLE_STATE_PATTERN = Pattern.compile("\\bmState=([A-Z_]+)");
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    public static boolean isRunning() {
        return RUNNING.get();
    }

    private static volatile String cachedDataTransactionCode;
    private static volatile boolean dataTransactionCodeResolved = false;
    private static volatile int cachedNotificationTransactionCode = -1;
    private static volatile boolean notificationTransactionCodeResolved = false;

    private final Object wakeLockLock = new Object();
    private final Object scheduleLock = new Object();

    volatile boolean isSuAvailable = false;
    volatile boolean isShizukuAvailable = false;
    ShizukuHandler shizukuHandler;
    boolean disableWhenCharging = true;
    boolean disableMotionSensors = true;
    boolean useAutoRotateAndBrightnessFix = false;
    boolean showPersistentNotif = true;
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
    boolean wasBatterySaverOn = false;
    boolean wasWiFiTurnedOn = false;
    boolean wasMobileDataTurnedOn = false;
    boolean wasAirplaneOn = false;
    boolean wasBluetoothOn = false;
    boolean wasGPSOn = false;
    boolean wasHotSpotTurnedOn = false;
    volatile boolean modifiedAirplane = false;
    volatile boolean modifiedBluetooth = false;
    volatile boolean modifiedGPS = false;
    volatile boolean modifiedWiFi = false;
    volatile boolean modifiedData = false;
    volatile boolean modifiedBatterySaver = false;
    volatile boolean modifiedAllSensors = false;
    volatile boolean dozeBiometricsModified = false;
    boolean maintenance = false;
    boolean disableStats = false;
    boolean disableLogcat = false;
    int dozeEnterDelay = 0;

    private ScheduledFuture<?> enterDozeFuture;
    private ScheduledFuture<?> disableSensorsFuture;
    private ScheduledFuture<?> enableSensorsFuture;
    private ScheduledFuture<?> updateNotifFuture;

    DozeReceiver localDozeReceiver;
    NotificationCompat.Builder mStatsBuilder;
    PowerManager pm;
    PowerManager.WakeLock tempWakeLock;
    final Set<String> dozeUsageData = Collections.synchronizedSet(new LinkedHashSet<>());
    volatile Set<String> dozeNotificationBlocklist = Collections.emptySet();
    volatile Set<String> dozeAppBlocklist = Collections.emptySet();
    volatile String sensorWhitelistPackage = "";
    volatile String state = "";
    volatile long timeEnterDoze = 0L;
    volatile long timeExitDoze = 0L;
    volatile String lastScreenOff = "Unknown";
    volatile int lastDozeEnterBatteryLife = 0;
    volatile int lastDozeExitBatteryLife = 0;
    volatile String lastKnownState = "null";

    private final ShizukuHandler.OnAvailabilityChangeListener shizukuAvailabilityListener =
            available -> isShizukuAvailable = available;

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

        NotificationChannel statsChannel = new NotificationChannel(
                CHANNEL_STATS,
                getString(R.string.notification_channel_stats_name),
                NotificationManager.IMPORTANCE_MIN);
        statsChannel.setDescription(getString(R.string.notification_channel_stats_description));

        NotificationChannel tipsChannel = new NotificationChannel(
                CHANNEL_TIPS,
                getString(R.string.notification_channel_tips_name),
                NotificationManager.IMPORTANCE_DEFAULT);
        tipsChannel.setDescription(getString(R.string.notification_channel_tips_description));

        NotificationChannel silentChannel = new NotificationChannel(
                CHANNEL_SILENT,
                getString(R.string.notification_channel_silent_name),
                NotificationManager.IMPORTANCE_MIN);
        silentChannel.setDescription(getString(R.string.notification_channel_silent_description));
        silentChannel.setSound(null, null);
        silentChannel.setShowBadge(false);

        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager != null) {
            notificationManager.createNotificationChannel(statsChannel);
            notificationManager.createNotificationChannel(tipsChannel);
            notificationManager.createNotificationChannel(silentChannel);
        }

        mStatsBuilder = new NotificationCompat.Builder(this, CHANNEL_STATS);
        pm = (PowerManager) getSystemService(POWER_SERVICE);
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        filter.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED);
        filter.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        filter.addAction("android.os.action.LIGHT_DEVICE_IDLE_MODE_CHANGED");

        LocalEvents.register(LocalEvents.ACTION_RELOAD_SETTINGS, reloadSettingsListener);
        LocalEvents.register(LocalEvents.ACTION_RELOAD_NOTIFICATION_BLOCKLIST, reloadNotificationBlocklistListener);
        LocalEvents.register(LocalEvents.ACTION_RELOAD_APP_BLOCKLIST, reloadAppsBlocklistListener);
        LocalEvents.register(RequestIgnoreBatteryActivity.ACTION_IGNORE_RESULT, ignoreBatteryResultListener);
        ContextCompat.registerReceiver(this, localDozeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        loadPreferences(prefs);
        isSuAvailable = prefs.getBoolean("isSuAvailable", false);
        dozeNotificationBlocklist = new LinkedHashSet<>(prefs.getStringSet("notificationBlockList", Collections.emptySet()));
        dozeAppBlocklist = new LinkedHashSet<>(prefs.getStringSet("dozeAppBlockList", Collections.emptySet()));

        shizukuHandler = ShizukuHandler.getInstance(getApplicationContext());
        boolean useShizuku = Utils.isShizukuMode(getApplicationContext());
        isShizukuAvailable = false;
        if (useShizuku) {
            shizukuHandler.checkShizukuAvailability();
            shizukuHandler.addAvailabilityChangeListener(shizukuAvailabilityListener);
            isShizukuAvailable = shizukuHandler.isShizukuAvailable();
            log("Shizuku mode enabled, available: " + isShizukuAvailable);
        }

        List<String> grantCommands = new ArrayList<>(3);
        String pkg = getPackageName();
        if (!Utils.isDumpPermissionGranted(getApplicationContext())) {
            grantCommands.add("pm grant " + pkg + " " + android.Manifest.permission.DUMP);
        }
        if (!Utils.isSecureSettingsPermissionGranted(getApplicationContext())) {
            grantCommands.add("pm grant " + pkg + " " + android.Manifest.permission.WRITE_SECURE_SETTINGS);
        }
        if (!Utils.isReadPhoneStatePermissionGranted(getApplicationContext())) {
            grantCommands.add("pm grant " + pkg + " " + android.Manifest.permission.READ_PHONE_STATE);
        }
        if (!grantCommands.isEmpty() && (isShizukuAvailable || isSuAvailable)) {
            log("Granting missing permissions via privileged shell: " + grantCommands.size());
            ShellHelper.runRootBatchAsync(getApplicationContext(), grantCommands, (exitCode, stdout, stderr) -> {
                printShellOutput(stdout);
                printShellOutput(stderr);
            });
        }

        if (!dozeAppBlocklist.isEmpty()) {
            log("Re-enabling apps that are in the Doze app blocklist");
            setPackagesStateBatch(dozeAppBlocklist, true);
        }
    }

    private void loadPreferences(@NonNull SharedPreferences prefs) {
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
        dozeEnterDelay = Math.max(0, prefs.getInt("dozeEnterDelay", 0));
        useAutoRotateAndBrightnessFix = prefs.getBoolean("autoRotateAndBrightnessFix", false);
        sensorWhitelistPackage = prefs.getString("sensorWhitelistPackage", "");
        disableMotionSensors = prefs.getBoolean("disableMotionSensors", true);
        disableStats = prefs.getBoolean("disableStats", false);
        disableLogcat = prefs.getBoolean("disableLogcat", false);
        disableWhenCharging = prefs.getBoolean("disableWhenCharging", true);
        showPersistentNotif = prefs.getBoolean("showPersistentNotif", true);
        synchronized (dozeUsageData) {
            dozeUsageData.clear();
            dozeUsageData.addAll(prefs.getStringSet("dozeUsageDataAdvanced", Collections.emptySet()));
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        throw new UnsupportedOperationException("Not yet implemented");
    }

    @Override
    public void onDestroy() {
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
        if (shizukuHandler != null) {
            shizukuHandler.removeAvailabilityChangeListener(shizukuAvailabilityListener);
        }

        synchronized (scheduleLock) {
            enterDozeFuture = cancelFuture(enterDozeFuture);
            disableSensorsFuture = cancelFuture(disableSensorsFuture);
            enableSensorsFuture = cancelFuture(enableSensorsFuture);
            updateNotifFuture = cancelFuture(updateNotifFuture);
        }
        releaseTempWakeLock();

        Context appContext = getApplicationContext();
        leaveDozeHandleNetwork(appContext, false);
        restoreBiometricsIfModified(appContext);

        boolean wasDozing = "IDLE".equals(lastKnownState)
                || "IDLE_MAINTENANCE".equals(lastKnownState)
                || (pm != null && pm.isDeviceIdleMode());
        if (wasDozing) {
            exitDoze(lastKnownState, true);
        } else {
            leaveDoze();
            reEnableBlockedAppsAndNotifications();
            if (disableMotionSensors) {
                executeCommand("dumpsys sensorservice enable");
            }
        }
        if (!PreferenceManager.getDefaultSharedPreferences(appContext).getBoolean("serviceEnabled", false)) {
            Utils.showDisabledNotification(appContext);
        }
        Utils.updateTileState(appContext);
        super.onDestroy();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        super.onStartCommand(intent, flags, startId);
        log("Service has now started");
        updateForegroundNotification();
        addSelfToDozeWhitelist();
        enterDoze(this);
        lastKnownState = getDeviceIdleState();
        Utils.hideDisabledNotification(getApplicationContext());
        Utils.updateTileState(getApplicationContext());
        return START_STICKY;
    }

    private void updateForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (showPersistentNotif) {
                showPersistentNotification();
            } else {
                showSilentNotification();
            }
        } else if (showPersistentNotif) {
            showPersistentNotification();
        } else {
            hidePersistentNotification();
        }
    }

    public void reloadSettings() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        loadPreferences(prefs);
        isSuAvailable = prefs.getBoolean("isSuAvailable", false);
        log("EnforceDoze settings reloaded (dozeUsageData=" + dozeUsageData.size() + ")");
        updateForegroundNotification();
    }

    public void reloadNotificationBlockList() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        dozeNotificationBlocklist = new LinkedHashSet<>(prefs.getStringSet("notificationBlockList", Collections.emptySet()));
        log("notificationBlockList reloaded: " + dozeNotificationBlocklist.size() + " items");
    }

    public void reloadAppsBlockList() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        dozeAppBlocklist = new LinkedHashSet<>(prefs.getStringSet("dozeAppBlockList", Collections.emptySet()));
        log("dozeAppBlockList reloaded: " + dozeAppBlocklist.size() + " items");
    }

    private void grantPermission(@NonNull String permission) {
        if (!isShizukuAvailable && !isSuAvailable) {
            return;
        }
        String pkg = getPackageName();
        String cmd = "pm grant " + pkg + " " + permission;
        log("Granting " + permission + " to " + pkg);
        if (isShizukuAvailable) {
            shizukuHandler.executeCommand(cmd, (commandCode, exitCode, stdout, stderr) -> {
                if (exitCode == 0) {
                    log(permission + " granted successfully");
                }
            }, true);
        } else {
            executeCommandWithRoot(cmd);
        }
    }

    public void addSelfToDozeWhitelist() {
        log("Checking self-whitelist capability....");
        log("SU available: " + isSuAvailable);
        String packageName = getPackageName();
        if (pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            if (isSuAvailable || isShizukuAvailable) {
                log("Adding service to Doze whitelist for stability");
                executeCommandWithRoot("dumpsys deviceidle whitelist +" + packageName);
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
        if (isSuAvailable || isShizukuAvailable) {
            executeCommandWithRoot("dumpsys deviceidle force-idle deep");
        } else {
            DozeTunableHandler handler = DozeTunableHandler.getInstance();
            log("Unrooted device, putting custom values in device_idle_constants...");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ShellHelper.runNonRootBatchAsync(getApplicationContext(), handler.getCommandsList(), null);
            } else {
                Settings.Global.putString(getContentResolver(), "device_idle_constants", handler.getTunableString());
            }
        }
    }

    public void leaveDoze() {
        if (isSuAvailable || isShizukuAvailable) {
            executeCommandWithRoot("dumpsys deviceidle unforce");
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ShellHelper.runNonRootBatchAsync(
                    getApplicationContext(),
                    Arrays.asList("device_config reset trusted_defaults device_idle", "dumpsys deviceidle step"),
                    null);
        } else {
            Settings.Global.putString(getContentResolver(), "device_idle_constants", null);
        }
    }

    public void enterDoze(Context context) {
        Context appContext = getApplicationContext();
        if (!Utils.isInsideCustomDozePeriod(context)) {
            log("Outside custom Doze periods, skip entering Doze");
            return;
        }
        if (Utils.isScreenOn(context)) {
            log("Screen is on, skip entering Doze");
            return;
        }
        if (disableWhenCharging && Utils.isConnectedToCharger(appContext)) {
            log("Connected to charger and disableWhenCharging=true, skip entering Doze");
            return;
        }
        if (Utils.isUserInCommunicationCall(context)) {
            log("User is in a VOIP call or an audio/video chat, skip entering Doze");
            return;
        }
        if (Utils.isUserInCall(context)) {
            log("User is in a phone call, skip entering Doze");
            return;
        }
        boolean currentlyIdle = pm != null && pm.isDeviceIdleMode();
        if (currentlyIdle && "IDLE".equals(lastKnownState)) {
            log("enterDoze() received but skipping because device is already Dozing");
            return;
        }

        lastKnownState = "IDLE";
        state = "IDLE";
        maintenance = false;
        releaseTempWakeLock();

        if (!dozeAppBlocklist.isEmpty()) {
            log("Disabling apps that are in the Doze app blocklist");
            if (whitelistCurrentApp) {
                if (isSuAvailable || isShizukuAvailable) {
                    try {
                        getFocusedApps(packageNames -> {
                            List<String> toSuspend = new ArrayList<>(dozeAppBlocklist.size());
                            for (String pkg : dozeAppBlocklist) {
                                if (!packageNames.contains(pkg)) {
                                    toSuspend.add(pkg);
                                }
                            }
                            setPackagesStateBatch(toSuspend, false);
                        });
                    } catch (Exception e) {
                        log("Failed to query focused apps: " + e.getMessage());
                    }
                } else {
                    String currentlyFocused = getNonRootFocusedPackageName();
                    List<String> toSuspend = new ArrayList<>(dozeAppBlocklist.size());
                    for (String pkg : dozeAppBlocklist) {
                        if (!pkg.equals(currentlyFocused)) {
                            toSuspend.add(pkg);
                        }
                    }
                    setPackagesStateBatch(toSuspend, false);
                }
            } else {
                setPackagesStateBatch(dozeAppBlocklist, false);
            }
        }

        if (!dozeNotificationBlocklist.isEmpty()) {
            log("Disabling notifications for apps in the Notification blocklist");
            setNotificationsEnabledBatch(dozeNotificationBlocklist, false);
        }

        long now = System.currentTimeMillis();
        timeEnterDoze = now;
        boolean charging = Utils.isConnectedToCharger(appContext);
        int battery = charging ? 0 : Utils.getBatteryLevel(appContext);
        lastDozeEnterBatteryLife = battery;
        log("Entering Doze");
        applyDoze();
        lastScreenOff = Utils.getDateCurrentTimeZone(now);

        if (!disableStats && !charging) {
            recordDozeStat(now, battery, "ENTER");
        }

        if (disableMotionSensors) {
            synchronized (scheduleLock) {
                disableSensorsFuture = cancelFuture(disableSensorsFuture);
                enableSensorsFuture = cancelFuture(enableSensorsFuture);
                disableSensorsFuture = AppExecutors.schedule(() -> {
                    log("Disabling motion sensors");
                    String whitelist = sensorWhitelistPackage;
                    if (whitelist == null || whitelist.isEmpty()) {
                        executeCommand("dumpsys sensorservice restrict");
                    } else if (Utils.isValidPackageName(whitelist)) {
                        log("Package " + whitelist + " is whitelisted from sensorservice");
                        executeCommand("dumpsys sensorservice restrict " + whitelist);
                    } else {
                        log("Rejected invalid sensorWhitelistPackage: " + whitelist);
                        executeCommand("dumpsys sensorservice restrict");
                    }
                }, SENSOR_TOGGLE_DELAY_MS, TimeUnit.MILLISECONDS);
            }
        } else {
            log("Not disabling motion sensors because disableMotionSensors=false");
        }
        enterDozeHandleNetwork(context, false);
    }

    private void reEnableBlockedAppsAndNotifications() {
        if (!dozeAppBlocklist.isEmpty()) {
            log("Re-enabling apps that are in the Doze app blocklist");
            setPackagesStateBatch(dozeAppBlocklist, true);
        }

        if (!dozeNotificationBlocklist.isEmpty()) {
            log("Re-enabling notifications for apps in the Notification blocklist");
            setNotificationsEnabledBatch(dozeNotificationBlocklist, true);
        }
    }

    public void exitDoze(String newDeviceIdleState) {
        exitDoze(newDeviceIdleState, false);
    }

    private void exitDoze(String newDeviceIdleState, boolean immediateSensors) {
        long now = System.currentTimeMillis();
        long enterMs = timeEnterDoze;
        timeEnterDoze = 0L;
        timeExitDoze = now;
        Context appContext = getApplicationContext();
        boolean charging = Utils.isConnectedToCharger(appContext);
        int battery = Utils.getBatteryLevel(appContext);
        lastDozeExitBatteryLife = charging ? 0 : battery;
        lastKnownState = "ACTIVE";
        state = "ACTIVE";
        maintenance = false;
        leaveDoze();

        log("exitDoze current Doze state: " + newDeviceIdleState);

        if (!disableStats && enterMs > 0 && !charging) {
            recordDozeStat(now, battery, "EXIT");
        }

        reEnableBlockedAppsAndNotifications();

        if (disableMotionSensors) {
            synchronized (scheduleLock) {
                disableSensorsFuture = cancelFuture(disableSensorsFuture);
                enableSensorsFuture = cancelFuture(enableSensorsFuture);
                if (immediateSensors) {
                    executeCommand("dumpsys sensorservice enable");
                } else {
                    enableSensorsFuture = AppExecutors.schedule(() -> {
                        log("Re-enabling motion sensors");
                        executeCommand("dumpsys sensorservice enable");
                        autoRotateBrightnessFix();
                    }, SENSOR_TOGGLE_DELAY_MS, TimeUnit.MILLISECONDS);
                }
            }
        }

        if (showPersistentNotif && !immediateSensors) {
            final long exitMs = timeExitDoze;
            final int mins = enterMs > 0 && exitMs >= enterMs ? Utils.diffInMins(enterMs, exitMs) : 0;
            final int drain = (enterMs > 0 && !charging) ? (lastDozeEnterBatteryLife - lastDozeExitBatteryLife) : 0;
            final String screenOff = lastScreenOff;
            synchronized (scheduleLock) {
                updateNotifFuture = cancelFuture(updateNotifFuture);
                updateNotifFuture = AppExecutors.schedule(
                        () -> updatePersistentNotification(screenOff, mins, drain),
                        SENSOR_TOGGLE_DELAY_MS,
                        TimeUnit.MILLISECONDS);
            }
        }
    }

    private void recordDozeStat(long timestampMs, float batteryLevel, @NonNull String eventType) {
        dozeUsageData.add(timestampMs + "," + batteryLevel + "," + eventType);
        saveDozeDataStats();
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
        if (appList == null || appList.isEmpty()) {
            return null;
        }
        UsageStats latest = null;
        for (UsageStats usageStats : appList) {
            if (latest == null || usageStats.getLastTimeUsed() > latest.getLastTimeUsed()) {
                latest = usageStats;
            }
        }
        return latest != null ? latest.getPackageName() : null;
    }

    @NonNull
    static String parseFocusedAppFromLines(@Nullable List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return "";
        }
        for (String line : lines) {
            Matcher m = FOCUSED_APP_PATTERN.matcher(line);
            if (m.find()) {
                String match = m.group(1);
                if (match != null && !match.isEmpty()) {
                    return match;
                }
            }
        }
        return "";
    }

    public void getFocusedApps(OnGetFocusedApp callback) {
        executeCommandWithRoot("dumpsys activity activities | grep -E 'CurrentFocus|ResumedActivity|FocusedApp'",
                (exitCode, stdout, stderr) -> {
                    String result = exitCode == 0 ? parseFocusedAppFromLines(stdout) : "";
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
        final Set<String> snapshot;
        synchronized (dozeUsageData) {
            snapshot = new LinkedHashSet<>(dozeUsageData);
        }
        final Context appContext = getApplicationContext();
        AppExecutors.execute(() -> PreferenceManager.getDefaultSharedPreferences(appContext)
                .edit()
                .putStringSet("dozeUsageDataAdvanced", snapshot)
                .apply());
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
            grantPermission("android.permission.READ_PHONE_STATE");
        }
        try {
            String transactionCode = getDataTransactionCode(context);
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

    @Nullable
    private static String getDataTransactionCode(Context context) {
        if (!dataTransactionCodeResolved) {
            synchronized (ForceDozeService.class) {
                if (!dataTransactionCodeResolved) {
                    dataTransactionCodeResolved = true;
                    try {
                        final TelephonyManager telephonyManager =
                                (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
                        if (telephonyManager != null) {
                            final Class<?> telephonyClass = Class.forName(telephonyManager.getClass().getName());
                            final Method telephonyMethod = telephonyClass.getDeclaredMethod("getITelephony");
                            telephonyMethod.setAccessible(true);
                            final Object telephonyStub = telephonyMethod.invoke(telephonyManager);
                            if (telephonyStub != null) {
                                final Class<?> telephonyStubClass = Class.forName(telephonyStub.getClass().getName());
                                final Class<?> parentClass = telephonyStubClass.getDeclaringClass();
                                if (parentClass != null) {
                                    final Field field = parentClass.getDeclaredField("TRANSACTION_setDataEnabled");
                                    field.setAccessible(true);
                                    cachedDataTransactionCode = String.valueOf(field.getInt(null));
                                }
                            }
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Failed to read TRANSACTION_setDataEnabled", e);
                    }
                }
            }
        }
        return cachedDataTransactionCode;
    }

    private int getNotificationTransactionCode() {
        if (!notificationTransactionCodeResolved) {
            synchronized (ForceDozeService.class) {
                if (!notificationTransactionCodeResolved) {
                    notificationTransactionCodeResolved = true;
                    try {
                        @SuppressLint("PrivateApi") Field field = Class.forName("android.app.INotificationManager")
                                .getDeclaredClasses()[0]
                                .getDeclaredField("TRANSACTION_setNotificationsEnabledForPackage");
                        field.setAccessible(true);
                        cachedNotificationTransactionCode = field.getInt(null);
                    } catch (ClassNotFoundException | NoSuchFieldException | IllegalAccessException e) {
                        log(e.toString());
                    }
                }
            }
        }
        return cachedNotificationTransactionCode;
    }

    private void setNotificationsEnabledBatch(@NonNull Iterable<String> packages, boolean enabled) {
        int command = getNotificationTransactionCode();
        if (command <= 0) {
            return;
        }
        PackageManager pm = getPackageManager();
        List<String> commands = new ArrayList<>();
        for (String packageName : packages) {
            if (dozeAppBlocklist.contains(packageName)) {
                continue;
            }
            if (!Utils.isValidPackageName(packageName)) {
                log("Rejected invalid package name for notification toggle: " + packageName);
                continue;
            }
            try {
                ApplicationInfo appInfo = pm.getApplicationInfo(packageName, 0);
                commands.add(String.format(
                        Locale.US,
                        "service call notification %d s16 %s i32 %d i32 %d",
                        command,
                        packageName,
                        appInfo.uid,
                        enabled ? 1 : 0));
            } catch (PackageManager.NameNotFoundException e) {
                log("Package not found for notification toggle: " + packageName);
            }
        }
        if (!commands.isEmpty()) {
            log((enabled ? "Turning on " : "Turning off ") + "notifications for " + commands.size() + " package(s)");
            ShellHelper.runRootBatchAsync(getApplicationContext(), commands, (exitCode, stdout, stderr) -> {
                printShellOutput(stdout);
                printShellOutput(stderr);
            });
        }
    }

    public void setNotificationEnabledForPackage(String packageName, boolean enabled) {
        setNotificationsEnabledBatch(Collections.singletonList(packageName), enabled);
    }

    private void setPackagesStateBatch(@NonNull Iterable<String> packages, boolean enabled) {
        List<String> commands = new ArrayList<>();
        String action = enabled ? "pm unsuspend " : "pm suspend ";
        for (String packageName : packages) {
            if (!Utils.isValidPackageName(packageName)) {
                log("Rejected invalid package name for suspend/unsuspend: " + packageName);
                continue;
            }
            commands.add(action + packageName);
        }
        if (!commands.isEmpty()) {
            log((enabled ? "Enabling " : "Disabling ") + commands.size() + " package(s)");
            ShellHelper.runRootBatchAsync(getApplicationContext(), commands, (exitCode, stdout, stderr) -> {
                printShellOutput(stdout);
                printShellOutput(stderr);
            });
        }
    }

    public void setPackageState(Context context, String packageName, boolean enabled) {
        setPackagesStateBatch(Collections.singletonList(packageName), enabled);
    }

    static String parseDeviceIdleStateString(@Nullable List<String> output, boolean isDeviceIdleMode) {
        if (output != null && !output.isEmpty()) {
            for (String line : output) {
                Matcher matcher = DEVICE_IDLE_STATE_PATTERN.matcher(line);
                if (matcher.find()) {
                    return matcher.group(1);
                }
            }
        }
        return isDeviceIdleMode ? "IDLE" : "ACTIVE";
    }

    private String parseDeviceIdleState(@Nullable List<String> output) {
        return parseDeviceIdleStateString(output, pm != null && pm.isDeviceIdleMode());
    }

    private void refreshDeviceIdleState(@NonNull Consumer<String> callback) {
        boolean isIdleMode = pm != null && pm.isDeviceIdleMode();
        if (isSuAvailable || isShizukuAvailable) {
            executeCommandWithRoot("dumpsys deviceidle", (exitCode, stdout, stderr) -> {
                String parsed = parseDeviceIdleState(stdout);
                state = parsed;
                callback.accept(parsed);
            });
        } else {
            String fallback = isIdleMode ? "IDLE" : "ACTIVE";
            state = fallback;
            callback.accept(fallback);
        }
    }

    public String getDeviceIdleState() {
        boolean isIdleMode = pm != null && pm.isDeviceIdleMode();
        String fallback = isIdleMode ? "IDLE" : "ACTIVE";
        if (state.isEmpty() || (isIdleMode && "ACTIVE".equals(state))) {
            state = fallback;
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

    private static int getSensorPrivacyTransactionCode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return 9;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return 8;
        }
        return 4;
    }

    public void setAllSensorsState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        executeCommandWithRoot("service call sensor_privacy " + getSensorPrivacyTransactionCode() + " i32 " + (enabled ? 0 : 1));
    }

    public void setBiometricsSensorState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        if (!Utils.isSecureSettingsPermissionGranted(context)) {
            grantPermission("android.permission.WRITE_SECURE_SETTINGS");
        }
        executeCommandWithRoot("settings put secure biometric_keyguard_enabled " + (enabled ? 1 : 0));
    }

    private void restoreBiometricsIfModified(@NonNull Context context) {
        if (dozeBiometricsModified) {
            dozeBiometricsModified = false;
            log("Enabling biometrics");
            setBiometricsSensorState(context, true);
        }
    }

    public void setBatterySaverState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        executeCommandWithRoot("settings put global low_power " + (enabled ? 1 : 0));
    }

    public void setAirplaneState(Context context, boolean enabled) {
        if (!isSuAvailable && !isShizukuAvailable) {
            return;
        }
        List<String> cmds = Arrays.asList(
                "settings put global airplane_mode_on " + (enabled ? 1 : 0),
                "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state " + (enabled ? "true" : "false"));
        ShellHelper.runRootBatchAsync(getApplicationContext(), cmds, (exitCode, stdout, stderr) -> {
            printShellOutput(stdout);
            printShellOutput(stderr);
        });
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
        actualEnterDozeHandleNetwork(context, packageName, false);
    }

    private void actualEnterDozeHandleNetwork(Context context, @Nullable String packageName, boolean isMaintenanceReentry) {
        if (!RUNNING.get() || Utils.isScreenOn(context)) {
            return;
        }
        log("playingPackageName: " + packageName + " (maintenanceReentry=" + isMaintenanceReentry + ")");
        boolean privileged = isSuAvailable || isShizukuAvailable;
        List<String> batchCommands = new ArrayList<>();

        if (isMaintenanceReentry) {
            boolean allowRadioToggle = ignoreIfHotspot || !wasHotSpotTurnedOn;
            if (modifiedAirplane && allowRadioToggle && packageName == null && privileged) {
                log("Re-enabling airplane after maintenance");
                batchCommands.add("settings put global airplane_mode_on 1");
                batchCommands.add("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true");
            }
            if (modifiedWiFi && allowRadioToggle && packageName == null) {
                log("Re-disabling WiFi after maintenance");
                if (privileged) {
                    batchCommands.add("svc wifi disable");
                } else {
                    disableWiFi();
                }
            }
            if (modifiedData && allowRadioToggle && (packageName == null || wasWiFiTurnedOn) && privileged) {
                log("Re-disabling mobile data after maintenance");
                batchCommands.add("svc data disable");
            }
            if (!batchCommands.isEmpty()) {
                ShellHelper.runRootBatchAsync(getApplicationContext(), batchCommands, (exitCode, stdout, stderr) -> {
                    printShellOutput(stdout);
                    printShellOutput(stderr);
                });
            }
            return;
        }

        boolean needHotspotCheck = !ignoreIfHotspot && (turnOnAirplaneInDoze || turnOffWiFiInDoze || turnOffDataInDoze);
        wasHotSpotTurnedOn = needHotspotCheck && Utils.isHotspotEnabled(context);
        boolean allowRadioToggle = ignoreIfHotspot || !wasHotSpotTurnedOn;

        wasWiFiTurnedOn = turnOffWiFiInDoze && Utils.isWiFiEnabled(context);
        wasMobileDataTurnedOn = turnOffDataInDoze && Utils.isMobileDataEnabled(context);
        wasAirplaneOn = turnOnAirplaneInDoze && Utils.isAirplaneEnabled(getContentResolver());
        wasBluetoothOn = turnOffBluetoothInDoze && Utils.isBluetoothEnabled(getContentResolver());
        wasGPSOn = turnOffGPSInDoze && Utils.isLocationEnabled(getContentResolver());
        wasBatterySaverOn = turnOnBatterySaverInDoze && Utils.isBatterySaverEnabled(getContentResolver());

        if (turnOffAllSensorsInDoze && privileged) {
            log("Disabling All sensors");
            batchCommands.add("service call sensor_privacy " + getSensorPrivacyTransactionCode() + " i32 1");
            modifiedAllSensors = true;
        }
        if (turnOffBiometricsInDoze && privileged) {
            log("Disabling Biometrics");
            if (!Utils.isSecureSettingsPermissionGranted(context)) {
                batchCommands.add("pm grant " + getPackageName() + " " + android.Manifest.permission.WRITE_SECURE_SETTINGS);
            }
            batchCommands.add("settings put secure biometric_keyguard_enabled 0");
            dozeBiometricsModified = true;
        }
        if (turnOnBatterySaverInDoze && privileged && !wasBatterySaverOn) {
            log("Enabling Battery Saver");
            batchCommands.add("settings put global low_power 1");
            modifiedBatterySaver = true;
        }
        if (turnOnAirplaneInDoze && allowRadioToggle && !wasAirplaneOn && packageName == null && privileged) {
            log("Enabling airplane");
            batchCommands.add("settings put global airplane_mode_on 1");
            batchCommands.add("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true");
            modifiedAirplane = true;
        }
        if (turnOffBluetoothInDoze && wasBluetoothOn && packageName == null && privileged) {
            log("Disabling Bluetooth");
            batchCommands.add("svc bluetooth disable");
            modifiedBluetooth = true;
        }
        if (turnOffGPSInDoze && wasGPSOn && packageName == null && privileged) {
            log("Disabling GPS/Location");
            batchCommands.add("settings put secure location_mode " + Settings.Secure.LOCATION_MODE_OFF);
            modifiedGPS = true;
        }
        if (turnOffWiFiInDoze && allowRadioToggle && wasWiFiTurnedOn && packageName == null) {
            log("Disabling WiFi");
            if (privileged) {
                batchCommands.add("svc wifi disable");
            } else {
                disableWiFi();
            }
            modifiedWiFi = true;
        }
        if (turnOffDataInDoze && wasMobileDataTurnedOn && allowRadioToggle && (packageName == null || wasWiFiTurnedOn) && privileged) {
            log("Disabling mobile data");
            batchCommands.add("svc data disable");
            modifiedData = true;
        }

        if (!batchCommands.isEmpty()) {
            ShellHelper.runRootBatchAsync(getApplicationContext(), batchCommands, (exitCode, stdout, stderr) -> {
                printShellOutput(stdout);
                printShellOutput(stderr);
            });
        }
    }

    public void enterDozeHandleNetwork(Context context) {
        enterDozeHandleNetwork(context, false);
    }

    private void enterDozeHandleNetwork(Context context, boolean isMaintenanceReentry) {
        if (whitelistMusicAppNetwork) {
            try {
                NotificationService notifService = NotificationService.Companion.getInstance();
                if (notifService != null) {
                    notifService.getPlayingPackageName((String packageName) -> {
                        actualEnterDozeHandleNetwork(context, packageName, isMaintenanceReentry);
                        return kotlin.Unit.INSTANCE;
                    });
                    return;
                }
            } catch (Exception e) {
                log("Failed to inspect playing media session: " + e.getMessage());
            }
        }
        actualEnterDozeHandleNetwork(context, null, isMaintenanceReentry);
    }

    private boolean hasAnyNetworkModification() {
        return modifiedAirplane || modifiedBluetooth || modifiedGPS
                || modifiedWiFi || modifiedData || modifiedAllSensors || modifiedBatterySaver;
    }

    public void leaveDozeHandleNetwork(Context context) {
        leaveDozeHandleNetwork(context, false);
    }

    private void leaveDozeHandleNetwork(Context context, boolean forMaintenanceOnly) {
        if (!hasAnyNetworkModification()) {
            return;
        }
        boolean privileged = isSuAvailable || isShizukuAvailable;
        List<String> batchCommands = new ArrayList<>();

        if (modifiedAirplane && privileged) {
            log("Disabling Airplane");
            batchCommands.add("settings put global airplane_mode_on 0");
            batchCommands.add("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false");
        }
        if (modifiedBluetooth && privileged && !forMaintenanceOnly) {
            log("Enabling Bluetooth");
            batchCommands.add("svc bluetooth enable");
        }
        if (modifiedGPS && privileged && !forMaintenanceOnly) {
            log("Enabling GPS/Location");
            batchCommands.add("settings put secure location_mode " + Settings.Secure.LOCATION_MODE_HIGH_ACCURACY);
        }
        if (modifiedWiFi) {
            log("Enabling WiFi");
            if (privileged) {
                batchCommands.add("svc wifi enable");
            } else {
                enableWiFi();
            }
        }
        if (modifiedAllSensors && privileged && !forMaintenanceOnly) {
            log("Enabling All sensors");
            batchCommands.add("service call sensor_privacy " + getSensorPrivacyTransactionCode() + " i32 0");
        }
        if (modifiedBatterySaver && privileged && !forMaintenanceOnly) {
            log("Disabling battery saver");
            batchCommands.add("settings put global low_power 0");
        }
        if (modifiedData && privileged) {
            log("Enabling mobile data");
            batchCommands.add("svc data enable");
        }

        if (!batchCommands.isEmpty()) {
            ShellHelper.runRootBatchAsync(getApplicationContext(), batchCommands, (exitCode, stdout, stderr) -> {
                printShellOutput(stdout);
                printShellOutput(stderr);
            });
        }
        if (!forMaintenanceOnly) {
            modifiedAirplane = false;
            modifiedBluetooth = false;
            modifiedGPS = false;
            modifiedWiFi = false;
            modifiedData = false;
            modifiedAllSensors = false;
            modifiedBatterySaver = false;
            wasWiFiTurnedOn = false;
            wasBatterySaverOn = false;
            wasMobileDataTurnedOn = false;
            wasAirplaneOn = false;
            wasBluetoothOn = false;
            wasGPSOn = false;
            wasHotSpotTurnedOn = false;
        }
    }

    public void handleScreenOn(Context context, int time, int delay) {
        log("handleScreenOn (lastKnownState=" + lastKnownState + ")");

        releaseTempWakeLock();
        leaveDozeHandleNetwork(context, false);

        String newDeviceIdleState = getDeviceIdleState();
        if (!newDeviceIdleState.equals("ACTIVE") || !lastKnownState.equals("ACTIVE")) {
            log("Exiting Doze");
            exitDoze(newDeviceIdleState);
        } else {
            log("Cancelling enterDoze() because user turned on screen before "
                    + (ignoreLockscreenTimeout ? delay : time) + "ms elapsed");
            synchronized (scheduleLock) {
                enterDozeFuture = cancelFuture(enterDozeFuture);
            }
            reEnableBlockedAppsAndNotifications();
        }
    }

    private void acquireTempWakeLock(long delayMs) {
        synchronized (wakeLockLock) {
            if (pm == null) {
                return;
            }
            if (tempWakeLock == null) {
                tempWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "forcedoze:tempWakelock");
                tempWakeLock.setReferenceCounted(false);
            }
            long timeoutMs = Math.min(TEMP_WAKELOCK_TIMEOUT_MS, Math.max(30_000L, delayMs + 15_000L));
            log("Acquiring temporary wakelock (ForceDozeTempWakelock) for up to " + timeoutMs + "ms");
            tempWakeLock.acquire(timeoutMs);
        }
    }

    private void releaseTempWakeLock() {
        synchronized (wakeLockLock) {
            if (tempWakeLock != null && tempWakeLock.isHeld()) {
                log("Releasing ForceDozeTempWakelock");
                tempWakeLock.release();
            }
        }
    }

    @Nullable
    private static ScheduledFuture<?> cancelFuture(@Nullable ScheduledFuture<?> future) {
        if (future != null) {
            future.cancel(false);
        }
        return null;
    }

    private void scheduleEnterDozeAfterDelay(@NonNull Context context) {
        int delay = Math.max(0, dozeEnterDelay) * 1000;
        log("Doze delay: " + delay + "ms");
        if (ignoreLockscreenTimeout) {
            if (delay == 0) {
                log("Ignoring lockscreen timeout value and entering Doze immediately");
                enterDoze(context);
            } else {
                log("Waiting for " + delay + "ms and then entering Doze");
                acquireTempWakeLock(delay);
                synchronized (scheduleLock) {
                    enterDozeFuture = cancelFuture(enterDozeFuture);
                    enterDozeFuture = AppExecutors.schedule(
                            () -> enterDoze(context), delay, TimeUnit.MILLISECONDS);
                }
            }
        } else {
            int time = Settings.Secure.getInt(getContentResolver(), "lock_screen_lock_after_timeout", 5000);
            if (time == 0) {
                time = 1000;
            }
            time = time + delay;
            log("Waiting for " + time + "ms and then entering Doze");
            if (time >= 5000) {
                acquireTempWakeLock(time);
            }
            synchronized (scheduleLock) {
                enterDozeFuture = cancelFuture(enterDozeFuture);
                enterDozeFuture = AppExecutors.schedule(
                        () -> enterDoze(context), time, TimeUnit.MILLISECONDS);
            }
        }
    }

    class DozeReceiver extends BroadcastReceiver {

        @Override
        public void onReceive(final Context context, Intent intent) {
            String action = intent != null ? intent.getAction() : null;
            if (action == null) {
                return;
            }

            if (Intent.ACTION_AIRPLANE_MODE_CHANGED.equals(action)) {
                log("airplane mode changed " + Utils.isAirplaneEnabled(getContentResolver()));
            } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                log("UNLOCK received " + waitForUnlock);
                if (waitForUnlock) {
                    int delay = dozeEnterDelay * 1000;
                    int time = Settings.Secure.getInt(getContentResolver(), "lock_screen_lock_after_timeout", 5000);
                    handleScreenOn(context, (time == 0 ? 1000 : time) + delay, delay);
                }
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                log("Screen ON received " + waitForUnlock);
                if (!Utils.isDeviceLocked(context) || !waitForUnlock) {
                    int delay = dozeEnterDelay * 1000;
                    int time = Settings.Secure.getInt(getContentResolver(), "lock_screen_lock_after_timeout", 5000);
                    handleScreenOn(context, (time == 0 ? 1000 : time) + delay, delay);
                }
                restoreBiometricsIfModified(context);
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                log("Screen OFF received");
                if (disableWhenCharging && Utils.isConnectedToCharger(getApplicationContext())) {
                    log("Connected to charger and disableWhenCharging=true, skip entering Doze");
                } else if (Utils.isUserInCommunicationCall(context)) {
                    log("User is in a VOIP call or an audio/video chat, skip entering Doze");
                } else if (Utils.isUserInCall(context)) {
                    log("User is in a phone call, skip entering Doze");
                } else {
                    scheduleEnterDozeAfterDelay(context);
                }
            } else if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
                String newDeviceIdleState = getDeviceIdleState();
                boolean isDozing = "IDLE".equals(newDeviceIdleState)
                        || "IDLE_MAINTENANCE".equals(newDeviceIdleState)
                        || timeEnterDoze > 0
                        || (pm != null && pm.isDeviceIdleMode());
                if (disableWhenCharging && (isDozing || !Utils.isScreenOn(context))) {
                    log("Charger connected, exiting Doze mode (isDozing=" + isDozing + ")");
                    synchronized (scheduleLock) {
                        enterDozeFuture = cancelFuture(enterDozeFuture);
                    }
                    releaseTempWakeLock();
                    leaveDozeHandleNetwork(context, false);
                    restoreBiometricsIfModified(context);
                    if (isDozing) {
                        exitDoze(newDeviceIdleState);
                    } else {
                        reEnableBlockedAppsAndNotifications();
                    }
                }
            } else if (Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
                if (disableWhenCharging && !Utils.isScreenOn(context)) {
                    log("Charger disconnected while screen is off, scheduling Doze entry");
                    if (!Utils.isUserInCommunicationCall(context) && !Utils.isUserInCall(context)) {
                        scheduleEnterDozeAfterDelay(context);
                    }
                }
            } else if (PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action)) {
                if (!Utils.isScreenOn(context)) {
                    log("ACTION_DEVICE_IDLE_MODE_CHANGED received");
                    refreshDeviceIdleState(newState -> {
                        if (Utils.isScreenOn(context)) {
                            return;
                        }
                        lastKnownState = newState;
                        log("Current (Deep) state: " + newState);
                        if ("IDLE_MAINTENANCE".equals(newState)) {
                            if (!maintenance) {
                                log("Device exited Doze for maintenance");
                                if (!disableStats && !Utils.isConnectedToCharger(getApplicationContext())) {
                                    recordDozeStat(
                                            System.currentTimeMillis(),
                                            Utils.getBatteryLevel(getApplicationContext()),
                                            "EXIT_MAINTENANCE");
                                }
                                leaveDozeHandleNetwork(context, true);
                                maintenance = true;
                            }
                        } else if ("IDLE".equals(newState)) {
                            if (maintenance) {
                                log("Device entered Doze after maintenance");
                                if (!disableStats && !Utils.isConnectedToCharger(getApplicationContext())) {
                                    recordDozeStat(
                                            System.currentTimeMillis(),
                                            Utils.getBatteryLevel(getApplicationContext()),
                                            "ENTER_MAINTENANCE");
                                }
                                enterDozeHandleNetwork(context, true);
                                maintenance = false;
                            }
                        }
                    });
                }
            } else if ("android.os.action.LIGHT_DEVICE_IDLE_MODE_CHANGED".equals(action)) {
                if (!Utils.isScreenOn(context)) {
                    log("LIGHT_DEVICE_IDLE_MODE_CHANGED received");
                    refreshDeviceIdleState(newState -> {
                        if (Utils.isScreenOn(context)) {
                            return;
                        }
                        lastKnownState = newState;
                        log("Current (Light) state: " + newState);
                    });
                }
            }
        }
    }
}
