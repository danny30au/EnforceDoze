package com.akylas.enforcedoze;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

import androidx.annotation.NonNull;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArraySet;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;

public class ShizukuHandler {
    private static final String TAG = "ShizukuHandler";
    private static final Object PROCESS_METHOD_LOCK = new Object();

    private static volatile ShizukuHandler instance;
    private static volatile Method shizukuNewProcessMethod;

    private volatile boolean isShizukuAvailable = false;
    private final CopyOnWriteArraySet<OnAvailabilityChangeListener> availabilityListeners =
            new CopyOnWriteArraySet<>();

    public interface OnAvailabilityChangeListener {
        void onChange(boolean available);
    }

    private final Shizuku.OnRequestPermissionResultListener requestPermissionResultListener =
            (requestCode, grantResult) -> {
                boolean granted = grantResult == PackageManager.PERMISSION_GRANTED;
                Log.i(TAG, "Shizuku permission result: " + granted);
                notifyAvailabilityChanged(granted);
            };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> {
        Log.i(TAG, "Shizuku binder received");
        checkShizukuAvailability();
        notifyAvailabilityChanged(isShizukuAvailable);
    };

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> {
        Log.w(TAG, "Shizuku binder dead");
        notifyAvailabilityChanged(false);
    };

    private ShizukuHandler(Context context) {
        try {
            Shizuku.addBinderReceivedListener(binderReceivedListener);
            Shizuku.addBinderDeadListener(binderDeadListener);
        } catch (Exception e) {
            Log.e(TAG, "Failed registering Shizuku binder listeners: " + e.getMessage());
        }
        checkShizukuAvailability();
    }

    private void notifyAvailabilityChanged(boolean available) {
        isShizukuAvailable = available;
        for (OnAvailabilityChangeListener listener : availabilityListeners) {
            AppExecutors.runOnMain(() -> listener.onChange(available));
        }
    }

    public static ShizukuHandler getInstance(@NonNull Context context) {
        ShizukuHandler local = instance;
        if (local == null) {
            synchronized (ShizukuHandler.class) {
                local = instance;
                if (local == null) {
                    local = new ShizukuHandler(context.getApplicationContext());
                    instance = local;
                }
            }
        }
        return local;
    }

    public void addAvailabilityChangeListener(@NonNull OnAvailabilityChangeListener listener) {
        availabilityListeners.add(listener);
    }

    public void removeAvailabilityChangeListener(@NonNull OnAvailabilityChangeListener listener) {
        availabilityListeners.remove(listener);
    }

    public void checkShizukuAvailability() {
        try {
            boolean available = Shizuku.pingBinder();
            if (available) {
                if (Shizuku.isPreV11()) {
                    available = false;
                    Log.w(TAG, "Shizuku pre-v11 is not supported");
                } else if (checkShizukuPermission() != PackageManager.PERMISSION_GRANTED) {
                    available = false;
                }
            }
            isShizukuAvailable = available;
        } catch (Exception e) {
            Log.e(TAG, "Error checking Shizuku availability: " + e.getMessage());
            isShizukuAvailable = false;
        }
    }

    public boolean isShizukuAvailable() {
        if (!isShizukuAvailable) {
            return false;
        }
        try {
            if (!Shizuku.pingBinder()) {
                isShizukuAvailable = false;
                return false;
            }
            return true;
        } catch (Exception e) {
            isShizukuAvailable = false;
            return false;
        }
    }

    public int checkShizukuPermission() {
        if (Shizuku.isPreV11()) {
            return PackageManager.PERMISSION_DENIED;
        }
        return Shizuku.checkSelfPermission();
    }

    public void requestShizukuPermission() {
        if (Shizuku.isPreV11()) {
            Log.w(TAG, "Shizuku pre-v11 does not support runtime permission");
            return;
        }

        if (checkShizukuPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.removeRequestPermissionResultListener(requestPermissionResultListener);
            Shizuku.addRequestPermissionResultListener(requestPermissionResultListener);
            Shizuku.requestPermission(0);
        }
    }

    public void removePermissionResultListener() {
        Shizuku.removeRequestPermissionResultListener(requestPermissionResultListener);
    }

    public void executeCommand(@NonNull String command, @NonNull OnCommandResultListener callback) {
        executeCommand(command, callback, false);
    }

    public void executeCommand(
            @NonNull String command,
            @NonNull OnCommandResultListener callback,
            boolean printOutput) {
        AppExecutors.execute(() -> {
            List<String> stdout = new ArrayList<>();
            List<String> stderr = new ArrayList<>();
            int exitCode = -1;
            ShizukuRemoteProcess process = null;

            try {
                if (!isShizukuAvailable()) {
                    Log.e(TAG, "Shizuku is not available");
                    callback.onCommandResult(0, -1, stdout, stderr);
                    return;
                }

                if (checkShizukuPermission() != PackageManager.PERMISSION_GRANTED) {
                    Log.e(TAG, "Shizuku permission not granted");
                    callback.onCommandResult(0, -1, stdout, stderr);
                    return;
                }

                Method newProcess = getShizukuNewProcessMethod();
                String[] cmd = new String[]{"sh", "-c", command};
                process = (ShizukuRemoteProcess) newProcess.invoke(null, cmd, null, null);
                if (process != null) {
                    final InputStream errStream = process.getErrorStream();
                    Thread stderrThread = new Thread(
                            () -> readStreamLines(errStream, stderr, printOutput, true),
                            "Shizuku-stderr");
                    stderrThread.setDaemon(true);
                    stderrThread.start();

                    readStreamLines(process.getInputStream(), stdout, printOutput, false);
                    stderrThread.join();

                    exitCode = process.waitFor();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Log.e(TAG, "Interrupted while executing Shizuku command", e);
            } catch (Exception e) {
                Log.e(TAG, "Error executing command: " + e.getMessage(), e);
            } finally {
                if (process != null) {
                    process.destroy();
                }
            }

            callback.onCommandResult(0, exitCode, stdout, stderr);
        });
    }

    private static Method getShizukuNewProcessMethod()
            throws ClassNotFoundException, NoSuchMethodException {
        Method method = shizukuNewProcessMethod;
        if (method == null) {
            synchronized (PROCESS_METHOD_LOCK) {
                method = shizukuNewProcessMethod;
                if (method == null) {
                    Class<?> clazz = Class.forName("rikka.shizuku.Shizuku");
                    method = clazz.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
                    method.setAccessible(true);
                    shizukuNewProcessMethod = method;
                }
            }
        }
        return method;
    }

    private static void readStreamLines(
            InputStream stream,
            List<String> target,
            boolean printOutput,
            boolean isError) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream))) {
            String line;
            while ((line = reader.readLine()) != null) {
                target.add(line);
                if (printOutput) {
                    if (isError) {
                        Log.e(TAG, line);
                    } else {
                        Log.i(TAG, line);
                    }
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Error reading process stream: " + e.getMessage());
        }
    }

    public interface OnCommandResultListener {
        void onCommandResult(int commandCode, int exitCode, List<String> stdout, List<String> stderr);
    }
}
