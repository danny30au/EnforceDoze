package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.Manifest;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.MenuItem;
import android.view.View;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.DialogFragment;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceManager;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.jakewharton.processphoenix.ProcessPhoenix;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class SettingsActivity extends AppCompatActivity implements PreferenceFragmentCompat.OnPreferenceStartScreenCallback {

    public static final String TAG = "EnforceDoze";

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_settings);
        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.settings, new SettingsFragment())
                    .commit();
        }
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
    }

    @Override
    public boolean onPreferenceStartScreen(@NonNull PreferenceFragmentCompat caller, @NonNull PreferenceScreen pref) {
        SettingsFragment fragment = SettingsFragment.newInstance(pref.getKey());
        getSupportFragmentManager()
                .beginTransaction()
                .setCustomAnimations(R.anim.settings_enter, R.anim.settings_exit, R.anim.settings_pop_enter, R.anim.settings_pop_exit)
                .replace(R.id.settings, fragment)
                .addToBackStack(pref.getKey())
                .commit();
        return true;
    }

    public static void reloadSettings(Context context) {
        if (context != null && Utils.isMyServiceRunning(ForceDozeService.class, context)) {
            LocalEvents.send(LocalEvents.ACTION_RELOAD_SETTINGS);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        reloadSettings(this);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            if (getSupportFragmentManager().getBackStackEntryCount() > 0) {
                getSupportFragmentManager().popBackStack();
            } else {
                getOnBackPressedDispatcher().onBackPressed();
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public static class SettingsFragment extends PreferenceFragmentCompat implements SharedPreferences.OnSharedPreferenceChangeListener {

        private static final Set<String> IGNORED_RELOAD_KEYS = Collections.singleton("dozeUsageDataAdvanced");

        private boolean isSuAvailable = false;
        private boolean isShizukuAvailable = false;
        private ShizukuHandler shizukuHandler;
        private SharedPreferences sharedPreferences;
        private AlertDialog progressDialog;

        private final ShizukuHandler.OnAvailabilityChangeListener shizukuListener = available -> {
            isShizukuAvailable = available;
            toggleRootFeatures(isShizukuAvailable || isSuAvailable);
        };

        private final ActivityResultLauncher<String> notificationPermissionLauncher =
                registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                    Preference showPersistentNotif = findPreference("showPersistentNotif");
                    if (showPersistentNotif == null) return;
                    if (Boolean.TRUE.equals(granted)) {
                        showPersistentNotif.setEnabled(true);
                    } else {
                        showPersistentNotif.setEnabled(false);
                        Context ctx = getContext();
                        if (ctx != null) {
                            PreferenceManager.getDefaultSharedPreferences(ctx)
                                    .edit()
                                    .putBoolean("showPersistentNotif", false)
                                    .apply();
                        }
                    }
                });

        public static SettingsFragment newInstance(String rootKey) {
            SettingsFragment fragment = new SettingsFragment();
            Bundle args = new Bundle();
            args.putString(ARG_PREFERENCE_ROOT, rootKey);
            fragment.setArguments(args);
            return fragment;
        }

        private static Drawable tintedIcon(Drawable icon, int tint) {
            Drawable wrapped = DrawableCompat.wrap(icon.mutate());
            DrawableCompat.setTint(wrapped, tint);
            return wrapped;
        }

        private void removeIconSpace(PreferenceGroup group) {
            int tint = MaterialColors.getColor(requireContext(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0);
            for (int i = 0; i < group.getPreferenceCount(); i++) {
                Preference pref = group.getPreference(i);
                pref.setIconSpaceReserved(false);
                if (pref.getIcon() != null && !"sponsorProject".equals(pref.getKey())) {
                    pref.setIcon(tintedIcon(pref.getIcon(), tint));
                }
                if (pref instanceof PreferenceGroup subGroup) {
                    removeIconSpace(subGroup);
                }
            }
        }

        @Override
        public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            view.setBackgroundColor(MaterialColors.getColor(view, android.R.attr.colorBackground));

            ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
                RecyclerView recyclerView = v.findViewById(androidx.preference.R.id.recycler_view);
                if (recyclerView != null) {
                    int bottomInset = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
                    recyclerView.setPadding(
                            recyclerView.getPaddingLeft(),
                            recyclerView.getPaddingTop(),
                            recyclerView.getPaddingRight(),
                            bottomInset);
                    recyclerView.setClipToPadding(false);
                }
                return insets;
            });
        }

        @Override
        public void onDisplayPreferenceDialog(@NonNull Preference preference) {
            if (preference instanceof ListPreference listPreference) {
                showListPreferenceDialog(listPreference);
            } else {
                super.onDisplayPreferenceDialog(preference);
            }
        }

        @SuppressWarnings("deprecation")
        private void showListPreferenceDialog(ListPreference preference) {
            DialogFragment dialogFragment = new MaterialListPreference();
            Bundle bundle = new Bundle(1);
            bundle.putString("key", preference.getKey());
            dialogFragment.setArguments(bundle);
            // Required by androidx.preference:preference:1.2.1 PreferenceDialogFragmentCompat
            dialogFragment.setTargetFragment(this, 0);
            dialogFragment.show(getParentFragmentManager(), "androidx.preference.PreferenceFragment.DIALOG");
        }

        private void updateRootSummaries() {
            if (getPreferenceScreen() == null || (getArguments() != null && getArguments().getString(ARG_PREFERENCE_ROOT) != null)) {
                return;
            }
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());

            Preference general = findPreference("generalSettings");
            ListPreference mode = findPreference("executionMode");
            if (general != null && mode != null && mode.getEntry() != null) {
                general.setSummary(getString(R.string.settings_summary_execution_mode, mode.getEntry()));
            }

            Preference scheduling = findPreference("schedulingSettings");
            if (scheduling != null) {
                List<String> parts = new ArrayList<>();
                int delay = prefs.getInt("dozeEnterDelay", 0);
                if (delay > 0) {
                    String value = delay % 60 == 0
                            ? getString(R.string.stats_duration_minutes, delay / 60)
                            : delay < 60
                            ? getString(R.string.duration_seconds_short, delay)
                            : getString(R.string.stats_duration_minutes, delay / 60) + " " + getString(R.string.duration_seconds_short, delay % 60);
                    parts.add(getString(R.string.settings_summary_delay, value));
                }
                int periods = getSortedCustomDozePeriods(prefs).size();
                if (periods > 0) {
                    parts.add(getString(R.string.settings_summary_periods, periods));
                }
                scheduling.setSummary(parts.isEmpty()
                        ? getString(R.string.settings_scheduling_summary)
                        : TextUtils.join(" · ", parts));
            }
        }

        @Override
        public void onResume() {
            super.onResume();
            updateRootSummaries();
            AppCompatActivity activity = (AppCompatActivity) getActivity();
            if (activity != null && activity.getSupportActionBar() != null) {
                CharSequence title = getPreferenceScreen() != null ? getPreferenceScreen().getTitle() : null;
                if (title != null) {
                    activity.getSupportActionBar().setTitle(title);
                } else {
                    activity.getSupportActionBar().setTitle(R.string.settings_menu_item);
                }
            }
        }

        @Override
        public void onDestroy() {
            DialogHelper.dismissSafely(progressDialog);
            if (sharedPreferences != null) {
                sharedPreferences.unregisterOnSharedPreferenceChangeListener(this);
            }
            if (shizukuHandler != null) {
                shizukuHandler.removeAvailabilityChangeListener(shizukuListener);
            }
            super.onDestroy();
        }

        private void initializeShizuku() {
            shizukuHandler.checkShizukuAvailability();
            shizukuHandler.addAvailabilityChangeListener(shizukuListener);
            isShizukuAvailable = shizukuHandler.isShizukuAvailable();
            log("Shizuku mode enabled, available: " + isShizukuAvailable);
        }

        @Override
        public void onCreatePreferences(@Nullable Bundle savedInstanceState, String rootKey) {
            Context context = requireContext();
            sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context);
            isSuAvailable = sharedPreferences.getBoolean("isSuAvailable", false);

            shizukuHandler = ShizukuHandler.getInstance(context);
            boolean useShizuku = Utils.isShizukuMode(context);
            isShizukuAvailable = false;
            if (useShizuku) {
                initializeShizuku();
            }

            setPreferencesFromResource(R.xml.prefs, rootKey);
            removeIconSpace(getPreferenceScreen());
            sharedPreferences.registerOnSharedPreferenceChangeListener(this);

            if (useShizuku) {
                toggleRootFeatures(isShizukuAvailable);
            } else {
                AppExecutors.runAsync(
                        ShellHelper::checkRootAccess,
                        hasRoot -> {
                            isSuAvailable = Boolean.TRUE.equals(hasRoot);
                            toggleRootFeatures(isSuAvailable || isShizukuAvailable);
                        },
                        e -> {
                            isSuAvailable = false;
                            toggleRootFeatures(isShizukuAvailable);
                        });
            }

            Preference sponsorPref = findPreference("sponsorProject");
            if (sponsorPref != null) {
                sponsorPref.setOnPreferenceClickListener(preference -> {
                    Utils.openUrl(requireActivity(), "https://github.com/sponsors/farfromrefug");
                    return true;
                });
            }

            Preference showPersistentNotif = findPreference("showPersistentNotif");
            if (showPersistentNotif != null) {
                showPersistentNotif.setOnPreferenceChangeListener((preference, value) -> {
                    if ((boolean) value && !Utils.isPostNotificationPermissionGranted(requireContext())) {
                        requestNotificationPermission();
                        return false;
                    }
                    return true;
                });
            }

            // Side effects for executionMode changes run in onSharedPreferenceChanged after persistence.

            SwitchPreferenceCompat autoRotateFixPref = findPreference("autoRotateAndBrightnessFix");
            if (autoRotateFixPref != null) {
                autoRotateFixPref.setOnPreferenceChangeListener((preference, o) -> {
                    if (!Utils.isWriteSettingsPermissionGranted(requireContext())) {
                        requestWriteSettingsPermission();
                        return false;
                    }
                    return true;
                });
            }

            Preference turnOffDataInDoze = findPreference("turnOffDataInDoze");
            Preference dozeNotificationBlocklist = findPreference("blacklistAppNotifications");
            Preference dozeAppBlocklist = findPreference("blacklistApps");
            Preference turnOffBluetoothInDoze = findPreference("turnOffBluetoothInDoze");
            Preference turnOffGPSInDoze = findPreference("turnOffGPSInDoze");

            if (turnOffDataInDoze != null) {
                turnOffDataInDoze.setEnabled(false);
                turnOffDataInDoze.setOnPreferenceChangeListener((preference, o) -> {
                    final boolean newValue = (boolean) o;
                    if (!newValue) {
                        return true;
                    }
                    if (isSuAvailable || isShizukuAvailable) {
                        String pkg = requireContext().getPackageName();
                        log("Granting android.permission.READ_PHONE_STATE to " + pkg);
                        executeCommand("pm grant " + pkg + " android.permission.READ_PHONE_STATE");
                        return true;
                    } else {
                        log("SU permission denied or not available");
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(getString(R.string.error_text))
                                .setMessage(getString(R.string.su_perm_denied_msg))
                                .setPositiveButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                                .show();
                        return false;
                    }
                });
            }
            if (dozeNotificationBlocklist != null) {
                dozeNotificationBlocklist.setEnabled(false);
            }
            if (dozeAppBlocklist != null) {
                dozeAppBlocklist.setEnabled(false);
            }
            if (turnOffBluetoothInDoze != null) {
                turnOffBluetoothInDoze.setEnabled(false);
            }
            if (turnOffGPSInDoze != null) {
                turnOffGPSInDoze.setEnabled(false);
            }

            Preference whitelistMusicAppNetwork = findPreference("whitelistMusicAppNetwork");
            if (whitelistMusicAppNetwork != null) {
                whitelistMusicAppNetwork.setOnPreferenceChangeListener((preference, o) -> {
                    final boolean newValue = (boolean) o;
                    if (newValue && NotificationService.Companion.getInstance() == null) {
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(getString(R.string.notifications_permission))
                                .setMessage(getString(R.string.notifications_permission_explanation))
                                .setPositiveButton(getString(R.string.open_button_text), (dialogInterface, i) -> {
                                    Intent settingsIntent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                    settingsIntent.putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().getPackageName());
                                    try {
                                        startActivity(settingsIntent);
                                    } catch (ActivityNotFoundException e) {
                                        log("Notification listener settings unavailable: " + e.getMessage());
                                    }
                                    dialogInterface.dismiss();
                                })
                                .show();
                    }
                    return true;
                });
            }

            Preference whitelistCurrentApp = findPreference("whitelistCurrentApp");
            if (whitelistCurrentApp != null) {
                whitelistCurrentApp.setOnPreferenceChangeListener((preference, o) -> {
                    final boolean newValue = (boolean) o;
                    if (newValue && !isSuAvailable && !Utils.isUsageStatsPermissionGranted(requireContext())) {
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(getString(R.string.usage_access_permission))
                                .setMessage(getString(R.string.usage_access_explanation))
                                .setPositiveButton(getString(R.string.open_button_text), (dialogInterface, i) -> {
                                    Intent usageIntent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                        usageIntent.setData(Uri.parse("package:" + requireContext().getPackageName()));
                                    }
                                    try {
                                        startActivity(usageIntent);
                                    } catch (ActivityNotFoundException e) {
                                        try {
                                            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                                        } catch (ActivityNotFoundException ex) {
                                            log("Usage access settings unavailable: " + ex.getMessage());
                                        }
                                    }
                                    dialogInterface.dismiss();
                                })
                                .show();
                    }
                    return true;
                });
            }

            toggleRootFeatures(isSuAvailable || isShizukuAvailable);

            Preference dozeDelay = findPreference("dozeEnterDelay");
            if (dozeDelay != null) {
                dozeDelay.setOnPreferenceChangeListener((preference, o) -> {
                    int delay = (int) o;
                    if (delay >= 5 * 60) {
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(getString(R.string.doze_delay_warning_dialog_title))
                                .setMessage(getString(R.string.doze_delay_warning_dialog_text))
                                .setPositiveButton(getString(R.string.okay_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                                .show();
                    }
                    return true;
                });
            }

            Preference customDozePeriods = findPreference("customDozePeriods");
            if (customDozePeriods != null) {
                updateCustomDozePeriodsSummary(customDozePeriods, sharedPreferences);
                customDozePeriods.setOnPreferenceClickListener(preference -> {
                    showCustomDozePeriodsDialog(sharedPreferences, customDozePeriods);
                    return true;
                });
            }

            Preference resetForceDozePref = findPreference("resetForceDoze");
            if (resetForceDozePref != null) {
                resetForceDozePref.setOnPreferenceClickListener(preference -> {
                    new MaterialAlertDialogBuilder(requireContext())
                            .setTitle(getString(R.string.forcedoze_reset_initial_dialog_title))
                            .setMessage(getString(R.string.forcedoze_reset_initial_dialog_text))
                            .setPositiveButton(getString(R.string.yes_button_text), (dialogInterface, i) -> {
                                dialogInterface.dismiss();
                                resetForceDoze();
                            })
                            .setNegativeButton(getString(R.string.no_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                            .show();
                    return true;
                });
            }

            Preference clearDozeStats = findPreference("resetDozeStats");
            if (clearDozeStats != null) {
                clearDozeStats.setOnPreferenceClickListener(preference -> {
                    Context appContext = requireContext().getApplicationContext();
                    progressDialog = DialogHelper.showProgressDialog(
                            requireContext(),
                            R.string.please_wait_text,
                            R.string.clearing_doze_stats_text);
                    AppExecutors.runAsync(
                            () -> {
                                log("Clearing Doze stats");
                                return PreferenceManager.getDefaultSharedPreferences(appContext)
                                        .edit()
                                        .remove("dozeUsageDataAdvanced")
                                        .commit();
                            },
                            result -> {
                                DialogHelper.dismissSafely(progressDialog);
                                if (Boolean.TRUE.equals(result)) {
                                    log("Doze stats successfully cleared");
                                    reloadSettings(appContext);
                                    if (isAdded() && getContext() != null) {
                                        new MaterialAlertDialogBuilder(getContext())
                                                .setTitle(getString(R.string.cleared_text))
                                                .setMessage(getString(R.string.doze_battery_stats_clear_msg))
                                                .setPositiveButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                                                .show();
                                    }
                                }
                            },
                            e -> {
                                DialogHelper.dismissSafely(progressDialog);
                                Log.e(TAG, "Error clearing Doze stats: " + e.getMessage());
                            });
                    return true;
                });
            }
        }

        public void requestWriteSettingsPermission() {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(getString(R.string.auto_rotate_brightness_fix_dialog_title))
                    .setMessage(getString(R.string.auto_rotate_brightness_fix_dialog_text))
                    .setPositiveButton(getString(R.string.authorize_button_text), (dialogInterface, i) -> {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
                        intent.setData(Uri.parse("package:" + requireContext().getPackageName()));
                        try {
                            startActivity(intent);
                        } catch (ActivityNotFoundException e) {
                            log("Write settings screen unavailable: " + e.getMessage());
                        }
                    })
                    .setNegativeButton(getString(R.string.deny_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                    .show();
        }

        private void showCustomDozePeriodsDialog(SharedPreferences sharedPreferences, Preference preference) {
            ArrayList<String> periods = getSortedCustomDozePeriods(sharedPreferences);
            ArrayList<String> items = new ArrayList<>(periods);
            items.add(getString(R.string.add_custom_doze_period_button));

            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(getString(R.string.custom_doze_periods_setting_title))
                    .setItems(items.toArray(new String[0]), (dialogInterface, which) -> {
                        dialogInterface.dismiss();
                        if (which == periods.size()) {
                            showStartTimePicker(sharedPreferences, preference);
                        } else {
                            showRemoveCustomDozePeriodDialog(sharedPreferences, preference, periods.get(which));
                        }
                    })
                    .setNegativeButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                    .show();
        }

        private void showRemoveCustomDozePeriodDialog(SharedPreferences sharedPreferences, Preference preference, String period) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(period)
                    .setMessage(getString(R.string.remove_custom_doze_period_dialog_text))
                    .setPositiveButton(getString(R.string.remove_menu_item), (dialogInterface, i) -> {
                        ArrayList<String> periods = getSortedCustomDozePeriods(sharedPreferences);
                        periods.remove(period);
                        saveCustomDozePeriods(sharedPreferences, preference, periods);
                        dialogInterface.dismiss();
                    })
                    .setNegativeButton(getString(R.string.no_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                    .show();
        }

        private void showStartTimePicker(SharedPreferences sharedPreferences, Preference preference) {
            TimePickerDialog dialog = new TimePickerDialog(requireContext(), (view, hourOfDay, minute) ->
                    showEndTimePicker(sharedPreferences, preference, hourOfDay, minute), 22, 0, true);
            dialog.setTitle(getString(R.string.custom_doze_period_start_title));
            dialog.show();
        }

        private void showEndTimePicker(SharedPreferences sharedPreferences, Preference preference, int startHour, int startMinute) {
            TimePickerDialog dialog = new TimePickerDialog(requireContext(), (view, hourOfDay, minute) -> {
                int start = startHour * 60 + startMinute;
                int end = hourOfDay * 60 + minute;
                if (start == end) {
                    new MaterialAlertDialogBuilder(requireContext())
                            .setTitle(getString(R.string.error_text))
                            .setMessage(getString(R.string.custom_doze_period_same_time_error))
                            .setPositiveButton(getString(R.string.okay_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                            .show();
                    return;
                }

                String newPeriod = formatTime(startHour, startMinute) + "-" + formatTime(hourOfDay, minute);
                ArrayList<String> periods = getSortedCustomDozePeriods(sharedPreferences);
                if (!periods.contains(newPeriod)) {
                    periods.add(newPeriod);
                    saveCustomDozePeriods(sharedPreferences, preference, periods);
                }
            }, 7, 0, true);
            dialog.setTitle(getString(R.string.custom_doze_period_end_title));
            dialog.show();
        }

        private ArrayList<String> getSortedCustomDozePeriods(SharedPreferences sharedPreferences) {
            Set<String> periodSet = sharedPreferences.getStringSet("customDozePeriods", Collections.emptySet());
            ArrayList<String> periods = new ArrayList<>(periodSet);
            Collections.sort(periods);
            return periods;
        }

        private void saveCustomDozePeriods(SharedPreferences sharedPreferences, Preference preference, ArrayList<String> periods) {
            sharedPreferences.edit()
                    .putStringSet("customDozePeriods", new LinkedHashSet<>(periods))
                    .apply();
            updateCustomDozePeriodsSummary(preference, sharedPreferences);
            Utils.scheduleNextCustomDozePeriodBoundary(requireContext());
            reloadSettings(requireContext());
        }

        private void updateCustomDozePeriodsSummary(Preference preference, SharedPreferences sharedPreferences) {
            if (preference == null) {
                return;
            }
            ArrayList<String> periods = getSortedCustomDozePeriods(sharedPreferences);
            if (periods.isEmpty()) {
                preference.setSummary(getString(R.string.custom_doze_periods_setting_summary_empty));
            } else {
                preference.setSummary(getString(R.string.custom_doze_periods_setting_summary, TextUtils.join(", ", periods)));
            }
        }

        private String formatTime(int hour, int minute) {
            return String.format(Locale.US, "%02d:%02d", hour, minute);
        }

        public void requestNotificationPermission() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            }
        }

        public void resetForceDoze() {
            Context context = requireContext();
            Context appContext = context.getApplicationContext();
            String pkg = context.getPackageName();
            log("Starting ForceDoze reset procedure");
            if (Utils.isMyServiceRunning(ForceDozeService.class, context)) {
                log("Stopping ForceDozeService");
                Utils.stopForceDozeService(context);
            }
            List<String> resetCommands = Arrays.asList(
                    "dumpsys sensorservice enable",
                    "dumpsys deviceidle disable all",
                    "dumpsys deviceidle enable all",
                    "pm revoke " + pkg + " android.permission.DUMP",
                    "pm revoke " + pkg + " android.permission.READ_LOGS",
                    "pm revoke " + pkg + " android.permission.READ_PHONE_STATE",
                    "pm revoke " + pkg + " android.permission.WRITE_SECURE_SETTINGS"
            );
            Runnable finishReset = () -> AppExecutors.runOnMain(() -> {
                log("Resetting app preferences");
                PreferenceManager.getDefaultSharedPreferences(appContext).edit().clear().apply();
                log("ForceDoze reset procedure complete");
                if (!isAdded() || getContext() == null) {
                    return;
                }
                Context dialogContext = getContext();
                new MaterialAlertDialogBuilder(dialogContext)
                        .setTitle(getString(R.string.reset_complete_dialog_title))
                        .setMessage(getString(R.string.reset_complete_dialog_text))
                        .setPositiveButton(getString(R.string.okay_button_text), (dialogInterface, i) -> {
                            dialogInterface.dismiss();
                            ProcessPhoenix.triggerRebirth(appContext);
                        })
                        .show();
            });
            if (isSuAvailable || isShizukuAvailable) {
                ShellHelper.runRootBatchAsync(appContext, resetCommands, (exitCode, stdout, stderr) -> {
                    printShellOutput(stdout);
                    printShellOutput(stderr);
                    finishReset.run();
                });
            } else {
                ShellHelper.runNonRootBatchAsync(appContext, resetCommands, (exitCode, stdout, stderr) -> {
                    printShellOutput(stdout);
                    printShellOutput(stderr);
                    finishReset.run();
                });
            }
        }

        private void setPreferenceState(Preference pref, boolean enabled, int summaryResId) {
            if (pref == null) return;
            pref.setEnabled(enabled);
            pref.setSummary(getString(summaryResId));
        }

        public void toggleRootFeatures(final boolean enabled) {
            AppExecutors.runOnMain(() -> {
                if (!isAdded() || getContext() == null) {
                    return;
                }
                setPreferenceState(findPreference("turnOffDataInDoze"), enabled, R.string.disable_data_during_doze_setting_summary);
                setPreferenceState(findPreference("blacklistAppNotifications"), enabled, R.string.notif_blocklist_setting_summary);
                setPreferenceState(findPreference("blacklistApps"), enabled, R.string.app_blocklist_setting_summary);
                setPreferenceState(findPreference("turnOffAllSensorsInDoze"), enabled, R.string.disable_all_sensors_setting_summary);
                setPreferenceState(findPreference("turnOnBatterySaverInDoze"), enabled, R.string.enable_battery_saver_setting_summary);
                setPreferenceState(findPreference("turnOffBiometricsInDoze"), enabled, R.string.disable_biometrics_setting_summary);
                setPreferenceState(findPreference("turnOnAirplaneInDoze"), enabled, R.string.enable_airplane_setting_summary);
                setPreferenceState(findPreference("turnOffBluetoothInDoze"), enabled, R.string.disable_bluetooth_setting_summary);
                setPreferenceState(findPreference("turnOffGPSInDoze"), enabled, R.string.disable_gps_setting_summary);
                setPreferenceState(findPreference("whitelistAppsFromDozeMode"), enabled,
                        enabled ? R.string.whitelist_apps_setting_summary : R.string.root_required_text);
                Preference rootBanner = findPreference("rootNeededBanner");
                if (rootBanner != null) {
                    rootBanner.setVisible(!enabled);
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setPreferenceState(findPreference("turnOffWiFiInDoze"), enabled, R.string.disable_wifi_during_doze_setting_summary);
                }
            });
        }

        public void executeCommand(final String command) {
            Context ctx = getContext();
            if (ctx == null) return;
            if (isSuAvailable || isShizukuAvailable) {
                ShellHelper.runRootAsync(ctx, command, (exitCode, stdout, stderr) -> printShellOutput(stdout));
            } else {
                ShellHelper.runNonRootAsync(ctx, command, (exitCode, stdout, stderr) -> printShellOutput(stdout));
            }
        }

        public void printShellOutput(List<String> output) {
            if (output != null && !output.isEmpty()) {
                for (String s : output) {
                    log(s);
                }
            }
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences prefs, @Nullable String key) {
            if (!isAdded() || (key != null && IGNORED_RELOAD_KEYS.contains(key))) {
                return;
            }
            Context ctx = getContext();
            if ("executionMode".equals(key) && ctx != null) {
                if (Utils.isShizukuMode(ctx)) {
                    initializeShizuku();
                    ShizukuHandler.getInstance(ctx).requestShizukuPermission();
                    if (isShizukuAvailable) {
                        Utils.grantPermissionsViaShizuku(ctx);
                    }
                    toggleRootFeatures(isShizukuAvailable);
                } else {
                    toggleRootFeatures(isSuAvailable);
                    if (!isSuAvailable) {
                        AppExecutors.runAsync(
                                ShellHelper::checkRootAccess,
                                hasRoot -> {
                                    isSuAvailable = Boolean.TRUE.equals(hasRoot);
                                    toggleRootFeatures(isSuAvailable);
                                },
                                e -> {
                                    isSuAvailable = false;
                                    toggleRootFeatures(false);
                                });
                    }
                }
                if (prefs.getBoolean("serviceEnabled", false)) {
                    Utils.stopForceDozeService(ctx);
                    Utils.startForceDozeService(ctx);
                }
                return;
            }
            if ("customDozePeriods".equals(key)) {
                updateCustomDozePeriodsSummary(findPreference("customDozePeriods"), prefs);
            }
            if (getActivity() != null) {
                reloadSettings(getActivity());
            }
        }
    }
}
