package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class WhitelistAppsActivity extends AppCompatActivity {

    public static final String TAG = "EnforceDoze";
    RecyclerView recyclerView;
    SharedPreferences sharedPreferences;
    AppsAdapter whitelistAppsAdapter;
    Set<String> whitelistedPackages;
    boolean showDozeWhitelistWarning = true;
    boolean isSuAvailable = false;
    AlertDialog progressDialog = null;

    private final ActivityResultLauncher<Intent> packageChooserLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    String pkg = result.getData().getStringExtra("package_name");
                    if (pkg != null && !pkg.isEmpty()) {
                        verifyAndAddPackage(pkg);
                    }
                }
            });

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_whitelist_apps);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        recyclerView = findViewById(R.id.recycler_view);
        recyclerView.setHasFixedSize(true);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        whitelistedPackages = new LinkedHashSet<>();
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        whitelistAppsAdapter = new AppsAdapter();
        recyclerView.setAdapter(whitelistAppsAdapter);
        isSuAvailable = sharedPreferences.getBoolean("isSuAvailable", false);
        showDozeWhitelistWarning = sharedPreferences.getBoolean("showDozeWhitelistWarning", true);
        loadPackagesFromWhitelist();

        ItemTouchHelper.SimpleCallback simpleItemTouchCallback =
                new ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT) {
                    @Override
                    public boolean onMove(@NonNull RecyclerView recyclerView,
                                          @NonNull RecyclerView.ViewHolder viewHolder,
                                          @NonNull RecyclerView.ViewHolder target) {
                        return false;
                    }

                    @Override
                    public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int swipeDir) {
                        int pos = viewHolder.getBindingAdapterPosition();
                        if (pos != RecyclerView.NO_POSITION && pos < whitelistAppsAdapter.getItemCount()) {
                            verifyAndRemovePackage(whitelistAppsAdapter.getCurrentList().get(pos).appPackageName());
                        }
                    }
                };
        new ItemTouchHelper(simpleItemTouchCallback).attachToRecyclerView(recyclerView);

        if (showDozeWhitelistWarning) {
            displayDialog(getString(R.string.whitelisting_text), getString(R.string.whitelisted_apps_restrictions_text));
            sharedPreferences.edit().putBoolean("showDozeWhitelistWarning", false).apply();
        }
    }

    @Override
    protected void onDestroy() {
        DialogHelper.dismissSafely(progressDialog);
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.whitelist_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_add_whitelist) {
            packageChooserLauncher.launch(new Intent(WhitelistAppsActivity.this, PackageChooserActivity.class));
            return true;
        } else if (id == R.id.action_add_whitelist_package) {
            showManuallyAddPackageDialog();
            return true;
        } else if (id == R.id.action_remove_whitelist_package) {
            showManuallyRemovePackageDialog();
            return true;
        } else if (id == R.id.action_whitelist_more_info) {
            displayDialog(getString(R.string.whitelisting_text), getString(R.string.whitelisted_apps_restrictions_text));
            return true;
        } else if (id == R.id.action_launch_system_whitelist) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        } else if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public void loadPackagesFromWhitelist() {
        log("Loading whitelisted packages...");
        DialogHelper.dismissSafely(progressDialog);
        progressDialog = DialogHelper.showProgressDialog(
                this,
                R.string.please_wait_text,
                R.string.loading_whitelisted_packages);

        final PackageManager pm = getPackageManager();
        final String systemLabel = getString(R.string.system_package);
        ShellHelper.ResultCallback callback = (exitCode, output, stderr) -> AppExecutors.runAsync(
                () -> {
                    Set<String> unique = new LinkedHashSet<>();
                    for (String s : output) {
                        String[] parts = s.split(",");
                        if (parts.length > 1) {
                            unique.add(parts[1]);
                        }
                    }
                    List<AppsItem> items = new ArrayList<>(unique.size());
                    for (String pkg : unique) {
                        String label;
                        try {
                            label = pm.getApplicationLabel(
                                    pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA)).toString();
                        } catch (PackageManager.NameNotFoundException e) {
                            label = systemLabel;
                        }
                        items.add(new AppsItem(label, pkg));
                    }
                    return items;
                },
                items -> {
                    DialogHelper.dismissSafely(progressDialog);
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    whitelistedPackages.clear();
                    for (AppsItem item : items) {
                        whitelistedPackages.add(item.appPackageName());
                    }
                    whitelistAppsAdapter.submitList(items);
                    log("Whitelisted packages: " + items.size() + " packages in total");
                },
                e -> {
                    DialogHelper.dismissSafely(progressDialog);
                    Log.e(TAG, "Error loading packages: " + e.getMessage());
                });
        if (isSuAvailable || Utils.isShizukuMode(this)) {
            ShellHelper.runRootAsync(this, "dumpsys deviceidle whitelist", callback);
        } else {
            ShellHelper.runNonRootAsync(this, "dumpsys deviceidle whitelist", callback);
        }
    }

    public void showManuallyAddPackageDialog() {
        DialogHelper.showInputDialog(
                this,
                getString(R.string.whitelist_apps_setting_text),
                getString(R.string.manually_add_package_dialog_text),
                "com.spotify.music",
                this::verifyAndAddPackage);
    }

    public void showManuallyRemovePackageDialog() {
        DialogHelper.showInputDialog(
                this,
                getString(R.string.whitelist_apps_setting_text),
                getString(R.string.manually_remove_package_dialog_text),
                "com.spotify.music",
                this::verifyAndRemovePackage);
    }

    public void verifyAndAddPackage(String packageName) {
        String trimmed = packageName != null ? packageName.trim() : "";
        if (!Utils.isValidPackageName(trimmed)) {
            displayDialog(getString(R.string.error_text), getString(R.string.invalid_package_name_error));
            return;
        }
        if (whitelistedPackages.contains(trimmed)) {
            displayDialog(getString(R.string.info_text), getString(R.string.app_already_whitelisted_text));
        } else {
            modifyWhitelist(trimmed, false);
        }
    }

    public void verifyAndRemovePackage(String packageName) {
        String trimmed = packageName != null ? packageName.trim() : "";
        if (!Utils.isValidPackageName(trimmed)) {
            displayDialog(getString(R.string.error_text), getString(R.string.invalid_package_name_error));
            return;
        }
        if (!whitelistedPackages.contains(trimmed)) {
            displayDialog(getString(R.string.info_text), getString(R.string.app_not_whitelisted_text));
        } else {
            modifyWhitelist(trimmed, true);
        }
    }

    public void modifyWhitelist(String packageName, boolean remove) {
        if (!Utils.isValidPackageName(packageName)) {
            return;
        }
        String command = remove
                ? "dumpsys deviceidle whitelist -" + packageName
                : "dumpsys deviceidle whitelist +" + packageName;
        log((remove ? "Removing app " : "Adding app ") + packageName + " from/to Doze whitelist");
        executeCommand(command, () -> AppExecutors.runOnMain(() -> {
            if (!isFinishing() && !isDestroyed()) {
                loadPackagesFromWhitelist();
            }
        }));
    }

    public void displayDialog(String title, String message) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(getString(R.string.close_button_text), null)
                .show();
    }

    public void executeCommand(final String command, final Runnable onComplete) {
        if (isSuAvailable || Utils.isShizukuMode(this)) {
            ShellHelper.runRootAsync(this, command, (exitCode, stdout, stderr) -> {
                if (onComplete != null) {
                    onComplete.run();
                }
            });
        } else {
            ShellHelper.runNonRootAsync(this, command, (exitCode, stdout, stderr) -> {
                if (onComplete != null) {
                    onComplete.run();
                }
            });
        }
    }
}
