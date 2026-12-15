package com.android.browser.provider;

import android.accounts.Account;
import android.content.ContentProviderClient;
import android.content.ContentProviderOperation;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.RemoteException;
import android.provider.BaseColumns;
import android.provider.SyncStateContract;
import android.util.Pair;

public class BrowserContract {
    public static final String AUTHORITY = "com.classicsoftwarenet.revivedbrowser";
    public static final Uri AUTHORITY_URI = Uri.parse("content://" + AUTHORITY);

    public static final String CALLER_IS_SYNCADAPTER = "caller_is_syncadapter";
    public static final String PARAM_LIMIT = "limit";

    public interface BaseSyncColumns {
        String SYNC1 = "sync1";
        String SYNC2 = "sync2";
        String SYNC3 = "sync3";
        String SYNC4 = "sync4";
        String SYNC5 = "sync5";
    }

    interface CommonColumns {
        String _ID = "_id";
        String URL = "url";
        String TITLE = "title";
        String DATE_CREATED = "created";
    }

    interface ImageColumns {
        String FAVICON = "favicon";
        String THUMBNAIL = "thumbnail";
        String TOUCH_ICON = "touch_icon";
    }

    interface HistoryColumns {
        String DATE_LAST_VISITED = "date";
        String VISITS = "visits";
        String USER_ENTERED = "user_entered";
    }

    interface ImageMappingColumns {
        String IMAGE_ID = "image_id";
        String URL = "url";
    }

    interface SyncColumns extends BaseSyncColumns {
        String ACCOUNT_NAME = "account_name";
        String ACCOUNT_TYPE = "account_type";
        String SOURCE_ID = "sourceid";
        String VERSION = "version";
        String DIRTY = "dirty";
        String DATE_MODIFIED = "modified";
    }

    public static final class ChromeSyncColumns {
        private ChromeSyncColumns() {}
        public static final String SERVER_UNIQUE = BaseSyncColumns.SYNC3;
        public static final String FOLDER_NAME_ROOT = "google_chrome";
        public static final String FOLDER_NAME_BOOKMARKS = "google_chrome_bookmarks";
        public static final String FOLDER_NAME_BOOKMARKS_BAR = "bookmark_bar";
        public static final String FOLDER_NAME_OTHER_BOOKMARKS = "other_bookmarks";
        public static final String CLIENT_UNIQUE = BaseSyncColumns.SYNC4;
    }

    public static final class Bookmarks implements CommonColumns, ImageColumns, SyncColumns {
        private Bookmarks() {}

        public static final Uri CONTENT_URI = Uri.withAppendedPath(AUTHORITY_URI, "bookmarks");
        public static final Uri CONTENT_URI_DEFAULT_FOLDER =
                Uri.withAppendedPath(CONTENT_URI, "folder");

        public static final String PARAM_ACCOUNT_NAME = "acct_name";
        public static final String PARAM_ACCOUNT_TYPE = "acct_type";

        public static final Uri buildFolderUri(long folderId) {
            return ContentUris.withAppendedId(CONTENT_URI_DEFAULT_FOLDER, folderId);
        }

        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/bookmark";
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/bookmark";
        public static final String QUERY_PARAMETER_SHOW_DELETED = "show_deleted";
        public static final String IS_FOLDER = "folder";
        public static final String PARENT = "parent";
        public static final String PARENT_SOURCE_ID = "parent_source";
        public static final String POSITION = "position";
        public static final String INSERT_AFTER = "insert_after";
        public static final String INSERT_AFTER_SOURCE_ID = "insert_after_source";
        public static final String IS_DELETED = "deleted";
        public static final int BOOKMARK_TYPE_BOOKMARK = 1;
        public static final int BOOKMARK_TYPE_FOLDER = 2;
        public static final int BOOKMARK_TYPE_BOOKMARK_BAR_FOLDER = 3;
        public static final int BOOKMARK_TYPE_OTHER_FOLDER = 4;
        public static final int BOOKMARK_TYPE_MOBILE_FOLDER = 5;
        public static final String TYPE = "type";
    }

    public static final class Accounts {
        public static final Uri CONTENT_URI =
                AUTHORITY_URI.buildUpon().appendPath("accounts").build();
        public static final String ACCOUNT_NAME = "account_name";
        public static final String ACCOUNT_TYPE = "account_type";
        public static final String ROOT_ID = "root_id";
    }

    public static final class History implements CommonColumns, HistoryColumns, ImageColumns {
        private History() {}
        public static final Uri CONTENT_URI = Uri.withAppendedPath(AUTHORITY_URI, "history");
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/browser-history";
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/browser-history";
    }

    public static final class Searches {
        private Searches() {}
        public static final Uri CONTENT_URI = Uri.withAppendedPath(AUTHORITY_URI, "searches");
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/searches";
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/searches";
        public static final String _ID = "_id";
        public static final String SEARCH = "search";
        public static final String DATE = "date";
    }

    public static final class SyncState implements SyncStateContract.Columns {
        private SyncState() {}
        public static final String CONTENT_DIRECTORY = SyncStateContract.Constants.CONTENT_DIRECTORY;
        public static final Uri CONTENT_URI =
                Uri.withAppendedPath(AUTHORITY_URI, CONTENT_DIRECTORY);

        public static byte[] get(ContentProviderClient provider, Account account)
                throws RemoteException {
            return SyncStateContract.Helpers.get(provider, CONTENT_URI, account);
        }

        public static Pair<Uri, byte[]> getWithUri(ContentProviderClient provider, Account account)
                throws RemoteException {
            return SyncStateContract.Helpers.getWithUri(provider, CONTENT_URI, account);
        }

        public static void set(ContentProviderClient provider, Account account, byte[] data)
                throws RemoteException {
            SyncStateContract.Helpers.set(provider, CONTENT_URI, account, data);
        }

        public static ContentProviderOperation newSetOperation(Account account, byte[] data) {
            return SyncStateContract.Helpers.newSetOperation(CONTENT_URI, account, data);
        }
    }

    public static final class Images implements ImageColumns {
        private Images() {}
        public static final Uri CONTENT_URI = Uri.withAppendedPath(AUTHORITY_URI, "images");
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/images";
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/images";
        public static final int IMAGE_TYPE_FAVICON = 1;
        public static final int IMAGE_TYPE_PRECOMPOSED_TOUCH_ICON = 2;
        public static final int IMAGE_TYPE_TOUCH_ICON = 4;
        public static final String TYPE = "type";
        public static final String DATA = "data";
        public static final String URL = "url_key";
    }

    public static final class ImageMappings implements ImageMappingColumns {
        private ImageMappings() {}
        public static final Uri CONTENT_URI = Uri.withAppendedPath(AUTHORITY_URI, "image_mappings");
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/image_mappings";
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/image_mappings";
    }

    public static final class Combined implements CommonColumns, HistoryColumns, ImageColumns {
        private Combined() {}
        public static final Uri CONTENT_URI = Uri.withAppendedPath(AUTHORITY_URI, "combined");
        public static final String IS_BOOKMARK = "bookmark";
    }

    public static final class Settings {
        private Settings() {}
        public static final Uri CONTENT_URI = Uri.withAppendedPath(AUTHORITY_URI, "settings");
        public static final String KEY = "key";
        public static final String VALUE = "value";
        public static final String KEY_SYNC_ENABLED = "sync_enabled";

        public static boolean isSyncEnabled(Context context) {
            Cursor cursor = null;
            try {
                cursor = context.getContentResolver().query(CONTENT_URI,
                        new String[] { VALUE }, KEY + "=?",
                        new String[] { KEY_SYNC_ENABLED }, null);
                if (cursor == null || !cursor.moveToFirst()) {
                    return false;
                }
                return cursor.getInt(0) != 0;
            } finally {
                if (cursor != null) cursor.close();
            }
        }

        public static void setSyncEnabled(Context context, boolean enabled) {
            ContentValues values = new ContentValues();
            values.put(KEY, KEY_SYNC_ENABLED);
            values.put(VALUE, enabled ? 1 : 0);
            context.getContentResolver().insert(CONTENT_URI, values);
        }
    }
}
