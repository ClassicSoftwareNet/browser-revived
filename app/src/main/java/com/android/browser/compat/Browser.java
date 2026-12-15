package com.android.browser.compat;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.BaseColumns;
import android.util.Log;
import com.android.browser.provider.BrowserContract;
import com.android.browser.provider.BrowserContract.Bookmarks;
import com.android.browser.provider.BrowserContract.Combined;
import com.android.browser.provider.BrowserContract.History;
import com.android.browser.provider.BrowserContract.Searches;

public class Browser {
    private static final String LOGTAG = "browser";

    public static final Uri BOOKMARKS_URI = Uri.parse("content://" + BrowserContract.AUTHORITY + "/bookmarks");
    public static final Uri SEARCHES_URI = Uri.parse("content://" + BrowserContract.AUTHORITY + "/searches");

    public static final String INITIAL_ACTION = "android.intent.action.VIEW";
    public static final String INITIAL_ZOOM_LEVEL = "browser.initialZoomLevel";
    public static final String EXTRA_APPLICATION_ID = "com.android.browser.application_id";
    public static final String EXTRA_HEADERS = "com.android.browser.headers";
    public static final String EXTRA_CREATE_NEW_TAB = "create_new_tab";
    public static final String EXTRA_SHARE_FAVICON = "share_favicon";
    public static final String EXTRA_SHARE_SCREENSHOT = "share_screenshot";

    public static final String[] HISTORY_PROJECTION = new String[] {
            BookmarkColumns._ID,
            BookmarkColumns.URL,
            BookmarkColumns.VISITS,
            BookmarkColumns.DATE,
            BookmarkColumns.BOOKMARK,
            BookmarkColumns.TITLE,
            BookmarkColumns.FAVICON,
            BookmarkColumns.THUMBNAIL,
            BookmarkColumns.TOUCH_ICON,
            BookmarkColumns.USER_ENTERED,
    };

    public static final int HISTORY_PROJECTION_ID_INDEX = 0;
    public static final int HISTORY_PROJECTION_URL_INDEX = 1;
    public static final int HISTORY_PROJECTION_VISITS_INDEX = 2;
    public static final int HISTORY_PROJECTION_DATE_INDEX = 3;
    public static final int HISTORY_PROJECTION_BOOKMARK_INDEX = 4;
    public static final int HISTORY_PROJECTION_TITLE_INDEX = 5;
    public static final int HISTORY_PROJECTION_FAVICON_INDEX = 6;
    public static final int HISTORY_PROJECTION_THUMBNAIL_INDEX = 7;
    public static final int HISTORY_PROJECTION_TOUCH_ICON_INDEX = 8;

    public static final String[] TRUNCATE_HISTORY_PROJECTION = new String[] {
            BookmarkColumns._ID,
            BookmarkColumns.DATE,
    };
    public static final int TRUNCATE_HISTORY_PROJECTION_ID_INDEX = 0;
    public static final int TRUNCATE_N_OLDEST = 5;

    public static final String[] SEARCHES_PROJECTION = new String[] {
            SearchColumns._ID,
            SearchColumns.SEARCH,
            SearchColumns.DATE,
    };
    public static final int SEARCHES_PROJECTION_SEARCH_INDEX = 1;
    public static final int SEARCHES_PROJECTION_DATE_INDEX = 2;

    private static final int MAX_HISTORY_COUNT = 250;

    public static class BookmarkColumns implements BaseColumns {
        public static final String URL = "url";
        public static final String VISITS = "visits";
        public static final String DATE = "date";
        public static final String BOOKMARK = "bookmark";
        public static final String TITLE = "title";
        public static final String CREATED = "created";
        public static final String FAVICON = "favicon";
        public static final String THUMBNAIL = "thumbnail";
        public static final String TOUCH_ICON = "touch_icon";
        public static final String USER_ENTERED = "user_entered";
    }

    public static class SearchColumns implements BaseColumns {
        public static final String URL = "url";
        public static final String SEARCH = "search";
        public static final String DATE = "date";
    }

    public static final void sendString(Context context, String string) {
        sendString(context, string, "Share via");
    }

    public static final void sendString(Context c, String stringToSend, String chooserDialogTitle) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, stringToSend);
        try {
            Intent i = Intent.createChooser(send, chooserDialogTitle);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (android.content.ActivityNotFoundException ex) {
            // ignore
        }
    }

    public static final void clearHistory(ContentResolver cr) {
        try {
            cr.delete(History.CONTENT_URI, null, null);
        } catch (Exception e) {
            Log.e(LOGTAG, "clearHistory", e);
        }
    }

    public static final boolean canClearHistory(ContentResolver cr) {
        Cursor cursor = null;
        try {
            cursor = cr.query(History.CONTENT_URI,
                    new String[] { History._ID, History.VISITS },
                    null, null, null);
            return cursor != null && cursor.getCount() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    public static final void clearSearches(ContentResolver cr) {
        try {
            cr.delete(Searches.CONTENT_URI, null, null);
        } catch (Exception e) {
            Log.e(LOGTAG, "clearSearches", e);
        }
    }

    public static final void addSearchUrl(ContentResolver cr, String search) {
        ContentValues values = new ContentValues();
        values.put(Searches.SEARCH, search);
        values.put(Searches.DATE, System.currentTimeMillis());
        try {
            cr.insert(Searches.CONTENT_URI, values);
        } catch (Exception e) {
            Log.e(LOGTAG, "addSearchUrl", e);
        }
    }

    public static final void deleteFromHistory(ContentResolver cr, String url) {
        try {
            cr.delete(History.CONTENT_URI, History.URL + "=?", new String[] { url });
        } catch (Exception e) {
            Log.e(LOGTAG, "deleteFromHistory", e);
        }
    }

    public static final void truncateHistory(ContentResolver cr) {
        Cursor cursor = null;
        try {
            cursor = cr.query(History.CONTENT_URI,
                    new String[] { History._ID, History.URL, History.DATE_LAST_VISITED },
                    null, null, History.DATE_LAST_VISITED + " ASC");
            if (cursor != null && cursor.moveToFirst() && cursor.getCount() >= MAX_HISTORY_COUNT) {
                for (int i = 0; i < TRUNCATE_N_OLDEST; i++) {
                    cr.delete(History.CONTENT_URI, History._ID + "=?",
                            new String[] { cursor.getString(0) });
                    if (!cursor.moveToNext()) break;
                }
            }
        } catch (Exception e) {
            Log.e(LOGTAG, "truncateHistory", e);
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    public static final void updateVisitedHistory(ContentResolver cr, String url, boolean real) {
        long now = System.currentTimeMillis();
        Cursor c = null;
        try {
            c = cr.query(History.CONTENT_URI,
                    new String[] { History._ID, History.VISITS },
                    History.URL + "=?", new String[] { url }, null);
            if (c != null && c.moveToFirst()) {
                ContentValues values = new ContentValues();
                if (real) {
                    values.put(History.VISITS, c.getInt(1) + 1);
                } else {
                    values.put(History.USER_ENTERED, 1);
                }
                values.put(History.DATE_LAST_VISITED, now);
                cr.update(android.content.ContentUris.withAppendedId(History.CONTENT_URI, c.getLong(0)),
                        values, null, null);
            } else {
                truncateHistory(cr);
                ContentValues values = new ContentValues();
                values.put(History.URL, url);
                values.put(History.VISITS, real ? 1 : 0);
                values.put(History.DATE_LAST_VISITED, now);
                values.put(History.TITLE, url);
                values.put(History.DATE_CREATED, 0);
                values.put(History.USER_ENTERED, real ? 0 : 1);
                cr.insert(History.CONTENT_URI, values);
            }
        } catch (Exception e) {
            Log.e(LOGTAG, "updateVisitedHistory", e);
        } finally {
            if (c != null) c.close();
        }
    }

    public static final String[] getVisitedHistory(ContentResolver cr) {
        Cursor c = null;
        try {
            c = cr.query(History.CONTENT_URI, new String[] { History.URL },
                    History.VISITS + " > 0", null, null);
            if (c == null) return new String[0];
            String[] str = new String[c.getCount()];
            int i = 0;
            while (c.moveToNext()) {
                str[i++] = c.getString(0);
            }
            return str;
        } catch (Exception e) {
            return new String[0];
        } finally {
            if (c != null) c.close();
        }
    }

    public static final void saveBookmark(Context c, String title, String url) {
        Intent i = new Intent(Intent.ACTION_INSERT, BOOKMARKS_URI);
        i.setClassName(c, "com.android.browser.AddBookmarkPage");
        i.putExtra("title", title);
        i.putExtra("url", url);
        c.startActivity(i);
    }
}
