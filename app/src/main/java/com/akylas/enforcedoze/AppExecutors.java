package com.akylas.enforcedoze;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared background executor and main-thread dispatcher replacing deprecated AsyncTask and NanoTasks.
 */
public final class AppExecutors {

    private static final ExecutorService BACKGROUND = Executors.newCachedThreadPool();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private AppExecutors() {
    }

    @FunctionalInterface
    public interface SuccessCallback<T> {
        void onSuccess(T result);
    }

    @FunctionalInterface
    public interface ErrorCallback {
        void onError(@NonNull Exception e);
    }

    public static void execute(@NonNull Runnable task) {
        BACKGROUND.execute(task);
    }

    public static void runOnMain(@NonNull Runnable task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            MAIN_HANDLER.post(task);
        }
    }

    public static <T> void runAsync(
            @NonNull Callable<T> work,
            @Nullable SuccessCallback<T> onSuccess,
            @Nullable ErrorCallback onError) {
        BACKGROUND.execute(() -> {
            try {
                final T result = work.call();
                if (onSuccess != null) {
                    MAIN_HANDLER.post(() -> onSuccess.onSuccess(result));
                }
            } catch (Exception e) {
                if (onError != null) {
                    MAIN_HANDLER.post(() -> onError.onError(e));
                }
            }
        });
    }
}
