package com.akylas.enforcedoze;

import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class AboutAppActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about_app);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        TextView textVersion = findViewById(R.id.textVersion);
        String versionName = BuildConfig.VERSION_NAME;
        String buildNumber = String.valueOf(BuildConfig.VERSION_CODE);
        textVersion.setText(getString(R.string.version_format, versionName, buildNumber));
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public void showLicences(View v) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.licenses))
                .setMessage(getString(R.string.licenses_text))
                .setPositiveButton(getString(R.string.okay_button_text), (dialog, i) -> dialog.dismiss())
                .show();
    }

    public void openSourceCode(View v) {
        Utils.openUrl(this, "https://github.com/farfromrefug/EnforceDoze");
    }

    public void openGithubSponsors(View v) {
        Utils.openUrl(this, "https://github.com/sponsors/farfromrefug");
    }

    public void openLiberapay(View v) {
        Utils.openUrl(this, "https://liberapay.com/farfromrefuge");
    }

    public void showTranslationCreditsDialog(View v) {
        Utils.openUrl(this, "https://hosted.weblate.org/engage/enforcedoze");
    }

    public void showPrivacyPolicy(View v) {
        Utils.openUrl(this, "https://www.akylas.fr/privacy");
    }
}
