package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import androidx.annotation.RequiresApi;
import androidx.preference.PreferenceManager;

@RequiresApi(api = Build.VERSION_CODES.N)
public class ForceDozeTileService extends TileService {

    static String TAG = "ForceDozeTileService";
    private SharedPreferences settings;
    private boolean serviceEnabled;

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        log("QuickTile added");
        settings = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        serviceEnabled = settings.getBoolean("serviceEnabled", false);
        updateTileState(serviceEnabled);
    }

    @Override
    public void onTileRemoved() {
        super.onTileRemoved();
        log("QuickTile removed");
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        log("QuickTile onStartListening");
        settings = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        serviceEnabled = settings.getBoolean("serviceEnabled", false);
        updateTileState(serviceEnabled);
    }

    @Override
    public void onClick() {
        super.onClick();
        settings = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        serviceEnabled = settings.getBoolean("serviceEnabled", false);
        if (serviceEnabled) {
            log("Disabling EnforceDoze");
            settings.edit().putBoolean("serviceEnabled", false).apply();
            Utils.stopForceDozeService(this);
        } else {
            log("Enabling EnforceDoze");
            settings.edit().putBoolean("serviceEnabled", true).apply();
            Utils.startForceDozeService(this);
        }
    }

    public void sendBroadcastToApp(boolean active) {
        Intent intent = new Intent(LocalEvents.ACTION_UPDATE_STATE_FROM_TILE);
        intent.putExtra("isActive", active);
        LocalEvents.send(intent);
    }

    public void updateTileState(final boolean active) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Tile tile = getQsTile();
            if (tile != null) {
                tile.setLabel(active ? "EnforceDoze on" : "EnforceDoze off");
                tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
                tile.updateTile();
            }
            boolean currentValue = settings.getBoolean("serviceEnabled", false);
            if (currentValue != active) {
                settings.edit().putBoolean("serviceEnabled", active).apply();
                sendBroadcastToApp(active);
            }
        }, 150);
    }
}
