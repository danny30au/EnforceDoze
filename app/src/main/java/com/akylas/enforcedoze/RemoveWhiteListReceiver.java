package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.topjohnwu.superuser.Shell;

public class RemoveWhiteListReceiver extends BroadcastReceiver {
    public static String TAG = "EnforceDoze";

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        log("com.akylas.enforcedoze.REMOVE_WHITELIST broadcast intent received");
        final String packageName = intent != null ? intent.getStringExtra("packageName") : null;
        log("Package name received: " + packageName);
        if (packageName != null && !packageName.isEmpty()) {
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
        } else {
            log("Package name null or empty");
        }
    }
}
