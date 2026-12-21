package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class RemoveWhiteListReceiver extends BroadcastReceiver {
    private static final String ACTION = "com.akylas.enforcedoze.REMOVE_WHITELIST";
    private static final String TAG = "EnforceDoze";

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) {
            return;
        }
        log(ACTION + " broadcast intent received");
        final String packageName = intent.getStringExtra("packageName");
        if (!Utils.isValidPackageName(packageName)) {
            log("Rejected invalid package name: " + packageName);
            return;
        }
        log("Package name received: " + packageName);
        final PendingResult pendingResult = goAsync();
        final String command = "dumpsys deviceidle whitelist -" + packageName;
        final Context appContext = context.getApplicationContext();
        final boolean usePrivileged = Utils.isShizukuMode(appContext)
                || androidx.preference.PreferenceManager.getDefaultSharedPreferences(appContext)
                .getBoolean("isSuAvailable", false);
        ShellHelper.ResultCallback callback = (exitCode, stdout, stderr) -> {
            try {
                if (exitCode == 0) {
                    for (String s : stdout) {
                        log(s);
                    }
                } else {
                    log("Error occurred while executing command (" + command + ")");
                }
            } finally {
                pendingResult.finish();
            }
        };
        if (usePrivileged) {
            ShellHelper.runRootAsync(appContext, command, callback);
        } else {
            ShellHelper.runNonRootAsync(appContext, command, callback);
        }
    }
}
