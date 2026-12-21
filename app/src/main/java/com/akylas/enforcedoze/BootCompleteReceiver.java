package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.preference.PreferenceManager;

public class BootCompleteReceiver extends BroadcastReceiver {
    private static final String TAG = "EnforceDoze";

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            log("Received " + action + ", rescheduling custom Doze period alarm");
            Utils.scheduleNextCustomDozePeriodBoundary(context);
            return;
        }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            return;
        }
        boolean isServiceEnabled = PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("serviceEnabled", false);
        log("Received BOOT_COMPLETED intent, isServiceEnabled=" + isServiceEnabled);
        if (isServiceEnabled) {
            Utils.startForceDozeService(context);
        } else {
            Utils.showDisabledNotification(context);
        }
        Utils.scheduleNextCustomDozePeriodBoundary(context);
    }
}
