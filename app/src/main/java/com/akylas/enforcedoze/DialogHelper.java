package com.akylas.enforcedoze;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

/**
 * Material 3 dialog helpers replacing the obsolete com.afollestad.materialdialogs library.
 */
public final class DialogHelper {

    private DialogHelper() {
    }

    @FunctionalInterface
    public interface InputCallback {
        void onInput(@NonNull String value);
    }

    @Nullable
    public static AlertDialog showProgressDialog(
            @NonNull Context context,
            @StringRes int titleRes,
            @StringRes int messageRes) {
        return showProgressDialog(context, context.getString(titleRes), context.getString(messageRes));
    }

    @Nullable
    public static AlertDialog showProgressDialog(
            @NonNull Context context,
            @NonNull CharSequence title,
            @NonNull CharSequence message) {
        if (!canShowDialog(context)) {
            return null;
        }
        int padding = dpToPx(context, 24);
        int spacing = dpToPx(context, 16);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setGravity(Gravity.CENTER_VERTICAL);
        container.setPadding(padding, dpToPx(context, 16), padding, dpToPx(context, 16));

        CircularProgressIndicator indicator = new CircularProgressIndicator(context);
        indicator.setIndeterminate(true);
        indicator.setIndicatorSize(dpToPx(context, 36));
        LinearLayout.LayoutParams indicatorParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        indicatorParams.setMarginEnd(spacing);
        container.addView(indicator, indicatorParams);

        TextView textView = new TextView(context);
        textView.setText(message);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f);
        container.addView(textView, textParams);

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setView(container)
                .setCancelable(false)
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
        return dialog;
    }

    @Nullable
    public static AlertDialog showInputDialog(
            @NonNull Context context,
            @NonNull CharSequence title,
            @NonNull CharSequence message,
            @NonNull CharSequence hint,
            @NonNull InputCallback callback) {
        if (!canShowDialog(context)) {
            return null;
        }
        int padding = dpToPx(context, 24);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padding, dpToPx(context, 8), padding, 0);

        TextInputLayout inputLayout = new TextInputLayout(context);
        inputLayout.setHint(hint);

        TextInputEditText editText = new TextInputEditText(inputLayout.getContext());
        editText.setInputType(InputType.TYPE_CLASS_TEXT);
        editText.setSingleLine(true);
        inputLayout.addView(editText);

        container.addView(inputLayout, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setMessage(message)
                .setView(container)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, (d, which) -> d.dismiss())
                .create();

        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            CharSequence text = editText.getText();
            String value = text != null ? text.toString().trim() : "";
            if (!value.isEmpty()) {
                dialog.dismiss();
                callback.onInput(value);
            }
        }));

        dialog.show();
        return dialog;
    }

    public static void dismissSafely(@Nullable AlertDialog dialog) {
        if (dialog == null || !dialog.isShowing()) {
            return;
        }
        Activity activity = unwrapActivity(dialog.getContext());
        if (activity != null && (activity.isFinishing() || activity.isDestroyed())) {
            return;
        }
        try {
            dialog.dismiss();
        } catch (IllegalArgumentException ignored) {
            // Window already detached
        }
    }

    private static boolean canShowDialog(@NonNull Context context) {
        Activity activity = unwrapActivity(context);
        return activity == null || (!activity.isFinishing() && !activity.isDestroyed());
    }

    @Nullable
    private static Activity unwrapActivity(@Nullable Context context) {
        Context current = context;
        while (current instanceof ContextWrapper wrapper) {
            if (current instanceof Activity activity) {
                return activity;
            }
            current = wrapper.getBaseContext();
        }
        return current instanceof Activity activity ? activity : null;
    }

    private static int dpToPx(@NonNull Context context, int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                dp,
                context.getResources().getDisplayMetrics()));
    }
}
