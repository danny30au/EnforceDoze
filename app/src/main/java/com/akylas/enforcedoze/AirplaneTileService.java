package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.SharedPreferences;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import androidx.preference.PreferenceManager;

public class AirplaneTileService extends TileService {

    private static final String TAG = "AirplaneTileService";

    private SharedPreferences settings;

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
        log("Airplane QuickTile added");
        updateTileState(getSettings().getBoolean("turnOnAirplaneInDoze", false));
    }

    @Override
    public void onTileRemoved() {
        super.onTileRemoved();
        log("Airplane QuickTile removed");
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        log("Airplane QuickTile onStartListening");
        updateTileState(getSettings().getBoolean("turnOnAirplaneInDoze", false));
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean newValue = !getSettings().getBoolean("turnOnAirplaneInDoze", false);
        log(String.format("%s airplane mode in Doze", newValue ? "Enabling" : "Disabling"));
        getSettings().edit().putBoolean("turnOnAirplaneInDoze", newValue).apply();
        updateTileState(newValue);
        LocalEvents.send(LocalEvents.ACTION_RELOAD_SETTINGS);
    }

    private void updateTileState(final boolean active) {
        Tile tile = getQsTile();
        if (tile != null) {
            tile.setLabel(getString(R.string.airplane_tile_label));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(getString(active ? R.string.tile_subtitle_on : R.string.tile_subtitle_off));
            }
            tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            tile.updateTile();
        }
    }
}
