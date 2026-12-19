package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class SettingsChangeReceiver extends BroadcastReceiver {
    private static final String ACTION = "com.akylas.enforcedoze.CHANGE_SETTING";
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
        final String rawSettingName = intent.getStringExtra("settingName");
        final String settingValue = intent.getStringExtra("settingValue");

        if (rawSettingName == null || settingValue == null) {
            log("settingName and/or settingValue null");
            return;
        }

        final String settingName = Utils.resolveSettingKey(rawSettingName);
        if (settingName == null || !Utils.doesSettingExist(settingName)) {
            log("Setting does not exist or not updatable: " + rawSettingName);
            return;
        }

        if (Utils.isSettingBool(settingName)) {
            Utils.updateSettingBool(context, settingName, Boolean.parseBoolean(settingValue));
        } else {
            try {
                Utils.updateSettingInt(context, settingName, Integer.parseInt(settingValue));
            } catch (NumberFormatException e) {
                log("Invalid integer settingValue: " + settingValue);
                return;
            }
        }
        if (Utils.isMyServiceRunning(ForceDozeService.class, context)) {
            LocalEvents.send(LocalEvents.ACTION_RELOAD_SETTINGS);
        }
    }
}
