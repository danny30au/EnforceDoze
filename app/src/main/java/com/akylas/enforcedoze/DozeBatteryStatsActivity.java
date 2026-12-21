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

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class DozeBatteryStatsActivity extends AppCompatActivity {

    public static final String TAG = "EnforceDoze";
    AlertDialog progressDialog = null;
    RecyclerView mListView;
    DozeStatsAdapter adapter;
    SharedPreferences sharedPreferences;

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
        mListView = findViewById(R.id.material_listview);
        adapter = new DozeStatsAdapter();
        mListView.setAdapter(adapter);
        mListView.setLayoutManager(new LinearLayoutManager(this));

        ViewCompat.setOnApplyWindowInsetsListener(mListView, (v, insets) -> {
            int bottomInset = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            mListView.setPadding(
                    mListView.getPaddingLeft(),
                    mListView.getPaddingTop(),
                    mListView.getPaddingRight(),
                    bottomInset);
            mListView.setClipToPadding(false);
            return insets;
        });

        loadStatsAsync();
    }

    private void loadStatsAsync() {
        Set<String> rawSnapshot = new LinkedHashSet<>(
                sharedPreferences.getStringSet("dozeUsageDataAdvanced", new LinkedHashSet<>()));
        if (rawSnapshot.isEmpty()) {
            updateEmptyState(true);
            return;
        }

        AppExecutors.runAsync(
                () -> buildCards(rawSnapshot),
                cards -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    adapter.submitList(cards, () -> mListView.scrollToPosition(0));
                    updateEmptyState(cards.isEmpty());
                },
                e -> {
                    Log.e(TAG, "Error loading Doze stats: " + e.getMessage());
                    updateEmptyState(true);
                });
    }

    private List<DozeStatsCard> buildCards(Set<String> rawSnapshot) {
        List<BatteryConsumptionItem> entries = new ArrayList<>(rawSnapshot.size());
        for (String raw : rawSnapshot) {
            BatteryConsumptionItem item = BatteryConsumptionItem.parse(raw);
            if (item != null) {
                entries.add(item);
            }
        }
        entries.sort(Comparator.comparingLong(BatteryConsumptionItem::timestampMs).reversed());
        log("Parsed stats size: " + entries.size());

        SharedPreferences.Editor editor = sharedPreferences.edit();
        boolean changedPrefs = false;
        if (sharedPreferences.contains("dozeUsageData")) {
            log("Found old stats data, deleting..");
            editor.remove("dozeUsageData");
            changedPrefs = true;
        } else if (sharedPreferences.contains("dozeUsageDataNew")) {
            log("Found old stats data, deleting..");
            editor.remove("dozeUsageDataNew");
            changedPrefs = true;
        }

        boolean trimmedStats = false;
        if (entries.size() > 100) {
            log("Trimming stats data to most recent entries...");
            int newSize = entries.size() / 2;
            if (newSize % 2 != 0) {
                newSize += 1;
            }
            entries = new ArrayList<>(entries.subList(0, newSize));
            Set<String> trimmedRaw = new LinkedHashSet<>(entries.size());
            for (BatteryConsumptionItem item : entries) {
                trimmedRaw.add(item.raw());
            }
            editor.putStringSet("dozeUsageDataAdvanced", trimmedRaw);
            changedPrefs = true;
            trimmedStats = true;
        }
        if (changedPrefs) {
            editor.apply();
            if (trimmedStats && Utils.isMyServiceRunning(ForceDozeService.class, this)) {
                LocalEvents.send(LocalEvents.ACTION_RELOAD_SETTINGS);
            }
        }

        List<DozeStatsCard.Session> sessions = new ArrayList<>();
        int count = entries.size();
        for (int i = 0; i < count - 1; ) {
            BatteryConsumptionItem exitEntry = entries.get(i);
            BatteryConsumptionItem enterEntry = entries.get(i + 1);
            boolean doze = "ENTER".equals(enterEntry.eventType()) && "EXIT".equals(exitEntry.eventType());
            boolean maintenance = "ENTER_MAINTENANCE".equals(enterEntry.eventType())
                    && "EXIT_MAINTENANCE".equals(exitEntry.eventType());
            if (doze || maintenance) {
                int drain = (int) enterEntry.batteryLevel() - (int) exitEntry.batteryLevel();
                sessions.add(new DozeStatsCard.Session(
                        enterEntry.timestampMs(),
                        exitEntry.timestampMs(),
                        drain,
                        maintenance));
                i += 2;
            } else {
                i += 1;
            }
        }

        if (sessions.isEmpty()) {
            return Collections.emptyList();
        }

        long totalMs = 0L;
        int totalDrain = 0;
        int dozeSessions = 0;
        for (DozeStatsCard.Session session : sessions) {
            if (!session.maintenance()) {
                totalMs += Math.max(0L, session.endMs() - session.startMs());
                totalDrain += session.drain();
                dozeSessions++;
            }
        }

        double hours = totalMs / 3600000.0;
        String drainPerHour = hours >= 1.0 / 60.0
                ? String.format(Locale.getDefault(), "%.1f%%", totalDrain / hours)
                : "–";

        List<DozeStatsCard> cards = new ArrayList<>(sessions.size() + 8);
        cards.add(DozeStatsCard.summary(
                DozeStatsAdapter.formatDuration(this, totalMs),
                String.valueOf(dozeSessions),
                drainPerHour));

        ZoneId zone = ZoneId.systemDefault();
        LocalDate lastDay = null;
        for (DozeStatsCard.Session session : sessions) {
            LocalDate day = Instant.ofEpochMilli(session.startMs()).atZone(zone).toLocalDate();
            if (!day.equals(lastDay)) {
                lastDay = day;
                long dayStartMs = day.atStartOfDay(zone).toInstant().toEpochMilli();
                cards.add(DozeStatsCard.day(formatDay(dayStartMs)));
            }
            cards.add(session);
        }
        return cards;
    }

    @Override
    protected void onDestroy() {
        DialogHelper.dismissSafely(progressDialog);
        super.onDestroy();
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

    private void updateEmptyState(boolean isEmpty) {
        findViewById(R.id.emptyView).setVisibility(isEmpty ? View.VISIBLE : View.GONE);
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
                        updateEmptyState(true);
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
