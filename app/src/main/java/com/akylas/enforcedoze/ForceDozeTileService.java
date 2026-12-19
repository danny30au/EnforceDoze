package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import androidx.preference.PreferenceManager;

public class ForceDozeTileService extends TileService {

    private static final String TAG = "ForceDozeTileService";
    private static final long TILE_UPDATE_DELAY_MS = 150L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences settings;
    private Runnable pendingUpdate;

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    private SharedPreferences getSettings() {
        if (settings == null) {
            settings = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        }
        return settings;
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        log("QuickTile added");
        updateTileState(getSettings().getBoolean("serviceEnabled", false));
    }

    @Override
    public void onTileRemoved() {
        super.onTileRemoved();
        log("QuickTile removed");
        cancelPendingUpdate();
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        log("QuickTile onStartListening");
        updateTileState(getSettings().getBoolean("serviceEnabled", false));
    }

    @Override
    public void onStopListening() {
        super.onStopListening();
        cancelPendingUpdate();
    }

    @Override
    public void onDestroy() {
        cancelPendingUpdate();
        super.onDestroy();
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean currentEnabled = getSettings().getBoolean("serviceEnabled", false);
        boolean nextEnabled = !currentEnabled;
        getSettings().edit().putBoolean("serviceEnabled", nextEnabled).apply();
        if (nextEnabled) {
            log("Enabling EnforceDoze");
            Utils.startForceDozeService(this);
        } else {
            log("Disabling EnforceDoze");
            Utils.stopForceDozeService(this);
        }
        updateTileState(nextEnabled);
        sendBroadcastToApp(nextEnabled);
    }

    public void sendBroadcastToApp(boolean active) {
        Intent intent = new Intent(LocalEvents.ACTION_UPDATE_STATE_FROM_TILE);
        intent.putExtra("isActive", active);
        LocalEvents.send(intent);
    }

    public void updateTileState(final boolean active) {
        cancelPendingUpdate();
        pendingUpdate = () -> {
            Tile tile = getQsTile();
            if (tile != null) {
                tile.setLabel(getString(active ? R.string.tile_label_on : R.string.tile_label_off));
                tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
                tile.updateTile();
            }
        };
        handler.postDelayed(pendingUpdate, TILE_UPDATE_DELAY_MS);
    }

    private void cancelPendingUpdate() {
        if (pendingUpdate != null) {
            handler.removeCallbacks(pendingUpdate);
            pendingUpdate = null;
        }
    }
}
