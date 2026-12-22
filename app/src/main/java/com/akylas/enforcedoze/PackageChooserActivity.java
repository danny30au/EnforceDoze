package com.akylas.enforcedoze;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class PackageChooserActivity extends AppCompatActivity {

    public static final String TAG = "EnforceDoze";

    private record AppEntry(
            @NonNull String label,
            @NonNull String packageName,
            @Nullable Drawable icon) {
    }

    private AlertDialog progressDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.package_chooser_layout);

        final PackageManager pm = getPackageManager();
        ListView listView = findViewById(android.R.id.list);
        ViewCompat.setOnApplyWindowInsetsListener(listView, (v, insets) -> {
            int topInset = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top;
            int bottomInset = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            listView.setPadding(
                    listView.getPaddingLeft(),
                    topInset,
                    listView.getPaddingRight(),
                    bottomInset);
            listView.setClipToPadding(false);
            return insets;
        });

        progressDialog = DialogHelper.showProgressDialog(
                this,
                R.string.please_wait_text,
                R.string.loading_installed_apps_text);

        AppExecutors.runAsync(
                () -> {
                    Intent main = new Intent(Intent.ACTION_MAIN, null);
                    main.addCategory(Intent.CATEGORY_LAUNCHER);
                    List<ResolveInfo> launchables = pm.queryIntentActivities(main, 0);
                    Set<String> seenPackages = new HashSet<>(launchables.size());
                    List<AppEntry> entries = new ArrayList<>(launchables.size());
                    for (ResolveInfo info : launchables) {
                        if (info.activityInfo == null || info.activityInfo.applicationInfo == null) {
                            continue;
                        }
                        String pkg = info.activityInfo.applicationInfo.packageName;
                        if (!seenPackages.add(pkg)) {
                            continue;
                        }
                        String label = info.loadLabel(pm).toString();
                        Drawable icon = info.loadIcon(pm);
                        entries.add(new AppEntry(label, pkg, icon));
                    }
                    entries.sort(Comparator.comparing(AppEntry::label, String.CASE_INSENSITIVE_ORDER));
                    return entries;
                },
                entries -> {
                    DialogHelper.dismissSafely(progressDialog);
                    if (isFinishing() || isDestroyed() || entries == null) {
                        return;
                    }
                    AppAdapter adapter = new AppAdapter(entries);
                    listView.setAdapter(adapter);
                    listView.setOnItemClickListener((parent, view, position, id) -> {
                        AppEntry selected = adapter.getItem(position);
                        if (selected == null) {
                            return;
                        }
                        Intent intentMessage = new Intent();
                        intentMessage.putExtra("package_name", selected.packageName());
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
        DialogHelper.dismissSafely(progressDialog);
        super.onDestroy();
    }

    private static class ViewHolder {
        final TextView label;
        final ImageView icon;

        ViewHolder(@NonNull View row) {
            label = row.findViewById(R.id.label);
            icon = row.findViewById(R.id.icon);
        }
    }

    private class AppAdapter extends ArrayAdapter<AppEntry> {
        AppAdapter(@NonNull List<AppEntry> apps) {
            super(PackageChooserActivity.this, R.layout.package_chooser_row, apps);
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            View row;
            ViewHolder holder;
            if (convertView == null) {
                row = getLayoutInflater().inflate(R.layout.package_chooser_row, parent, false);
                holder = new ViewHolder(row);
                row.setTag(holder);
            } else {
                row = convertView;
                holder = (ViewHolder) row.getTag();
            }

            AppEntry item = getItem(position);
            if (item != null) {
                holder.label.setText(item.label());
                holder.icon.setImageDrawable(item.icon());
            }
            return row;
        }
    }
}