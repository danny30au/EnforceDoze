# Add project specific ProGuard / R8 rules here.
# By default, the flags in this file are appended to flags specified
# in proguard-android-optimize.txt.
# For more details, see:
#   https://developer.android.com/build/shrink-code

# Keep reflection-invoked Preference constructors and dialog fragments
-keepclassmembers class com.akylas.enforcedoze.NumberPickerPreference {
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
-keep class com.akylas.enforcedoze.MaterialListPreference {
    public <init>();
}

# Keep Shizuku IPC interfaces and providers
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-keepclassmembers class * {
    @androidx.annotation.Keep <methods>;
}
