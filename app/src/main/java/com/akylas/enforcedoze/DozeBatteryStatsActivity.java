package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

public class DozeBatteryStatsActivity extends AppCompatActivity {

    public static final String TAG = "EnforceDoze";
    Set<String> dozeUsageStats;
    ArrayList<String> sortedDozeUsageStats;
    AlertDialog progressDialog = null;
    RecyclerView mListView;
    DozeStatsAdapter adapter;
    SharedPreferences sharedPreferences;
    SharedPreferences.Editor editor;

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_doze_battery_stats);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        editor = sharedPreferences.edit();
        dozeUsageStats = new LinkedHashSet<>(sharedPreferences.getStringSet("dozeUsageDataAdvanced", new LinkedHashSet<>()));
        mListView = findViewById(R.id.material_listview);
        adapter = new DozeStatsAdapter();
        mListView.setAdapter(adapter);
        mListView.setLayoutManager(new LinearLayoutManager(this));

        ViewCompat.setOnApplyWindowInsetsListener(mListView, (v, insets) -> {
            if (mListView != null) {
                int bottomInset = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
                mListView.setPadding(
                        mListView.getPaddingLeft(),
                        mListView.getPaddingTop(),
                        mListView.getPaddingRight(),
                        bottomInset);
                mListView.setClipToPadding(false);
            }
            return insets;
        });

        if (!dozeUsageStats.isEmpty()) {
            sortedDozeUsageStats = new ArrayList<>(dozeUsageStats);
            Collections.sort(sortedDozeUsageStats);
            Collections.reverse(sortedDozeUsageStats);
            log("Size: " + sortedDozeUsageStats.size());

            if (sharedPreferences.contains("dozeUsageData")) {
                log("Found old stats data, deleting..");
                editor.remove("dozeUsageData").apply();
            } else if (sharedPreferences.contains("dozeUsageDataNew")) {
                log("Found old stats data, deleting..");
                editor.remove("dozeUsageDataNew").apply();
            }

            if (sortedDozeUsageStats.size() > 100) {
                log("Trimming stats data to most recent entries...");
                int newSize = sortedDozeUsageStats.size() % 2 == 0
                        ? sortedDozeUsageStats.size() / 2
                        : (sortedDozeUsageStats.size() / 2) + 1;
                sortedDozeUsageStats = new ArrayList<>(sortedDozeUsageStats.subList(0, newSize));
                editor.putStringSet("dozeUsageDataAdvanced", new LinkedHashSet<>(sortedDozeUsageStats));
                editor.apply();
            }

            ArrayList<DozeStatsCard> sessions = new ArrayList<>();
            int count = sortedDozeUsageStats.size();
            for (int i = 0; i < count - 1; ) {
                String[] exitData = sortedDozeUsageStats.get(i).split(",");
                log("Exit data : [" + Arrays.toString(exitData) + "]");
                String[] enterData = sortedDozeUsageStats.get(i + 1).split(",");
                log("Enter data: [" + Arrays.toString(enterData) + "]");

                if (exitData.length >= 3 && enterData.length >= 3) {
                    boolean doze = "ENTER".equals(enterData[2]) && "EXIT".equals(exitData[2]);
                    boolean maintenance = "ENTER_MAINTENANCE".equals(enterData[2]) && "EXIT_MAINTENANCE".equals(exitData[2]);
                    if (doze || maintenance) {
                        sessions.add(DozeStatsCard.session(
                                Long.parseLong(enterData[0]),
                                Long.parseLong(exitData[0]),
                                Float.valueOf(enterData[1]).intValue() - Float.valueOf(exitData[1]).intValue(),
                                maintenance));
                        i += 2;
                        continue;
                    }
                }
                i += 1;
            }
            addSessionsToAdapter(sessions);
            mListView.scrollToPosition(0);
        }
        updateEmptyState();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        DialogHelper.dismissSafely(progressDialog);
    }

    private void addSessionsToAdapter(ArrayList<DozeStatsCard> sessions) {
        if (sessions.isEmpty()) {
            return;
        }
        long totalMs = 0;
        int totalDrain = 0;
        int dozeSessions = 0;
        for (DozeStatsCard session : sessions) {
            if (!session.maintenance) {
                totalMs += session.endMs - session.startMs;
                totalDrain += session.drain;
                dozeSessions++;
            }
        }
        double hours = totalMs / 3600000.0;
        String drainPerHour = hours >= 1.0 / 60
                ? String.format(Locale.getDefault(), "%.1f%%", totalDrain / hours)
                : "–";
        adapter.addCard(DozeStatsCard.summary(
                DozeStatsAdapter.formatDuration(this, totalMs),
                String.valueOf(dozeSessions),
                drainPerHour));

        long lastDay = -1;
        for (DozeStatsCard session : sessions) {
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(session.startMs);
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            long day = cal.getTimeInMillis();
            if (day != lastDay) {
                lastDay = day;
                adapter.addCard(DozeStatsCard.day(formatDay(day)));
            }
            adapter.addCard(session);
        }
    }

    private String formatDay(long dayStartMs) {
        if (DateUtils.isToday(dayStartMs)) {
            return getString(R.string.stats_day_today);
        }
        if (DateUtils.isToday(dayStartMs + DateUtils.DAY_IN_MILLIS)) {
            return getString(R.string.stats_day_yesterday);
        }
        return DateUtils.formatDateTime(this, dayStartMs,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_ALL);
    }

    private void updateEmptyState() {
        findViewById(R.id.emptyView).setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.doze_stats_menu_new, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_clear_stats) {
            clearStats();
            return true;
        } else if (id == R.id.action_switch_stats_ui) {
            startActivity(new Intent(this, DozeStatsActivity.class));
            return true;
        } else if (id == R.id.action_stats_more_info) {
            showMoreInfoDialog();
            return true;
        } else if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public void showMoreInfoDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.doze_stats_battery_icon_meaning_dialog_title))
                .setMessage(getString(R.string.doze_stats_battery_icon_meaning_dialog_text))
                .setPositiveButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                .show();
    }

    public void clearStats() {
        progressDialog = DialogHelper.showProgressDialog(
                this,
                R.string.please_wait_text,
                R.string.clearing_doze_stats_text);

        AppExecutors.runAsync(
                () -> {
                    log("Clearing Doze stats");
                    return sharedPreferences.edit().remove("dozeUsageDataAdvanced").commit();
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
                        adapter.clearAll();
                        updateEmptyState();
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
