package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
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

public class BlockAppsActivity extends AppCompatActivity {

    public static final String TAG = "BlockAppsActivity";
    RecyclerView recyclerView;
    SharedPreferences sharedPreferences;
    AppsAdapter blockDozeApps;
    ArrayList<String> blockedPackages;
    ArrayList<AppsItem> listData;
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
        setContentView(R.layout.activity_doze_blocklist_apps);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        recyclerView = findViewById(R.id.recycler_view);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setHasFixedSize(true);
        ItemTouchHelper.SimpleCallback simpleItemTouchCallback = new ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT) {
            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder,
                                  @NonNull RecyclerView.ViewHolder target) {
                return false;
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int swipeDir) {
                int pos = viewHolder.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION && pos < listData.size()) {
                    verifyAndRemovePackage(listData.get(pos).getAppPackageName());
                }
            }
        };
        new ItemTouchHelper(simpleItemTouchCallback).attachToRecyclerView(recyclerView);

        blockedPackages = new ArrayList<>();
        listData = new ArrayList<>();
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        blockDozeApps = new AppsAdapter(this, listData);
        recyclerView.setAdapter(blockDozeApps);
        isSuAvailable = sharedPreferences.getBoolean("isSuAvailable", false);
        loadPackagesFromBlockList();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        DialogHelper.dismissSafely(progressDialog);
        if (Utils.isMyServiceRunning(ForceDozeService.class, this)) {
            LocalEvents.send(LocalEvents.ACTION_RELOAD_APP_BLOCKLIST);
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.block_app_doze_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_add_app_doze_blocklist) {
            packageChooserLauncher.launch(new Intent(BlockAppsActivity.this, PackageChooserActivity.class));
            return true;
        } else if (id == R.id.action_add_app_doze_blocklist_package) {
            showManuallyAddPackageDialog();
            return true;
        } else if (id == R.id.action_remove_app_doze_blocklist_package) {
            showManuallyRemovePackageDialog();
            return true;
        } else if (id == R.id.action_app_doze_blacklist_more_info) {
            displayDialog(getString(R.string.app_blocklist_dialog_title), getString(R.string.app_blocklist_dialog_text));
            return true;
        } else if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public void loadPackagesFromBlockList() {
        log("Loading blocked packages...");
        DialogHelper.dismissSafely(progressDialog);
        progressDialog = DialogHelper.showProgressDialog(
                this,
                R.string.please_wait_text,
                R.string.loading_blocked_packages);

        AppExecutors.runAsync(
                () -> new ArrayList<>(new LinkedHashSet<>(
                        sharedPreferences.getStringSet("dozeAppBlockList", new LinkedHashSet<>()))),
                result -> {
                    DialogHelper.dismissSafely(progressDialog);
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    listData.clear();
                    blockedPackages.clear();
                    if (result != null) {
                        PackageManager pm = getPackageManager();
                        for (String r : result) {
                            AppsItem appItem = new AppsItem();
                            appItem.setAppPackageName(r);
                            blockedPackages.add(r);
                            try {
                                appItem.setAppName(pm.getApplicationLabel(
                                        pm.getApplicationInfo(r, PackageManager.GET_META_DATA)).toString());
                            } catch (PackageManager.NameNotFoundException e) {
                                appItem.setAppName("System package");
                            }
                            listData.add(appItem);
                        }
                    }
                    blockDozeApps.notifyDataSetChanged();
                    log("Blocked packages: " + listData.size() + " packages in total");
                },
                e -> {
                    DialogHelper.dismissSafely(progressDialog);
                    Log.e(TAG, "Error loading blocklist packages: " + e.getMessage());
                });
    }

    public void showManuallyAddPackageDialog() {
        DialogHelper.showInputDialog(
                this,
                getString(R.string.block_app_dialog_title),
                getString(R.string.name_of_package_doze_block),
                "com.spotify.music",
                this::verifyAndAddPackage);
    }

    public void showManuallyRemovePackageDialog() {
        DialogHelper.showInputDialog(
                this,
                getString(R.string.block_app_dialog_title),
                getString(R.string.name_of_package_doze_block_remove),
                "com.spotify.music",
                this::verifyAndRemovePackage);
    }

    public void verifyAndAddPackage(String packageName) {
        if (blockedPackages.contains(packageName)) {
            displayDialog(getString(R.string.info_text), getString(R.string.app_already_in_blocklist));
        } else {
            modifyBlockList(packageName, false);
            loadPackagesFromBlockList();
        }
    }

    public void verifyAndRemovePackage(String packageName) {
        if (!blockedPackages.contains(packageName)) {
            displayDialog(getString(R.string.info_text), getString(R.string.app_doesnt_exist_in_blocklist));
        } else {
            modifyBlockList(packageName, true);
            loadPackagesFromBlockList();
        }
    }

    public void modifyBlockList(String packageName, boolean remove) {
        if (remove) {
            log("Removing app " + packageName + " from Doze app blocklist");
            blockedPackages.remove(packageName);
        } else {
            log("Adding app " + packageName + " to Doze app blocklist");
            blockedPackages.add(packageName);
        }
        sharedPreferences.edit()
                .putStringSet("dozeAppBlockList", new LinkedHashSet<>(blockedPackages))
                .apply();
    }

    public void displayDialog(String title, String message) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(getString(R.string.close_button_text), null)
                .show();
    }
}
