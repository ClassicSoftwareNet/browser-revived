/*
 * Copyright (C) 2006 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.browser;

import android.app.Application;
import android.content.Intent;
import android.util.Log;
import android.webkit.CookieSyncManager;
import java.io.PrintWriter;
import java.io.StringWriter;

public class Browser extends Application { 

    private final static String LOGTAG = "browser";
    
    // Set to true to enable verbose logging.
    final static boolean LOGV_ENABLED = false;

    // Set to true to enable extra debug logging.
    final static boolean LOGD_ENABLED = BuildConfig.DEBUG;

    @Override
    public void onCreate() {
        super.onCreate();

        final Thread.UncaughtExceptionHandler defaultHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable ex) {
                try {
                    StringWriter sw = new StringWriter();
                    ex.printStackTrace(new PrintWriter(sw));
                    boolean autoSend = android.preference.PreferenceManager
                            .getDefaultSharedPreferences(getApplicationContext())
                            .getBoolean(PreferenceKeys.PREF_CRASH_REPORTS_ENABLED, false);
                    Intent i = new Intent(getApplicationContext(), CrashActivity.class);
                    i.putExtra(CrashActivity.EXTRA_STACKTRACE, sw.toString());
                    i.putExtra(CrashActivity.EXTRA_AUTO_SEND, autoSend);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(i);
                } catch (Throwable ignored) {
                }
                if (defaultHandler != null) {
                    defaultHandler.uncaughtException(thread, ex);
                }
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });

        // Initialize quota-safe cloud sync listeners (settings & bookmarks observers)
        com.android.browser.cloud.CloudSyncManager.getInstance(this);

        if (LOGV_ENABLED)
            Log.v(LOGTAG, "Browser.onCreate: this=" + this);

        // create CookieSyncManager with current Context
        CookieSyncManager.createInstance(this);
        BrowserWebView.clearIncognitoProfile();
        BrowserSettings.initialize(getApplicationContext());
        AdBlocker.init(getApplicationContext());
        Preloader.initialize(getApplicationContext());
    }

}

