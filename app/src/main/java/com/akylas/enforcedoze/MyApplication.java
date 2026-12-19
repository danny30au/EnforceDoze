package com.akylas.enforcedoze;

import android.app.Application;
import android.content.Context;

import com.topjohnwu.superuser.Shell;

public class MyApplication extends Application {
    private static volatile Context context;

    static {
        Shell.enableVerboseLogging = BuildConfig.DEBUG;
        Shell.setDefaultBuilder(Shell.Builder.create()
                .setTimeout(10));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        context = getApplicationContext();
        Utils.init(context);
    }

    public static Context getAppContext() {
        return context;
    }
}
