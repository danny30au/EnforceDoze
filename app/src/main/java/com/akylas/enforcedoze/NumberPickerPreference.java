package com.akylas.enforcedoze;

import android.content.Context;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.NumberPicker;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class NumberPickerPreference extends Preference implements
        Preference.OnPreferenceClickListener, View.OnClickListener {
    private static final boolean DEFAULT_BIND_SUMMARY = true;
    private static final int DEFAULT_MAX = 10;
    private static final int DEFAULT_MIN = 0;
    private static final int DEFAULT_STEP = 1;

    private AlertDialog mDialog;
    private NumberPicker mPicker;
    private String mTitle;
    private boolean mBindSummary = DEFAULT_BIND_SUMMARY;
    private int mMax = DEFAULT_MAX;
    private int mMin = DEFAULT_MIN;
    private int mStep = DEFAULT_STEP;
    private int mCurrentValue = mMin;
    private String[] mValues;

    public NumberPickerPreference(@NonNull Context context) {
        super(context);
        init(context, null);
    }

    public NumberPickerPreference(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context, attrs);
    }

    public NumberPickerPreference(@NonNull Context context, @Nullable AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        init(context, attrs);
    }

    private void init(Context context, AttributeSet attrs) {
        setOnPreferenceClickListener(this);

        if (attrs != null) {
            int title = attrs.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "title", -1);
            if (title != -1) {
                mTitle = context.getString(title);
            }
            mBindSummary = attrs.getAttributeBooleanValue(null, "bindSummary", DEFAULT_BIND_SUMMARY);
            mMin = attrs.getAttributeIntValue(null, "min", DEFAULT_MIN);
            mMax = attrs.getAttributeIntValue(null, "max", DEFAULT_MAX);
            mStep = attrs.getAttributeIntValue(null, "step", DEFAULT_STEP);
            mCurrentValue = mMin;
        }

        if (mTitle == null) {
            mTitle = context.getString(R.string.doze_delay_setting_title);
        }
        if (mMax < mMin) {
            throw new AssertionError("max value must be > min value");
        }
        if (mStep <= 0) {
            throw new AssertionError("step value must be > 0");
        }
    }

    @Override
    protected void onSetInitialValue(@Nullable Object defaultValue) {
        int fallback = defaultValue instanceof Integer ? (Integer) defaultValue : mMin;
        mCurrentValue = getPersistedInt(fallback);
        if (mBindSummary) {
            setSummary(Integer.toString(mCurrentValue));
        }
    }

    @Nullable
    @Override
    protected Parcelable onSaveInstanceState() {
        final Parcelable superState = super.onSaveInstanceState();
        if (isPersistent()) {
            return superState;
        }

        final SavedState myState = new SavedState(superState);
        myState.value = mCurrentValue;
        return myState;
    }

    @Override
    protected void onRestoreInstanceState(@Nullable Parcelable state) {
        if (state == null || !state.getClass().equals(SavedState.class)) {
            super.onRestoreInstanceState(state);
            return;
        }

        SavedState myState = (SavedState) state;
        super.onRestoreInstanceState(myState.getSuperState());
        mCurrentValue = myState.value;
        syncPickerValue();
    }

    @Override
    public boolean onPreferenceClick(@NonNull Preference preference) {
        showDialog();
        return true;
    }

    private void syncPickerValue() {
        if (mPicker == null) {
            return;
        }
        if (mStep > 1 && mValues != null) {
            int index = Math.max(0, Math.min(mValues.length - 1, (mCurrentValue - mMin) / mStep));
            mPicker.setValue(index);
        } else {
            int clamped = Math.max(mMin, Math.min(mMax, mCurrentValue));
            mPicker.setValue(clamped);
        }
    }

    private void showDialog() {
        if (mDialog == null) {
            View view = LayoutInflater.from(getContext()).inflate(R.layout.view_number_picker_dialog, null);

            mPicker = view.findViewById(R.id.number_picker);
            if (mStep > 1) {
                mValues = new String[(mMax - mMin) / mStep + 1];
                for (int i = 0; i < mValues.length; i++) {
                    mValues[i] = Integer.toString(mMin + mStep * i);
                }
                mPicker.setMinValue(0);
                mPicker.setMaxValue((mMax - mMin) / mStep);
                mPicker.setDisplayedValues(mValues);
            } else {
                mPicker.setMaxValue(mMax);
                mPicker.setMinValue(mMin);
            }

            Button saveButton = view.findViewById(R.id.btn_save);
            saveButton.setOnClickListener(this);

            mDialog = new MaterialAlertDialogBuilder(getContext())
                    .setTitle(mTitle)
                    .setView(view)
                    .setCancelable(true)
                    .create();
            mDialog.setCanceledOnTouchOutside(true);
        }

        syncPickerValue();
        mDialog.show();
    }

    @Override
    public void onDetached() {
        DialogHelper.dismissSafely(mDialog);
        mDialog = null;
        super.onDetached();
    }

    private void save(int value) {
        if (getOnPreferenceChangeListener() != null
                && !getOnPreferenceChangeListener().onPreferenceChange(this, value)) {
            return;
        }
        mCurrentValue = value;
        if (mBindSummary) {
            setSummary(Integer.toString(value));
        }
        persistInt(value);
    }

    public int getValue() {
        if (mStep == 1) {
            return mPicker.getValue();
        }
        return Integer.parseInt(mValues[mPicker.getValue()]);
    }

    @Override
    public void onClick(View v) {
        if (mPicker != null) {
            save(getValue());
        }
        DialogHelper.dismissSafely(mDialog);
    }

    private static class SavedState extends BaseSavedState {
        int value;

        public SavedState(Parcelable superState) {
            super(superState);
        }

        public SavedState(Parcel source) {
            super(source);
            value = source.readInt();
        }

        @Override
        public void writeToParcel(Parcel dest, int flags) {
            super.writeToParcel(dest, flags);
            dest.writeInt(value);
        }

        public static final Parcelable.Creator<SavedState> CREATOR =
                new Parcelable.Creator<>() {
                    @Override
                    public SavedState createFromParcel(Parcel in) {
                        return new SavedState(in);
                    }

                    @Override
                    public SavedState[] newArray(int size) {
                        return new SavedState[size];
                    }
                };
    }
}