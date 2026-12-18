package com.akylas.enforcedoze;

import android.content.Intent;

import androidx.annotation.NonNull;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Lightweight in-process event bus replacing deprecated LocalBroadcastManager.
 */
public final class LocalEvents {

    public static final String ACTION_RELOAD_SETTINGS = "reload-settings";
    public static final String ACTION_RELOAD_NOTIFICATION_BLOCKLIST = "reload-notification-blocklist";
    public static final String ACTION_RELOAD_APP_BLOCKLIST = "reload-app-blocklist";
    public static final String ACTION_UPDATE_STATE_FROM_TILE = "update-state-from-tile";
    public static final String ACTION_REENTER_DOZE = "reenter-doze";

    @FunctionalInterface
    public interface Listener {
        void onEvent(@NonNull Intent intent);
    }

    private static final ConcurrentHashMap<String, CopyOnWriteArraySet<Listener>> LISTENERS =
            new ConcurrentHashMap<>();

    private LocalEvents() {
    }

    public static void register(@NonNull String action, @NonNull Listener listener) {
        CopyOnWriteArraySet<Listener> set = LISTENERS.get(action);
        if (set == null) {
            CopyOnWriteArraySet<Listener> created = new CopyOnWriteArraySet<>();
            CopyOnWriteArraySet<Listener> existing = LISTENERS.putIfAbsent(action, created);
            set = existing != null ? existing : created;
        }
        set.add(listener);
    }

    public static void unregister(@NonNull String action, @NonNull Listener listener) {
        Set<Listener> set = LISTENERS.get(action);
        if (set != null) {
            set.remove(listener);
        }
    }

    public static void send(@NonNull String action) {
        send(new Intent(action));
    }

    public static void send(@NonNull Intent intent) {
        String action = intent.getAction();
        if (action == null) {
            return;
        }
        Set<Listener> set = LISTENERS.get(action);
        if (set == null || set.isEmpty()) {
            return;
        }
        AppExecutors.runOnMain(() -> {
            for (Listener listener : set) {
                listener.onEvent(intent);
            }
        });
    }
}
