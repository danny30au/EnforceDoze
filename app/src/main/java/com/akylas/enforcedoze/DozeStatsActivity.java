package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.ListView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.preference.PreferenceManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public class DozeStatsActivity extends AppCompatActivity {

    /* Compact view of raw Doze stats entries */

    public static final String TAG = "EnforceDoze";
    ArrayList<BatteryConsumptionItem> batteryConsumptionItems;
    Set<String> dozeUsageStats;
    ListView listView;
    BatteryConsumptionAdapter batteryConsumptionAdapter;
    AlertDialog progressDialog = null;

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_doze_battery_consumption);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        listView = findViewById(R.id.listView);
        batteryConsumptionItems = new ArrayList<>();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        dozeUsageStats = new LinkedHashSet<>(prefs.getStringSet("dozeUsageDataAdvanced", new LinkedHashSet<>()));
        if (!dozeUsageStats.isEmpty()) {
            ArrayList<String> sortedList = new ArrayList<>(dozeUsageStats);
            Collections.sort(sortedList);
            Collections.reverse(sortedList);
            for (String entry : sortedList) {
                BatteryConsumptionItem item = new BatteryConsumptionItem();
                item.setTimestampPercCombo(entry);
                batteryConsumptionItems.add(item);
            }
        }
        batteryConsumptionAdapter = new BatteryConsumptionAdapter(this, batteryConsumptionItems);
        listView.setAdapter(batteryConsumptionAdapter);

        ViewCompat.setOnApplyWindowInsetsListener(listView, (v, insets) -> {
            if (listView != null) {
                int bottomInset = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
                listView.setPadding(
                        listView.getPaddingLeft(),
                        listView.getPaddingTop(),
                        listView.getPaddingRight(),
                        bottomInset);
                listView.setClipToPadding(false);
            }
            return insets;
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        DialogHelper.dismissSafely(progressDialog);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.doze_stats_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_clear_stats) {
            clearStats();
            return true;
        } else if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public void clearStats() {
        progressDialog = DialogHelper.showProgressDialog(
                this,
                R.string.please_wait_text,
                R.string.clearing_doze_stats_text);

        AppExecutors.runAsync(
                () -> {
                    log("Clearing Doze stats");
                    return PreferenceManager.getDefaultSharedPreferences(getApplicationContext())
                            .edit()
                            .remove("dozeUsageDataAdvanced")
                            .commit();
                },
                result -> {
                    DialogHelper.dismissSafely(progressDialog);
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (Boolean.TRUE.equals(result)) {
                        log("Doze stats successfully cleared");
                        if (Utils.isMyServiceRunning(ForceDozeService.class, this)) {
                            LocalEvents.send(LocalEvents.ACTION_RELOAD_SETTINGS);
                        }
                        batteryConsumptionItems.clear();
                        batteryConsumptionAdapter.notifyDataSetChanged();
                        new MaterialAlertDialogBuilder(this)
                                .setTitle(getString(R.string.cleared_text))
                                .setMessage(getString(R.string.doze_battery_stats_clear_msg))
                                .setPositiveButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                                .show();
                    }
                },
                e -> {
                    DialogHelper.dismissSafely(progressDialog);
                    Log.e(TAG, "Error clearing Doze stats: " + e.getMessage());
                });
    }
}
