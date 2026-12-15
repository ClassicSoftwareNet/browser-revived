package com.android.browser;

import android.util.EventLog;

public class EventLogTags {
    private EventLogTags() {}

    public static final int BROWSER_BOOKMARK_ADDED = 70103;
    public static final int BROWSER_PAGE_LOADED = 70104;
    public static final int BROWSER_TIMEONPAGE = 70105;

    public static void writeBrowserBookmarkAdded(String url, String where) {
        EventLog.writeEvent(BROWSER_BOOKMARK_ADDED, url, where);
    }

    public static void writeBrowserPageLoaded(String url, long time) {
        EventLog.writeEvent(BROWSER_PAGE_LOADED, url, time);
    }

    public static void writeBrowserTimeonpage(String url, long time) {
        EventLog.writeEvent(BROWSER_TIMEONPAGE, url, time);
    }
}
