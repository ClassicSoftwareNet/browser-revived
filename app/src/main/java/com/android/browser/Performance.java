package com.android.browser;

import android.os.Debug;
import android.os.SystemClock;
import com.android.browser.compat.WebAddress;

public class Performance {
    private static boolean mInTrace;
    private static long mStart;

    static void tracePageStart(String url) {
        if (BrowserSettings.getInstance().isTracing()) {
            String host;
            try {
                WebAddress uri = new WebAddress(url);
                host = uri.getHost();
            } catch (Exception ex) {
                host = "browser";
            }
            host = host.replace('.', '_') + ".trace";
            mInTrace = true;
            Debug.startMethodTracing(host, 20 * 1024 * 1024);
        }
    }

    static void tracePageFinished() {
        if (mInTrace) {
            mInTrace = false;
            Debug.stopMethodTracing();
        }
    }

    static void onPageStarted() {
        mStart = SystemClock.uptimeMillis();
    }

    static void onPageFinished(String url) {
        if (url != null) {
            EventLogTags.writeBrowserPageLoaded(url, SystemClock.uptimeMillis() - mStart);
        }
    }
}
