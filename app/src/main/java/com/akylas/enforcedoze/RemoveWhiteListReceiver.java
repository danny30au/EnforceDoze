package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.topjohnwu.superuser.Shell;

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
        AppExecutors.execute(() -> {
            try {
                Shell.Result result = ShellHelper.runNonRootSync("dumpsys deviceidle whitelist -" + packageName);
                if (result.isSuccess()) {
                    for (String s : result.getOut()) {
                        log(s);
                    }
                } else {
                    log("Error occurred while executing command (dumpsys deviceidle whitelist -" + packageName + ")");
                }
            } finally {
                pendingResult.finish();
            }
        });
    }
}
