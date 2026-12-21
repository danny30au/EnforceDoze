package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.preference.EditTextPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class DozeTunablesActivity extends AppCompatActivity {

    public static final String TAG = "EnforceDoze";
    private static final Set<String> FLOAT_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            DozeTunableConstants.KEY_LIGHT_IDLE_FACTOR,
            DozeTunableConstants.KEY_IDLE_PENDING_FACTOR,
            DozeTunableConstants.KEY_IDLE_FACTOR,
            DozeTunableConstants.KEY_LOCATION_ACCURACY
    )));

    private boolean suAvailable = false;
    private boolean isShizukuAvailable = false;
    private final String tunableCommand = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            ? "device_config put device_idle"
            : "settings put global device_idle_constants";

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    void updatePrivilegedAvailability(boolean su, boolean shizuku) {
        this.suAvailable = su;
        this.isShizukuAvailable = shizuku;
        invalidateOptionsMenu();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_tunables);
        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.content, new DozeTunablesFragment())
                    .commit();
        }

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        super.onPrepareOptionsMenu(menu);
        MenuItem applyItem = menu.findItem(R.id.action_apply_tunables);
        if (applyItem != null) {
            applyItem.setVisible(suAvailable || isShizukuAvailable);
        }
        return true;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.doze_tunables_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_apply_tunables) {
            applyTunables();
            return true;
        } else if (id == R.id.action_copy_tunables) {
            showCopyTunableDialog();
            return true;
        } else if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public void applyTunables() {
        DozeTunableHandler handler = DozeTunableHandler.getInstance();
        handler.reloadTunables();
        String tunableString = handler.getTunableString();
        log("Setting device_idle_constants=" + tunableString);
        ShellHelper.ResultCallback callback = (exitCode, stdout, stderr) -> {
            printShellOutput(stderr);
            if (exitCode == 0) {
                printShellOutput(stdout);
            } else {
                log("Error occurred while applying device_idle tunables (exitCode=" + exitCode + ")");
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                Toast.makeText(
                        this,
                        exitCode == 0 ? R.string.applied_success_text : R.string.error_text,
                        Toast.LENGTH_SHORT).show();
            });
        };
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ShellHelper.runRootBatchAsync(this, handler.getCommandsList(), callback);
        } else {
            ShellHelper.runRootAsync(getApplicationContext(), tunableCommand + " " + tunableString, callback);
        }
    }

    public void showCopyTunableDialog() {
        DozeTunableHandler handler = DozeTunableHandler.getInstance();
        handler.reloadTunables();
        final String adbCommand;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            adbCommand = "adb shell \"" + String.join(" && ", handler.getCommandsList()) + "\"";
        } else {
            adbCommand = "adb shell " + tunableCommand + " " + handler.getTunableString();
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.adb_command_text))
                .setMessage("You can apply the new values using ADB by running the following command:\n\n" + adbCommand)
                .setPositiveButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                .setNegativeButton(getString(R.string.copy_to_clipboard_button_text), (dialogInterface, i) -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("Copied Tunable k/v string", adbCommand));
                    }
                    dialogInterface.dismiss();
                })
                .show();
    }

    public static void executeCommand(@NonNull Context context, @NonNull final String command) {
        ShellHelper.runRootAsync(context.getApplicationContext(), command, (exitCode, stdout, stderr) -> {
            printShellOutput(stderr);
            if (exitCode == 0) {
                printShellOutput(stdout);
            } else {
                log("Error occurred while executing command (" + command + ")");
            }
        });
    }

    public static void printShellOutput(@Nullable List<String> output) {
        if (output != null && !output.isEmpty()) {
            for (String s : output) {
                log(s);
            }
        }
    }

    public static class DozeTunablesFragment extends PreferenceFragmentCompat {

        private ShizukuHandler shizukuHandler;
        private boolean fragmentSuAvailable = false;
        private boolean fragmentShizukuAvailable = false;
        private Preference noRootBanner;

        private final ShizukuHandler.OnAvailabilityChangeListener shizukuListener = available -> {
            fragmentShizukuAvailable = available;
            notifyHostAndBanner();
        };

        private void configurePreferences(PreferenceGroup group) {
            for (int i = 0; i < group.getPreferenceCount(); i++) {
                Preference pref = group.getPreference(i);
                pref.setIconSpaceReserved(false);
                if (pref instanceof EditTextPreference editTextPref) {
                    boolean isFloat = FLOAT_KEYS.contains(pref.getKey());
                    editTextPref.setOnBindEditTextListener(editText -> {
                        editText.setInputType(isFloat
                                ? (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL)
                                : InputType.TYPE_CLASS_NUMBER);
                        editText.setSelection(editText.getText().length());
                    });
                } else if (pref instanceof PreferenceGroup subGroup) {
                    configurePreferences(subGroup);
                }
            }
        }

        private void notifyHostAndBanner() {
            if (noRootBanner != null) {
                noRootBanner.setVisible(!fragmentSuAvailable && !fragmentShizukuAvailable);
            }
            if (getActivity() instanceof DozeTunablesActivity host) {
                host.updatePrivilegedAvailability(fragmentSuAvailable, fragmentShizukuAvailable);
            }
        }

        @Override
        public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);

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
        public void onCreatePreferences(@Nullable Bundle savedInstanceState, @Nullable String rootKey) {
            addPreferencesFromResource(R.xml.prefs_doze_tunables);
            configurePreferences(getPreferenceScreen());
            Context context = requireContext();
            SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
            noRootBanner = findPreference("tunablesNoRootBanner");

            shizukuHandler = ShizukuHandler.getInstance(context);
            boolean useShizuku = Utils.isShizukuMode(context);
            fragmentShizukuAvailable = false;
            if (useShizuku) {
                shizukuHandler.checkShizukuAvailability();
                shizukuHandler.addAvailabilityChangeListener(shizukuListener);
                fragmentShizukuAvailable = shizukuHandler.isShizukuAvailable();
                log("Shizuku mode enabled, available: " + fragmentShizukuAvailable);
                notifyHostAndBanner();
                if (fragmentShizukuAvailable && !Utils.isSecureSettingsPermissionGranted(context)) {
                    executeCommand(context, "pm grant " + context.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS");
                }
                return;
            }

            fragmentSuAvailable = preferences.getBoolean("isSuAvailable", false);
            notifyHostAndBanner();
        }

        @Override
        public void onDestroy() {
            if (shizukuHandler != null) {
                shizukuHandler.removeAvailabilityChangeListener(shizukuListener);
            }
            super.onDestroy();
        }
    }
}
