package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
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
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceManager;
import androidx.preference.PreferenceScreen;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

public class DozeTunablesActivity extends AppCompatActivity {

    public static final String TAG = "EnforceDoze";
    public static boolean suAvailable = false;
    static boolean isShizukuAvailable = false;
    private final String tunableCommand = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            ? "device_config put device_idle"
            : "settings put global device_idle_constants";

    private static void log(String message) {
        logToLogcat(TAG, message);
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
        if (!suAvailable && !isShizukuAvailable && menu.size() > 0) {
            menu.getItem(0).setVisible(false);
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
        String tunableString = DozeTunableHandler.getInstance().getTunableString();
        log("Setting device_idle_constants=" + tunableString);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            for (String s : tunableString.split(",")) {
                executeCommand(this, tunableCommand + " " + TextUtils.join(" ", s.split("=")));
            }
        } else {
            executeCommand(this, tunableCommand + " " + tunableString);
        }
        Toast.makeText(this, getString(R.string.applied_success_text), Toast.LENGTH_SHORT).show();
    }

    public void showCopyTunableDialog() {
        String tunableString = DozeTunableHandler.getInstance().getTunableString();
        String adbCommand = "adb shell " + tunableCommand + " " + tunableString;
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

        private void removeIconSpace(PreferenceGroup group) {
            for (int i = 0; i < group.getPreferenceCount(); i++) {
                Preference pref = group.getPreference(i);
                pref.setIconSpaceReserved(false);
                if (pref instanceof PreferenceGroup) {
                    removeIconSpace((PreferenceGroup) pref);
                }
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
            removeIconSpace(getPreferenceScreen());
            Context context = requireContext();
            SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
            final PreferenceScreen preferenceScreen = findPreference("tunablesPreferenceScreen");
            PreferenceCategory lightDozeSettings = findPreference("lightDozeSettings");

            if (!Utils.isDeviceRunningOnN() && preferenceScreen != null && lightDozeSettings != null) {
                preferenceScreen.removePreference(lightDozeSettings);
            }

            Preference noRootBanner = findPreference("tunablesNoRootBanner");
            ShizukuHandler shizukuHandler = ShizukuHandler.getInstance(context);
            boolean useShizuku = Utils.isShizukuMode(context);
            isShizukuAvailable = false;
            if (useShizuku) {
                shizukuHandler.checkShizukuAvailability();
                shizukuHandler.setOnAvailibilityChangeListener(value -> isShizukuAvailable = value);
                isShizukuAvailable = shizukuHandler.isShizukuAvailable();
                log("Shizuku mode enabled, available: " + isShizukuAvailable);
                if (noRootBanner != null) {
                    noRootBanner.setVisible(!isShizukuAvailable);
                }
                if (isShizukuAvailable && !Utils.isSecureSettingsPermissionGranted(context)) {
                    executeCommand(context, "pm grant com.akylas.enforcedoze android.permission.WRITE_SECURE_SETTINGS");
                }
                return;
            }

            suAvailable = preferences.getBoolean("isSuAvailable", false);
            if (noRootBanner != null) {
                noRootBanner.setVisible(!suAvailable);
            }
        }
    }
}
