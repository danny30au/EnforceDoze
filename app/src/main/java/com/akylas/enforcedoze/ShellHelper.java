package com.akylas.enforcedoze;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.topjohnwu.superuser.Shell;

import java.util.Collections;
import java.util.List;

/**
 * Unified shell execution helper built on topjohnwu's libsu (and Shizuku when enabled).
 */
public final class ShellHelper {

    private static final Object NON_ROOT_LOCK = new Object();
    private static Shell nonRootShell;

    private ShellHelper() {
    }

    @FunctionalInterface
    public interface ResultCallback {
        void onResult(int exitCode, @NonNull List<String> stdout, @NonNull List<String> stderr);
    }

    public static boolean checkRootAccess() {
        return Shell.getShell().isRoot();
    }

    @NonNull
    private static Shell getNonRootShell() {
        synchronized (NON_ROOT_LOCK) {
            if (nonRootShell == null || !nonRootShell.isAlive()) {
                nonRootShell = Shell.Builder.create()
                        .setFlags(Shell.FLAG_NON_ROOT_SHELL)
                        .setTimeout(10)
                        .build();
            }
            return nonRootShell;
        }
    }

    @NonNull
    public static Shell.Result runRootSync(@NonNull String command) {
        return Shell.cmd(command).exec();
    }

    @NonNull
    public static Shell.Result runNonRootSync(@NonNull String command) {
        return getNonRootShell().newJob().add(command).exec();
    }

    public static void runRootAsync(
            @NonNull Context context,
            @NonNull String command,
            @Nullable ResultCallback callback) {
        if (handleShizukuForPrivileged(context, command, callback)) {
            return;
        }
        AppExecutors.execute(() -> {
            Shell.Result result = runRootSync(command);
            if (callback != null) {
                callback.onResult(result.getCode(), result.getOut(), result.getErr());
            }
        });
    }

    public static void runNonRootAsync(
            @NonNull Context context,
            @NonNull String command,
            @Nullable ResultCallback callback) {
        if (tryRunViaShizuku(context, command, callback)) {
            return;
        }
        AppExecutors.execute(() -> {
            Shell.Result result = runNonRootSync(command);
            if (callback != null) {
                callback.onResult(result.getCode(), result.getOut(), result.getErr());
            }
        });
    }

    public static void runRootBatchAsync(
            @NonNull Context context,
            @NonNull List<String> commands,
            @Nullable ResultCallback callback) {
        if (commands.isEmpty()) {
            if (callback != null) {
                callback.onResult(0, Collections.emptyList(), Collections.emptyList());
            }
            return;
        }
        String joined = String.join("\n", commands);
        if (handleShizukuForPrivileged(context, joined, callback)) {
            return;
        }
        String[] array = commands.toArray(new String[0]);
        AppExecutors.execute(() -> {
            Shell.Result result = Shell.cmd(array).exec();
            if (callback != null) {
                callback.onResult(result.getCode(), result.getOut(), result.getErr());
            }
        });
    }

    public static void runNonRootBatchAsync(
            @NonNull Context context,
            @NonNull List<String> commands,
            @Nullable ResultCallback callback) {
        if (commands.isEmpty()) {
            if (callback != null) {
                callback.onResult(0, Collections.emptyList(), Collections.emptyList());
            }
            return;
        }
        String joined = String.join("\n", commands);
        if (tryRunViaShizuku(context, joined, callback)) {
            return;
        }
        String[] array = commands.toArray(new String[0]);
        AppExecutors.execute(() -> {
            Shell.Result result = getNonRootShell().newJob().add(array).exec();
            if (callback != null) {
                callback.onResult(result.getCode(), result.getOut(), result.getErr());
            }
        });
    }

    private static boolean handleShizukuForPrivileged(
            @NonNull Context context,
            @NonNull String command,
            @Nullable ResultCallback callback) {
        Context appContext = context.getApplicationContext();
        if (!Utils.isShizukuMode(appContext)) {
            return false;
        }
        if (tryRunViaShizuku(appContext, command, callback)) {
            return true;
        }
        Utils.logToLogcat("ShellHelper", "Shizuku mode active but Shizuku unavailable; skipping root fallback");
        if (callback != null) {
            AppExecutors.execute(() -> callback.onResult(-1, Collections.emptyList(), Collections.emptyList()));
        }
        return true;
    }

    private static boolean tryRunViaShizuku(
            @NonNull Context context,
            @NonNull String command,
            @Nullable ResultCallback callback) {
        Context appContext = context.getApplicationContext();
        if (!Utils.isShizukuMode(appContext)) {
            return false;
        }
        ShizukuHandler shizuku = ShizukuHandler.getInstance(appContext);
        if (!shizuku.isShizukuAvailable()) {
            return false;
        }
        shizuku.executeCommand(command, (commandCode, exitCode, stdout, stderr) -> {
            if (callback != null) {
                callback.onResult(
                        exitCode,
                        stdout != null ? stdout : Collections.emptyList(),
                        stderr != null ? stderr : Collections.emptyList());
            }
        }, false);
        return true;
    }
}
