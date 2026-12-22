package com.akylas.enforcedoze;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

public class RequestIgnoreBatteryActivity extends AppCompatActivity {
    private static final String TAG = "EnforceDoze";
    public static final String ACTION_IGNORE_RESULT = "com.akylas.enforcedoze.ACTION_IGNORE_BATTERY_OPTIMIZATION_RESULT";
    public static final String EXTRA_IGNORED = "com.akylas.enforcedoze.EXTRA_IGNORED";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ActivityResultLauncher<Intent> launcher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    boolean ignored = false;
                    PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                    if (pm != null) {
                        ignored = pm.isIgnoringBatteryOptimizations(getPackageName());
                    }
                    Intent broadcast = new Intent(ACTION_IGNORE_RESULT).putExtra(EXTRA_IGNORED, ignored);
                    LocalEvents.send(broadcast);
                    finish();
                });

        if (savedInstanceState == null) {
            Intent requestIntent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            requestIntent.setData(Uri.parse("package:" + getPackageName()));
            try {
                launcher.launch(requestIntent);
            } catch (ActivityNotFoundException e) {
                Log.e(TAG, "No activity to handle ignore battery optimization request", e);
                LocalEvents.send(new Intent(ACTION_IGNORE_RESULT).putExtra(EXTRA_IGNORED, false));
                finish();
            }
        }
    }
}
