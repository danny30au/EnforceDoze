package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class LogActivity extends AppCompatActivity {

    public static final String TAG = "EnforceDoze";
    public List<String> log;
    boolean isSuAvailable;
    AlertDialog progressDialog = null;

    private static void log(String message) {
        logToLogcat(TAG, message);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_log);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        progressDialog = DialogHelper.showProgressDialog(
                this,
                R.string.please_wait_text,
                R.string.fetching_log_message);
        grantLogsPermissionAndPrintLog();
    }

    @Override
    protected void onDestroy() {
        DialogHelper.dismissSafely(progressDialog);
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.debug_logs_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_share_log) {
            saveAndShareLog();
            return true;
        } else if (id == R.id.action_share_fulllog) {
            DialogHelper.dismissSafely(progressDialog);
            progressDialog = DialogHelper.showProgressDialog(
                    this,
                    R.string.please_wait_text,
                    R.string.fetching_log_message);
            getFullLogcat();
            return true;
        } else if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void runLogcatCommand(@NonNull String command, @NonNull ShellHelper.ResultCallback callback) {
        if (Utils.isReadLogsPermissionGranted(this)) {
            ShellHelper.runNonRootAsync(this, command, callback);
        } else if (isSuAvailable || (Utils.isShizukuMode(this)
                && ShizukuHandler.getInstance(getApplicationContext()).isShizukuAvailable())) {
            ShellHelper.runRootAsync(this, command, callback);
        } else {
            ShellHelper.runNonRootAsync(this, command, callback);
        }
    }

    public void getAndPrintLogcat() {
        runLogcatCommand("logcat -d -s \"ForceDozeService\",\"ForceDoze\"", (exitCode, result, stderr) ->
                AppExecutors.runOnMain(() -> {
                    DialogHelper.dismissSafely(progressDialog);
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    EditText logcatEd = findViewById(R.id.editText);
                    logcatEd.setLongClickable(false);
                    logcatEd.setFocusable(false);
                    logcatEd.setClickable(true);
                    if (exitCode == 0 && result != null) {
                        log = result;
                        logcatEd.setText(TextUtils.join("\n", result));
                    } else {
                        log = null;
                        logcatEd.setText(R.string.unable_to_get_logcat);
                    }
                }));
    }

    public void getFullLogcat() {
        runLogcatCommand("logcat -d", (exitCode, result, stderr) ->
                AppExecutors.runOnMain(() -> {
                    DialogHelper.dismissSafely(progressDialog);
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (exitCode == 0 && result != null) {
                        saveAndShareFullLog(result);
                    } else {
                        log("Unable to get full logcat");
                    }
                }));
    }

    private void grantReadLogsAndFetch() {
        String command = "pm grant " + getPackageName() + " android.permission.READ_LOGS";
        ShellHelper.runRootAsync(this, command, (exitCode, stdout, stderr) -> {
            if (exitCode == 0) {
                printShellOutput(stdout);
            } else {
                log("Error occurred while executing command (" + command + ")");
            }
            AppExecutors.runOnMain(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    getAndPrintLogcat();
                }
            });
        });
    }

    private void showReadLogsErrorDialog() {
        DialogHelper.dismissSafely(progressDialog);
        new MaterialAlertDialogBuilder(LogActivity.this)
                .setTitle(getString(R.string.error_text))
                .setMessage(getString(R.string.read_logcat_su_not_avail_or_denied_error_text))
                .setPositiveButton(getString(R.string.okay_button_text), (dialogInterface, i) -> dialogInterface.dismiss())
                .show();
    }

    public void grantLogsPermissionAndPrintLog() {
        if (Utils.isReadLogsPermissionGranted(getApplicationContext())) {
            getAndPrintLogcat();
            return;
        }
        if (Utils.isShizukuMode(this)) {
            ShizukuHandler shizukuHandler = ShizukuHandler.getInstance(getApplicationContext());
            shizukuHandler.checkShizukuAvailability();
            if (shizukuHandler.isShizukuAvailable()) {
                grantReadLogsAndFetch();
            } else {
                showReadLogsErrorDialog();
            }
            return;
        }
        AppExecutors.runAsync(
                ShellHelper::checkRootAccess,
                result -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    isSuAvailable = Boolean.TRUE.equals(result);
                    if (isSuAvailable) {
                        grantReadLogsAndFetch();
                    } else {
                        showReadLogsErrorDialog();
                    }
                },
                e -> {
                    DialogHelper.dismissSafely(progressDialog);
                    Log.e(TAG, "Error querying SU: " + e.getMessage());
                });
    }

    public void executeCommand(final String command) {
        ShellHelper.runRootAsync(this, command, (exitCode, stdout, stderr) -> {
            if (exitCode == 0) {
                printShellOutput(stdout);
            } else {
                log("Error occurred while executing command (" + command + ")");
            }
        });
    }

    public void printShellOutput(@Nullable List<String> output) {
        if (output != null && !output.isEmpty()) {
            for (String s : output) {
                log(s);
            }
        }
    }

    public void saveAndShareLog() {
        if (log == null) {
            Toast.makeText(this, R.string.no_log_data_toast, Toast.LENGTH_SHORT).show();
            return;
        }
        writeAndShareLog("app_log_forcedoze.txt", log);
    }

    public void saveAndShareFullLog(@NonNull List<String> logcat) {
        writeAndShareLog("full_logcat_forcedoze.txt", logcat);
    }

    private void writeAndShareLog(@NonNull String filename, @NonNull List<String> lines) {
        File dir = getExternalFilesDir(null);
        if (dir == null) {
            Log.e(TAG, "External files directory unavailable");
            Toast.makeText(this, R.string.log_write_error_toast, Toast.LENGTH_SHORT).show();
            return;
        }
        final File file = new File(dir, filename);
        final List<String> snapshot = new ArrayList<>(lines);
        AppExecutors.runAsync(
                () -> {
                    try (BufferedWriter writer = new BufferedWriter(
                            new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8))) {
                        for (int i = 0; i < snapshot.size(); i++) {
                            if (i > 0) {
                                writer.newLine();
                            }
                            writer.write(snapshot.get(i));
                        }
                    }
                    return file;
                },
                written -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    shareLogFile(written);
                },
                e -> {
                    if (e instanceof IOException) {
                        Log.e(TAG, "Failed writing log file: " + e.getMessage());
                    } else {
                        Log.e(TAG, "Unexpected error writing log file: " + e.getMessage());
                    }
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, R.string.log_write_error_toast, Toast.LENGTH_SHORT).show();
                    }
                });
    }

    public void shareLogFile(@NonNull File file) {
        Uri uri = FileProvider.getUriForFile(this, BuildConfig.APPLICATION_ID + ".fileprovider", file);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(intent, ""));
    }
}
