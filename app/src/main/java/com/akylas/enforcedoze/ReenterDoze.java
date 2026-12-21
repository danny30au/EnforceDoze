package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class ReenterDoze extends BroadcastReceiver {

    private static final String TAG = "EnforceDoze";

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    public ReenterDoze() {
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        log("Re-enter broadcast received");
        LocalEvents.send(LocalEvents.ACTION_REENTER_DOZE);
    }
}
