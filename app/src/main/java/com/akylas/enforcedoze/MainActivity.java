package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.appcompat.widget.Toolbar;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.preference.PreferenceManager;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.util.List;

public class MainActivity extends AppCompatActivity implements CompoundButton.OnCheckedChangeListener, SharedPreferences.OnSharedPreferenceChangeListener {

    public static final String TAG = "EnforceDoze";
    SharedPreferences settings;
    SharedPreferences.Editor editor;
    boolean isDozeEnabledByOEM = true;
    boolean isSuAvailable = false;
    boolean isShizukuAvailable = false;
    boolean isDozeDisabled = false;
    boolean serviceEnabled = false;
    boolean isDumpPermGranted = false;
    boolean isWriteSecureSettingsPermGranted = false;
    boolean ignoreLockscreenTimeout = true;
    SwitchCompat toggleForceDozeSwitch;
    AlertDialog progressDialog = null;
    TextView textViewStatus;
    CoordinatorLayout coordinatorLayout;
    ShizukuHandler shizukuHandler;
    MaterialButton btnEnableDozeUnsupported;

    private final LocalEvents.Listener updateStateFromTileListener = intent -> {
        log("User toggled the QuickTile, now updating the state in app");
        toggleForceDozeSwitch.setChecked(intent.getBooleanExtra("isActive", false));
    };

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!Boolean.TRUE.equals(granted)) {
                    PreferenceManager.getDefaultSharedPreferences(getApplicationContext())
                            .edit()
                            .putBoolean("showPersistentNotif", false)
                            .apply();
                }
                if (!Utils.isReadPhoneStatePermissionGranted(this)) {
                    requestReadPhoneStatePermission();
                }
            });

    private final ActivityResultLauncher<String> readPhoneStatePermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!Boolean.TRUE.equals(granted)) {
                    PreferenceManager.getDefaultSharedPreferences(getApplicationContext())
                            .edit()
                            .putBoolean("showPersistentNotif", false)
                            .apply();
                }
            });

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    private void updateToggleState() {
        serviceEnabled = settings.getBoolean("serviceEnabled", false);
        toggleForceDozeSwitch.setOnCheckedChangeListener(null);
        toggleForceDozeSwitch.setChecked(serviceEnabled);
        toggleForceDozeSwitch.setOnCheckedChangeListener(this);

        if (serviceEnabled) {
            textViewStatus.setText(R.string.service_active);
        } else {
            textViewStatus.setText(R.string.service_inactive);
        }
        updateHeroCard();
    }

    private void updateHeroCard() {
        MaterialCardView hero = findViewById(R.id.heroCard);
        if (hero == null) return;
        int containerAttr = serviceEnabled
                ? com.google.android.material.R.attr.colorPrimaryContainer
                : com.google.android.material.R.attr.colorSecondaryContainer;
        int onContainerAttr = serviceEnabled
                ? com.google.android.material.R.attr.colorOnPrimaryContainer
                : com.google.android.material.R.attr.colorOnSecondaryContainer;
        hero.setCardBackgroundColor(MaterialColors.getColor(this, containerAttr, 0));
        int onContainer = MaterialColors.getColor(this, onContainerAttr, 0);
        textViewStatus.setTextColor(onContainer);
        toggleForceDozeSwitch.setTextColor(onContainer);
    }

    private void showRootBanner() {
        findViewById(R.id.rootBanner).setVisibility(View.VISIBLE);
        findViewById(R.id.btnRootWorkaround).setOnClickListener(v -> showRootWorkaroundInstructions());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_main);
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        settings = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        isDozeEnabledByOEM = Utils.checkForAutoPowerModesFlag();
        isDozeDisabled = settings.getBoolean("isDozeDisabled", false);
        isSuAvailable = settings.getBoolean("isSuAvailable", false);
        ignoreLockscreenTimeout = settings.getBoolean("ignoreLockscreenTimeout", true);
        toggleForceDozeSwitch = findViewById(R.id.switch1);
        isDumpPermGranted = Utils.isDumpPermissionGranted(getApplicationContext());
        isWriteSecureSettingsPermGranted = Utils.isSecureSettingsPermissionGranted(getApplicationContext());
        textViewStatus = findViewById(R.id.textView2);

        LocalEvents.register(LocalEvents.ACTION_UPDATE_STATE_FROM_TILE, updateStateFromTileListener);
        toggleForceDozeSwitch.setOnCheckedChangeListener(null);

        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, SettingsActivity.class)));
        findViewById(R.id.btnDozeTunables).setOnClickListener(v -> showDozeTunablesActivity());
        findViewById(R.id.btnMoreInfo).setOnClickListener(v -> showMoreInfoDialog());
        findViewById(R.id.btnBatteryStats).setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, DozeBatteryStatsActivity.class)));
        btnEnableDozeUnsupported = findViewById(R.id.btnEnableDozeUnsupported);
        btnEnableDozeUnsupported.setOnClickListener(v -> showEnableDozeOnUnsupportedDeviceDialog());
        updateEnableDozeUnsupportedButton();

        TextView infoText = findViewById(R.id.textView);
        View infoCard = findViewById(R.id.infoCard);
        infoCard.setContentDescription(getString(R.string.info_card_expand_hint));
        infoCard.setOnClickListener(v -> {
            boolean collapsed = infoText.getMaxLines() != Integer.MAX_VALUE;
            infoText.setMaxLines(collapsed ? Integer.MAX_VALUE : 3);
        });

        if (!Utils.isPostNotificationPermissionGranted(this)) {
            requestNotificationPermission();
        } else if (!Utils.isReadPhoneStatePermissionGranted(this)) {
            requestReadPhoneStatePermission();
        }

        updateToggleState();
        toggleForceDozeSwitch.setOnCheckedChangeListener(this);

        shizukuHandler = ShizukuHandler.getInstance(getApplicationContext());
        boolean useShizuku = Utils.isShizukuMode(getApplicationContext());

        if (useShizuku) {
            log("Shizuku mode selected");
            shizukuHandler.checkShizukuAvailability();
            isShizukuAvailable = shizukuHandler.isShizukuAvailable();

            if (!isShizukuAvailable) {
                try {
                    shizukuHandler.requestShizukuPermission();
                } catch (Exception e) {
                    Log.e(TAG, "Failed to request Shizuku permission", e);
                }
            }

            if (!Utils.isDeviceRunningOnN() && isDumpPermGranted) {
                log("android.permission.DUMP already granted and user not on Nougat, skipping setup checks");
                doAfterSuCheckSetup();
            } else if (Utils.isDeviceRunningOnN() && isDumpPermGranted && isWriteSecureSettingsPermGranted) {
                log("android.permission.DUMP & android.permission.WRITE_SECURE_SETTINGS already granted and user on Nougat, skipping setup checks");
                doAfterSuCheckSetup();
            } else if (isShizukuAvailable) {
                log("Shizuku is available, granting permissions");
                Utils.grantPermissionsViaShizuku(getApplicationContext());
                doAfterSuCheckSetup();
            } else {
                log("Shizuku is not available");
                toggleForceDozeSwitch.setChecked(false);
                toggleForceDozeSwitch.setEnabled(false);
                textViewStatus.setText(R.string.service_disabled);
                new MaterialAlertDialogBuilder(this)
                        .setTitle(getString(R.string.error_text))
                        .setMessage(getString(R.string.shizuku_not_available_error))
                        .setPositiveButton(getString(R.string.close_button_text), null)
                        .show();
            }
        } else {
            if (!Utils.isDeviceRunningOnN() && isDumpPermGranted) {
                log("android.permission.DUMP already granted and user not on Nougat, skipping SU check");
                doAfterSuCheckSetup();
            } else if (Utils.isDeviceRunningOnN() && isDumpPermGranted && isWriteSecureSettingsPermGranted) {
                log("android.permission.DUMP & android.permission.WRITE_SECURE_SETTINGS already granted and user on Nougat, skipping SU check");
                doAfterSuCheckSetup();
            } else {
                progressDialog = DialogHelper.showProgressDialog(
                        this,
                        R.string.please_wait_text,
                        R.string.requesting_su_access_text);
                log("Check if SU is available, and request SU permission if it is");
                AppExecutors.runAsync(
                        ShellHelper::checkRootAccess,
                        result -> {
                            DialogHelper.dismissSafely(progressDialog);
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            isSuAvailable = Boolean.TRUE.equals(result);
                            updateEnableDozeUnsupportedButton();
                            log("SU available: " + isSuAvailable);
                            findViewById(R.id.rootBanner).setVisibility(isSuAvailable ? View.GONE : View.VISIBLE);
                            if (isSuAvailable) {
                                log("Phone is rooted and SU permission granted");
                                settings.edit().putBoolean("isSuAvailable", true).apply();
                                if (!Utils.isDumpPermissionGranted(getApplicationContext())) {
                                    log("Granting android.permission.DUMP to com.akylas.enforcedoze");
                                    executeCommand("pm grant com.akylas.enforcedoze android.permission.DUMP");
                                }
                                if (!Utils.isReadPhoneStatePermissionGranted(getApplicationContext())) {
                                    log("Granting android.permission.READ_PHONE_STATE to com.akylas.enforcedoze");
                                    executeCommand("pm grant com.akylas.enforcedoze android.permission.READ_PHONE_STATE");
                                }
                                if (!Utils.isSecureSettingsPermissionGranted(getApplicationContext()) && Utils.isDeviceRunningOnN()) {
                                    log("Granting android.permission.WRITE_SECURE_SETTINGS to com.akylas.enforcedoze");
                                    executeCommand("pm grant com.akylas.enforcedoze android.permission.WRITE_SECURE_SETTINGS");
                                }
                                if (serviceEnabled) {
                                    toggleForceDozeSwitch.setChecked(true);
                                    if (!Utils.isMyServiceRunning(ForceDozeService.class, MainActivity.this)) {
                                        log("Starting ForceDozeService");
                                        Utils.startForceDozeService(MainActivity.this);
                                    } else {
                                        log("Service already running");
                                    }
                                } else {
                                    log("Service not enabled");
                                }
                            } else {
                                log("SU permission denied or not available");
                                toggleForceDozeSwitch.setChecked(false);
                                toggleForceDozeSwitch.setEnabled(false);
                                textViewStatus.setText(R.string.service_disabled);
                                settings.edit().putBoolean("isSuAvailable", false).apply();
                                showRootBanner();
                            }
                        },
                        e -> {
                            DialogHelper.dismissSafely(progressDialog);
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            Log.e(TAG, "Error querying SU: " + e.getMessage());
                            log("SU permission denied or not available");
                            toggleForceDozeSwitch.setChecked(false);
                            toggleForceDozeSwitch.setEnabled(false);
                            textViewStatus.setText(R.string.service_disabled);
                            settings.edit().putBoolean("isSuAvailable", false).apply();
                            showRootBanner();
                        });
            }
        }

        if (Utils.isLockscreenTimeoutValueTooHigh(getContentResolver()) && !ignoreLockscreenTimeout) {
            coordinatorLayout = findViewById(R.id.coordinatorLayout);
            Snackbar.make(coordinatorLayout, R.string.lockscreen_timeout_snackbar_text, Snackbar.LENGTH_INDEFINITE)
                    .setAction(R.string.more_info_text, view -> showLockScreenTimeoutInfoDialog())
                    .setActionTextColor(Color.RED)
                    .show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (settings != null) {
            settings.registerOnSharedPreferenceChangeListener(this);
        }
        isDumpPermGranted = Utils.isDumpPermissionGranted(getApplicationContext());
        updateEnableDozeUnsupportedButton();
        updateToggleState();
        if (!serviceEnabled) {
            Utils.showDisabledNotification(getApplicationContext());
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (settings != null) {
            settings.unregisterOnSharedPreferenceChangeListener(this);
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if ("serviceEnabled".equals(key) || "executionMode".equals(key)) {
            runOnUiThread(this::updateToggleState);
        }
    }

    public void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
    }

    public void requestReadPhoneStatePermission() {
        readPhoneStatePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        DialogHelper.dismissSafely(progressDialog);
        LocalEvents.unregister(LocalEvents.ACTION_UPDATE_STATE_FROM_TILE, updateStateFromTileListener);
        if (shizukuHandler != null) {
            shizukuHandler.removePermissionResultListener();
        }
    }

    public void doAfterSuCheckSetup() {
        if (serviceEnabled) {
            toggleForceDozeSwitch.setChecked(true);
            textViewStatus.setText(R.string.service_active);
            if (!Utils.isMyServiceRunning(ForceDozeService.class, MainActivity.this)) {
                log("Starting ForceDozeService");
                Utils.startForceDozeService(this);
            } else {
                log("Service already running");
            }
            boolean useShizuku = Utils.isShizukuMode(getApplicationContext());
            if (isSuAvailable || (useShizuku && isShizukuAvailable)) {
                executeCommand("chmod 664 /data/data/com.akylas.enforcedoze/shared_prefs/com.akylas.enforcedoze_preferences.xml");
                executeCommand("chmod 755 /data/data/com.akylas.enforcedoze/shared_prefs");
            }
        } else {
            textViewStatus.setText(R.string.service_inactive);
            log("Service not enabled");
        }
    }

    private void updateEnableDozeUnsupportedButton() {
        if (btnEnableDozeUnsupported == null) return;
        boolean unsupported = !isDozeEnabledByOEM && !(Utils.isDeviceRunningOnN() && !isSuAvailable);
        btnEnableDozeUnsupported.setVisibility(unsupported ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onCheckedChanged(CompoundButton compoundButton, boolean isChecked) {
        editor = settings.edit();
        editor.putBoolean("serviceEnabled", isChecked);
        editor.apply();
        serviceEnabled = isChecked;
        if (isChecked) {
            textViewStatus.setText(R.string.service_active);
            if (!Utils.isMyServiceRunning(ForceDozeService.class, MainActivity.this)) {
                log("Enabling ForceDoze");
                Utils.startForceDozeService(MainActivity.this);
            }
            showForceDozeActiveDialog();
        } else {
            textViewStatus.setText(R.string.service_inactive);
            if (Utils.isMyServiceRunning(ForceDozeService.class, MainActivity.this)) {
                log("Disabling ForceDoze");
                Utils.stopForceDozeService(MainActivity.this);
            }
        }
        updateHeroCard();

        if (Utils.isDeviceRunningOnN()) {
            TileService.requestListeningState(this, new ComponentName(this, ForceDozeTileService.class.getName()));
        }
    }

    public void showDozeTunablesActivity() {
        if (serviceEnabled) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Warning")
                    .setMessage("Modified Doze tunables will be overridden when not using root, as ForceDoze overrides Doze tunables by default in order to put your device immediately into Doze mode.\n\nAre you sure you want to continue?")
                    .setPositiveButton(getString(R.string.yes_button_text), (dialogInterface, i) -> {
                        dialogInterface.dismiss();
                        startActivity(new Intent(MainActivity.this, DozeTunablesActivity.class));
                    })
                    .setNegativeButton(getString(R.string.no_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                    .show();
        } else {
            startActivity(new Intent(MainActivity.this, DozeTunablesActivity.class));
        }
    }

    public void showEnableDozeOnUnsupportedDeviceDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.doze_unsupported_more_info_title))
                .setMessage(getString(R.string.doze_unsupported_more_info))
                .setPositiveButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                .setNegativeButton(getString(R.string.enable_doze_button_text), (dialogInterface, i) -> {
                    executeCommand("setprop persist.sys.doze_powersave true");
                    if (Utils.isDeviceRunningOnN() && isSuAvailable) {
                        executeCommandWithRoot("dumpsys deviceidle disable all");
                        executeCommandWithRoot("dumpsys deviceidle enable all");
                    } else if (!Utils.isDeviceRunningOnN()) {
                        executeCommand("dumpsys deviceidle disable");
                        executeCommand("dumpsys deviceidle enable");
                    }
                    dialogInterface.dismiss();
                })
                .show();
    }

    public void showRootWorkaroundInstructions() {
        View customAlertDialogView = LayoutInflater.from(this)
                .inflate(R.layout.non_root_workaround, null, false);

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.no_root_workaround_dialog_title))
                .setView(customAlertDialogView)
                .setMessage(getString(R.string.no_root_workaround_dialog_text))
                .setPositiveButton(getString(R.string.okay_button_text), null);

        customAlertDialogView.findViewById(R.id.copyBtn1).setOnClickListener(v ->
                copyTextToClipboard(((TextView) customAlertDialogView.findViewById(R.id.commandTxt1)).getText()));
        customAlertDialogView.findViewById(R.id.copyBtn2).setOnClickListener(v ->
                copyTextToClipboard(((TextView) customAlertDialogView.findViewById(R.id.commandTxt2)).getText()));
        customAlertDialogView.findViewById(R.id.shareBtn1).setOnClickListener(v ->
                shareCommandText(((TextView) customAlertDialogView.findViewById(R.id.commandTxt1)).getText()));
        customAlertDialogView.findViewById(R.id.shareBtn2).setOnClickListener(v ->
                shareCommandText(((TextView) customAlertDialogView.findViewById(R.id.commandTxt2)).getText()));

        builder.show();
    }

    private void copyTextToClipboard(CharSequence command) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Copied text", command));
        }
    }

    private void shareCommandText(CharSequence command) {
        Intent sendIntent = new Intent(Intent.ACTION_SEND);
        sendIntent.putExtra(Intent.EXTRA_TEXT, command);
        sendIntent.setType("text/plain");
        startActivity(sendIntent);
    }

    public void showLockScreenTimeoutInfoDialog() {
        float timeoutMinutes = Utils.getLockscreenTimeoutValue(getContentResolver());
        String lockscreenTimeout = timeoutMinutes < 1.0f
                ? (timeoutMinutes * 60.0f) + " seconds & 0"
                : Float.toString(timeoutMinutes);
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.lockscreen_timeout_dialog_title))
                .setMessage(getString(R.string.lockscreen_timeout_dialog_text_p1) + lockscreenTimeout + getString(R.string.lockscreen_timeout_dialog_text_p2) +
                        getString(R.string.lockscreen_timeout_dialog_text_p3) + lockscreenTimeout + getString(R.string.lockscreen_timeout_dialog_text_p4) +
                        getString(R.string.lockscreen_timeout_dialog_text_p5) + lockscreenTimeout + getString(R.string.lockscreen_timeout_dialog_text_p6))
                .setPositiveButton(getString(R.string.okay_button_text), null)
                .setNegativeButton(getString(R.string.open_security_settings_button_text), (dialogInterface, i) -> {
                    dialogInterface.dismiss();
                    startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
                })
                .show();
    }

    public void showMoreInfoDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.more_info_text))
                .setMessage(getString(R.string.how_doze_works_dialog_text))
                .setPositiveButton(getString(R.string.okay_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                .show();
    }

    public void showForceDozeActiveDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.forcedoze_active_dialog_title))
                .setMessage(getString(R.string.forcedoze_active_dialog_text))
                .setPositiveButton(getString(R.string.okay_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                .show();
    }

    public void executeCommand(final String command) {
        boolean useShizuku = Utils.isShizukuMode(getApplicationContext());
        if (useShizuku && isShizukuAvailable) {
            shizukuHandler.executeCommand(command, (commandCode, exitCode, stdout, stderr) ->
                    printShellOutput(stdout), true);
        } else if (isSuAvailable) {
            executeCommandWithRoot(command);
        } else {
            executeCommandWithoutRoot(command);
        }
    }

    public void executeCommandWithRoot(final String command) {
        ShellHelper.runRootAsync(getApplicationContext(), command, (exitCode, stdout, stderr) ->
                printShellOutput(stdout));
    }

    public void executeCommandWithoutRoot(final String command) {
        ShellHelper.runNonRootAsync(getApplicationContext(), command, (exitCode, stdout, stderr) ->
                printShellOutput(stdout));
    }

    public void printShellOutput(List<String> output) {
        if (output != null && !output.isEmpty()) {
            for (String s : output) {
                log(s);
            }
        }
    }
}
