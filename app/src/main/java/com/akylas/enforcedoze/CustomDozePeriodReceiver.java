package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class CustomDozePeriodReceiver extends BroadcastReceiver {
    private static final String TAG = "EnforceDoze";

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Utils.ACTION_CUSTOM_DOZE_PERIOD_BOUNDARY.equals(intent.getAction())) {
            return;
        }
        log("Custom Doze period boundary received");
        Utils.applyForceDozeSchedule(context);
    }
}
