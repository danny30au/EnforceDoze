package com.akylas.enforcedoze;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.util.Collections;
import java.util.List;

public class PackageChooserActivity extends AppCompatActivity {

    public static final String TAG = "EnforceDoze";
    private AppAdapter adapter;
    private AlertDialog progressDialog;
    private PackageManager pm;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.package_chooser_layout);

        pm = getPackageManager();
        ListView listView = findViewById(android.R.id.list);

        progressDialog = DialogHelper.showProgressDialog(
                this,
                R.string.please_wait_text,
                R.string.loading_installed_apps_text);

        AppExecutors.runAsync(
                () -> {
                    Intent main = new Intent(Intent.ACTION_MAIN, null);
                    main.addCategory(Intent.CATEGORY_LAUNCHER);
                    List<ResolveInfo> launchables = pm.queryIntentActivities(main, 0);
                    Collections.sort(launchables, new ResolveInfo.DisplayNameComparator(pm));
                    return launchables;
                },
                result -> {
                    DialogHelper.dismissSafely(progressDialog);
                    if (isFinishing() || isDestroyed() || result == null) {
                        return;
                    }
                    adapter = new AppAdapter(pm, result);
                    listView.setAdapter(adapter);
                    listView.setOnItemClickListener((parent, view, position, id) -> {
                        ResolveInfo launchable = adapter.getItem(position);
                        if (launchable == null || launchable.activityInfo == null) {
                            return;
                        }
                        ActivityInfo activity = launchable.activityInfo;
                        ComponentName name = new ComponentName(
                                activity.applicationInfo.packageName,
                                activity.name);
                        Intent intentMessage = new Intent();
                        intentMessage.putExtra("package_name", name.getPackageName());
                        setResult(RESULT_OK, intentMessage);
                        finish();
                    });
                },
                e -> {
                    DialogHelper.dismissSafely(progressDialog);
                    Log.e(TAG, "Error loading packages: " + e.getMessage());
                });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        DialogHelper.dismissSafely(progressDialog);
    }

    private class AppAdapter extends ArrayAdapter<ResolveInfo> {
        private final PackageManager packageManager;

        AppAdapter(PackageManager pm, List<ResolveInfo> apps) {
            super(PackageChooserActivity.this, R.layout.package_chooser_row, apps);
            this.packageManager = pm;
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            View row = convertView != null
                    ? convertView
                    : getLayoutInflater().inflate(R.layout.package_chooser_row, parent, false);

            ResolveInfo item = getItem(position);
            if (item != null) {
                TextView label = row.findViewById(R.id.label);
                label.setText(item.loadLabel(packageManager));
                ImageView icon = row.findViewById(R.id.icon);
                icon.setImageDrawable(item.loadIcon(packageManager));
            }
            return row;
        }
    }
}