package com.akylas.enforcedoze;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared bounded background executor, scheduler, and main-thread dispatcher.
 */
public final class AppExecutors {

    private static final int CPU_COUNT = Runtime.getRuntime().availableProcessors();
    private static final int POOL_SIZE = Math.max(2, Math.min(CPU_COUNT, 4));
    private static final AtomicInteger THREAD_COUNTER = new AtomicInteger(1);

    private static final ExecutorService BACKGROUND = Executors.newFixedThreadPool(
            POOL_SIZE,
            runnable -> {
                Thread t = new Thread(runnable, "EnforceDoze-BG-" + THREAD_COUNTER.getAndIncrement());
                t.setDaemon(true);
                return t;
            });

    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(
            runnable -> {
                Thread t = new Thread(runnable, "EnforceDoze-Sched");
                t.setDaemon(true);
                return t;
            });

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

    @NonNull
    public static ScheduledFuture<?> schedule(@NonNull Runnable task, long delay, @NonNull TimeUnit unit) {
        return SCHEDULER.schedule(task, delay, unit);
    }

    @NonNull
    public static ScheduledFuture<?> scheduleAtFixedRate(
            @NonNull Runnable task,
            long initialDelay,
            long period,
            @NonNull TimeUnit unit) {
        return SCHEDULER.scheduleAtFixedRate(task, initialDelay, period, unit);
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
