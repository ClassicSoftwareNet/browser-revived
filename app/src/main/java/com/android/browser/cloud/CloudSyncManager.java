package com.android.browser.cloud;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.database.Cursor;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.util.Log;

import com.android.browser.BackgroundHandler;
import com.android.browser.BookmarkUtils;
import com.android.browser.provider.BrowserContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Offline-first, quota-safe sync engine for Cloudflare Worker + D1.
 * - Writes happen locally first (0 ms UI latency).
 * - Per-category dirty flags ensure POST /sync ONLY pushes what actually changed.
 * - 45-second coalescing debounce batches bursts of edits/visits into 1 request.
 * - App-open pullIfStale() runs pull-only GET /sync at most once every 5 minutes (0 D1 writes).
 * - Website favicons stay strictly local (never synced to D1).
 */
public final class CloudSyncManager {
    private static final String TAG = "CloudSyncManager";
    private static final long FLUSH_DEBOUNCE_MS = 45_000L;      // 45s coalesced batch window
    private static final long PULL_THROTTLE_MS = 5 * 60_000L;   // 5-min app-open pull throttle

    private static final String STATE_PREFS = "br_sync_state";
    private static final String KEY_DIRTY_BOOKMARKS = "dirty_bookmarks";
    private static final String KEY_DIRTY_HISTORY = "dirty_history";
    private static final String KEY_DIRTY_SETTINGS = "dirty_settings";
    private static final String KEY_DIRTY_PASSWORDS = "dirty_passwords";
    private static final String KEY_PENDING_CLEAR_HISTORY_UID = "pending_clear_history_uid";
    private static final String KEY_PENDING_DELETE_HISTORY_UID = "pending_delete_history_uid";
    private static final String KEY_PENDING_DELETE_HISTORY_URLS = "pending_delete_history_urls";
    private static final String KEY_LAST_APPLIED_CLEAR_UID = "last_applied_clear_uid";
    private static final String KEY_LAST_APPLIED_CLEAR_TS = "last_applied_clear_ts";
    private static final String KEY_LAST_LOCAL_HISTORY_PUSH_AT = "last_local_history_push_at";
    private static final String KEY_LAST_PULL_AT = "last_pull_at";
    private static final String HISTORY_CLEAR_ALL_SENTINEL = "__clear_all__";

    public static final String PREF_SYNC_BOOKMARKS = "cloud_sync_bookmarks";
    public static final String PREF_SYNC_HISTORY = "cloud_sync_history";
    public static final String PREF_SYNC_SETTINGS = "cloud_sync_settings";
    public static final String PREF_SYNC_PASSWORDS = "cloud_sync_passwords";

    private static final String[] SYNC_STRING_KEYS = {
            "app_theme",
            "app_custom_color",
            "homepage",
            "start_page_shortcuts_v2",
            "search_engine",
            "custom_search_name",
            "custom_search_url",
            "custom_search_suggest_url",
            "adblock_source",
            "adblock_custom_url",
            "user_agent",
            "custom_user_agent",
            "search_suggestions_when",
            "load_bg_tabs_when"
    };

    private static final String[] SYNC_BOOL_KEYS = {
            "https_only_mode",
            "pull_to_refresh",
            "adblock_enabled",
            "force_userscalable",
            "inverted",
            "autofit_pages",
            "block_popup_windows",
            "enable_javascript",
            "load_page",
            "open_in_background",
            "accept_cookies",
            "enable_geolocation",
            "save_formdata",
            "show_security_warnings",
            "crash_reports_enabled",
            "load_images",
            "enable_quick_controls",
            "fullscreen"
    };

    private static final String[] SYNC_INT_KEYS = {
            "min_font_size",
            "text_zoom",
            "double_tap_zoom",
            "inverted_contrast"
    };

    private static final Set<String> ALL_SYNCED_PREF_KEYS = new HashSet<>();
    static {
        ALL_SYNCED_PREF_KEYS.addAll(Arrays.asList(SYNC_STRING_KEYS));
        ALL_SYNCED_PREF_KEYS.addAll(Arrays.asList(SYNC_BOOL_KEYS));
        ALL_SYNCED_PREF_KEYS.addAll(Arrays.asList(SYNC_INT_KEYS));
        ALL_SYNCED_PREF_KEYS.add("adblock_whitelist");
    }

    private static CloudSyncManager sInstance;

    private final Context mContext;
    private final SupabaseAuthClient mAuth;
    private final SharedPreferences mStatePrefs;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean mApplyingRemote = false;

    private final Runnable mFlushRunnable = () -> BackgroundHandler.execute(this::flushDirtyBlocking);

    // Keep strong reference so Android doesn't GC the listener
    private final SharedPreferences.OnSharedPreferenceChangeListener mPrefListener =
            (sharedPreferences, key) -> {
                if (mApplyingRemote || key == null) return;
                if (ALL_SYNCED_PREF_KEYS.contains(key)) {
                    markSettingsDirty();
                }
            };

    private final ContentObserver mBookmarkObserver;

    public static synchronized CloudSyncManager getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new CloudSyncManager(context.getApplicationContext());
        }
        return sInstance;
    }

    private CloudSyncManager(Context context) {
        mContext = context;
        mAuth = new SupabaseAuthClient(context);
        mStatePrefs = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE);

        // Watch synced settings changes automatically
        getPrefs().registerOnSharedPreferenceChangeListener(mPrefListener);

        // Watch bookmark inserts/edits/deletes automatically
        mBookmarkObserver = new ContentObserver(mMainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                if (mApplyingRemote) return;
                markBookmarksDirty();
            }
        };
        try {
            mContext.getContentResolver().registerContentObserver(
                    BrowserContract.Bookmarks.CONTENT_URI, true, mBookmarkObserver);
        } catch (Exception e) {
            Log.w(TAG, "Failed to register bookmark observer", e);
        }
    }

    private SharedPreferences getPrefs() {
        return PreferenceManager.getDefaultSharedPreferences(mContext);
    }

    public boolean isSyncBookmarksEnabled() {
        return getPrefs().getBoolean(PREF_SYNC_BOOKMARKS, false);
    }

    public boolean isSyncHistoryEnabled() {
        return getPrefs().getBoolean(PREF_SYNC_HISTORY, false);
    }

    public boolean isSyncSettingsEnabled() {
        return getPrefs().getBoolean(PREF_SYNC_SETTINGS, false);
    }

    public boolean isSyncPasswordsEnabled() {
        return getPrefs().getBoolean(PREF_SYNC_PASSWORDS, false);
    }

    public boolean isAnySyncEnabled() {
        return isSyncBookmarksEnabled() || isSyncHistoryEnabled()
                || isSyncSettingsEnabled() || isSyncPasswordsEnabled();
    }

    /**
     * Prompts the user immediately after sign-in / sign-up to choose which categories to sync.
     * All categories default to OFF until explicitly selected.
     */
    public static void showChooseSyncDialog(
            final android.app.Activity act,
            final CloudSyncManager sync,
            final Runnable onDone) {
        if (act == null || act.isFinishing() || sync == null) {
            if (onDone != null) onDone.run();
            return;
        }
        final String[] keys = new String[] {
                PREF_SYNC_BOOKMARKS,
                PREF_SYNC_HISTORY,
                PREF_SYNC_SETTINGS,
                PREF_SYNC_PASSWORDS
        };
        final CharSequence[] labels = new CharSequence[] {
                act.getString(com.android.browser.R.string.cloud_sync_bookmarks),
                act.getString(com.android.browser.R.string.cloud_sync_history),
                act.getString(com.android.browser.R.string.cloud_sync_settings),
                act.getString(com.android.browser.R.string.cloud_sync_passwords)
        };
        final boolean[] checked = new boolean[] {
                sync.isSyncBookmarksEnabled(),
                sync.isSyncHistoryEnabled(),
                sync.isSyncSettingsEnabled(),
                sync.isSyncPasswordsEnabled()
        };

        new android.app.AlertDialog.Builder(act)
                .setTitle(com.android.browser.R.string.cloud_choose_sync_title)
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    for (int i = 0; i < keys.length; i++) {
                        sync.setCategoryEnabled(keys[i], checked[i]);
                    }
                    if (onDone != null) onDone.run();
                })
                .setNegativeButton(com.android.browser.R.string.setup_skip, (dialog, which) -> {
                    for (int i = 0; i < keys.length; i++) {
                        sync.setCategoryEnabled(keys[i], false);
                    }
                    if (onDone != null) onDone.run();
                })
                .setCancelable(false)
                .show();
    }

    public void setCategoryEnabled(String prefKey, boolean enabled) {
        getPrefs().edit().putBoolean(prefKey, enabled).apply();
        if (enabled) {
            // Reset pull cursor so enabling a category pulls existing cloud rows for it
            mAuth.getStore().setLastSyncedAt(0L);
        }
    }

    public void markBookmarksDirty() {
        if (!mAuth.getStore().isSignedIn() || !isSyncBookmarksEnabled()) return;
        mStatePrefs.edit().putBoolean(KEY_DIRTY_BOOKMARKS, true).apply();
        scheduleFlush();
    }

    public void markHistoryDirty() {
        if (!mAuth.getStore().isSignedIn() || !isSyncHistoryEnabled()) return;
        mStatePrefs.edit().putBoolean(KEY_DIRTY_HISTORY, true).apply();
        scheduleFlush();
    }

    public void markSettingsDirty() {
        if (!mAuth.getStore().isSignedIn() || !isSyncSettingsEnabled()) return;
        mStatePrefs.edit().putBoolean(KEY_DIRTY_SETTINGS, true).apply();
        scheduleFlush();
    }

    public void markPasswordsDirty() {
        if (!mAuth.getStore().isSignedIn() || !isSyncPasswordsEnabled()) return;
        mStatePrefs.edit().putBoolean(KEY_DIRTY_PASSWORDS, true).apply();
        scheduleFlush();
    }

    /**
     * Clears all dirty flags and account-scoped pending deletions (called on sign-out / account delete).
     */
    public synchronized void clearPendingSyncState() {
        mMainHandler.removeCallbacks(mFlushRunnable);
        mStatePrefs.edit()
                .remove(KEY_DIRTY_BOOKMARKS)
                .remove(KEY_DIRTY_HISTORY)
                .remove(KEY_DIRTY_SETTINGS)
                .remove(KEY_DIRTY_PASSWORDS)
                .remove(KEY_PENDING_CLEAR_HISTORY_UID)
                .remove(KEY_PENDING_DELETE_HISTORY_UID)
                .remove(KEY_PENDING_DELETE_HISTORY_URLS)
                .remove(KEY_LAST_APPLIED_CLEAR_UID)
                .remove(KEY_LAST_APPLIED_CLEAR_TS)
                .remove(KEY_LAST_LOCAL_HISTORY_PUSH_AT)
                .apply();
    }

    /**
     * Erases all synced browsing history from Cloudflare D1 when the user clears local history.
     * Scopes the pending retry flag strictly to the active userId so it can never cross accounts.
     */
    public void clearCloudHistoryAsync() {
        if (!mAuth.getStore().isSignedIn() || !CloudConfig.isSyncWorkerConfigured()) return;
        final String uid = mAuth.getStore().getUserId();
        if (uid == null || uid.isEmpty()) return;
        synchronized (this) {
            mStatePrefs.edit()
                    .putString(KEY_PENDING_CLEAR_HISTORY_UID, uid)
                    .putBoolean(KEY_DIRTY_HISTORY, false)
                    .remove(KEY_PENDING_DELETE_HISTORY_UID)
                    .remove(KEY_PENDING_DELETE_HISTORY_URLS)
                    .apply();
        }
        BackgroundHandler.execute(() -> {
            if (!uid.equals(mAuth.getStore().getUserId())) return;
            String token = mAuth.getValidAccessToken();
            if (token == null) return;
            try {
                JSONObject payload = new JSONObject();
                payload.put("clearHistory", true);
                SupabaseAuthClient.HttpResult resp = SupabaseAuthClient.requestJson(
                        "POST", CloudConfig.SYNC_WORKER_URL + "/sync",
                        token, payload.toString(), false);
                if (resp.code >= 200 && resp.code < 300) {
                    long srvTs = System.currentTimeMillis();
                    try {
                        srvTs = new JSONObject(resp.body).optLong("serverTime", srvTs);
                    } catch (Exception ignored) {}
                    synchronized (CloudSyncManager.this) {
                        SharedPreferences.Editor ed = mStatePrefs.edit();
                        if (uid.equals(mStatePrefs.getString(KEY_PENDING_CLEAR_HISTORY_UID, null))) {
                            ed.remove(KEY_PENDING_CLEAR_HISTORY_UID);
                        }
                        ed.putString(KEY_LAST_APPLIED_CLEAR_UID, uid)
                          .putLong(KEY_LAST_APPLIED_CLEAR_TS, srvTs)
                          .apply();
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "clearCloudHistoryAsync deferred (will retry on next sync)", e);
            }
        });
    }

    /**
     * Queues a single history URL for cloud deletion (account-scoped with automatic retry on next sync).
     */
    public void deleteCloudHistoryUrlAsync(final String url) {
        if (url == null || url.isEmpty() || !isSyncableUrl(url)) return;
        if (!mAuth.getStore().isSignedIn() || !CloudConfig.isSyncWorkerConfigured()) return;
        final String uid = mAuth.getStore().getUserId();
        if (uid == null || uid.isEmpty()) return;
        synchronized (this) {
            String prevUid = mStatePrefs.getString(KEY_PENDING_DELETE_HISTORY_UID, null);
            Set<String> pending = new HashSet<>();
            if (uid.equals(prevUid)) {
                Set<String> existing = mStatePrefs.getStringSet(KEY_PENDING_DELETE_HISTORY_URLS, null);
                if (existing != null) pending.addAll(existing);
            }
            if (pending.size() < 200) {
                pending.add(truncate(url, 2048));
            }
            mStatePrefs.edit()
                    .putString(KEY_PENDING_DELETE_HISTORY_UID, uid)
                    .putStringSet(KEY_PENDING_DELETE_HISTORY_URLS, pending)
                    .apply();
        }
        BackgroundHandler.execute(() -> {
            if (!uid.equals(mAuth.getStore().getUserId())) return;
            String token = mAuth.getValidAccessToken();
            if (token == null) return;
            try {
                JSONObject item = new JSONObject();
                item.put("url", truncate(url, 2048));
                item.put("deleted", 1);
                JSONArray arr = new JSONArray();
                arr.put(item);
                JSONObject payload = new JSONObject();
                payload.put("history", arr);
                SupabaseAuthClient.HttpResult resp = SupabaseAuthClient.requestJson(
                        "POST", CloudConfig.SYNC_WORKER_URL + "/sync",
                        token, payload.toString(), false);
                if (resp.code >= 200 && resp.code < 300) {
                    synchronized (CloudSyncManager.this) {
                        if (uid.equals(mStatePrefs.getString(KEY_PENDING_DELETE_HISTORY_UID, null))) {
                            Set<String> existing = mStatePrefs.getStringSet(KEY_PENDING_DELETE_HISTORY_URLS, null);
                            Set<String> updated = existing != null ? new HashSet<>(existing) : new HashSet<>();
                            updated.remove(truncate(url, 2048));
                            SharedPreferences.Editor ed = mStatePrefs.edit();
                            if (updated.isEmpty()) {
                                ed.remove(KEY_PENDING_DELETE_HISTORY_UID)
                                  .remove(KEY_PENDING_DELETE_HISTORY_URLS);
                            } else {
                                ed.putStringSet(KEY_PENDING_DELETE_HISTORY_URLS, updated);
                            }
                            ed.apply();
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "deleteCloudHistoryUrlAsync deferred (will retry on next sync)", e);
            }
        });
    }

    /**
     * Coalesces rapid changes (e.g. changing 5 settings or visiting 10 pages)
     * into 1 single batched sync after 45 seconds of quiet.
     */
    public synchronized void scheduleFlush() {
        if (!mAuth.getStore().isSignedIn() || !CloudConfig.isSyncWorkerConfigured()) {
            return;
        }
        mMainHandler.removeCallbacks(mFlushRunnable);
        mMainHandler.postDelayed(mFlushRunnable, FLUSH_DEBOUNCE_MS);
    }

    /**
     * Quota-safe app-open check: runs a pull-only GET /sync at most once every 5 minutes.
     * Uses 0 D1 writes and skips POST completely unless local dirty flags are set.
     */
    public void pullIfStale() {
        if (!mAuth.getStore().isSignedIn() || !CloudConfig.isSyncWorkerConfigured()) {
            return;
        }
        long now = System.currentTimeMillis();
        long lastPull = mStatePrefs.getLong(KEY_LAST_PULL_AT, 0L);
        if (now - lastPull < PULL_THROTTLE_MS) {
            return;
        }
        mStatePrefs.edit().putLong(KEY_LAST_PULL_AT, now).apply();
        BackgroundHandler.execute(this::pullOnlyBlocking);
    }

    public static final class SyncResult {
        public final boolean ok;
        public final String message;
        public SyncResult(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    /**
     * Manual "Sync now" or initial sign-in sync: pulls first, then pushes all enabled categories
     * (except settings on a fresh device where cloud settings were just restored).
     */
    public SyncResult syncNowBlocking() {
        return performSyncBlocking(true, true);
    }

    /**
     * Automatic 45-second debounced flush: only pushes categories whose dirty flag is true.
     */
    public SyncResult flushDirtyBlocking() {
        return performSyncBlocking(false, true);
    }

    /**
     * Pull-only check for app foregrounding (zero D1 writes).
     */
    private SyncResult pullOnlyBlocking() {
        return performSyncBlocking(false, false);
    }

    private synchronized SyncResult performSyncBlocking(boolean forcePushAll, boolean allowPush) {
        if (!mAuth.getStore().isSignedIn()) {
            return new SyncResult(false, "Not signed in");
        }
        if (!CloudConfig.isSyncWorkerConfigured()) {
            return new SyncResult(false, "Sync Worker not configured");
        }
        String token = mAuth.getValidAccessToken();
        if (token == null) {
            return new SyncResult(false, "Session expired — please sign in again");
        }

        try {
            final String currentUid = mAuth.getStore().getUserId();

            // 0a. Flush pending full history clear ONLY if it belongs to the currently signed-in account
            String pendingClearUid = mStatePrefs.getString(KEY_PENDING_CLEAR_HISTORY_UID, null);
            if (pendingClearUid != null) {
                if (pendingClearUid.equals(currentUid)) {
                    JSONObject clearPayload = new JSONObject();
                    clearPayload.put("clearHistory", true);
                    SupabaseAuthClient.HttpResult clearResp = SupabaseAuthClient.requestJson(
                            "POST", CloudConfig.SYNC_WORKER_URL + "/sync",
                            token, clearPayload.toString(), false);
                    if (clearResp.code >= 200 && clearResp.code < 300) {
                        long srvTs = System.currentTimeMillis();
                        try {
                            srvTs = new JSONObject(clearResp.body).optLong("serverTime", srvTs);
                        } catch (Exception ignored) {}
                        mStatePrefs.edit()
                                .remove(KEY_PENDING_CLEAR_HISTORY_UID)
                                .putString(KEY_LAST_APPLIED_CLEAR_UID, currentUid)
                                .putLong(KEY_LAST_APPLIED_CLEAR_TS, srvTs)
                                .apply();
                    } else {
                        return new SyncResult(false, "Cloud history clear failed (HTTP " + clearResp.code + ")");
                    }
                } else {
                    // Belonged to a different account — discard safely
                    mStatePrefs.edit().remove(KEY_PENDING_CLEAR_HISTORY_UID).apply();
                }
            }

            // 0b. Flush pending single-URL history deletions ONLY for the currently signed-in account
            String pendingDelUid = mStatePrefs.getString(KEY_PENDING_DELETE_HISTORY_UID, null);
            if (pendingDelUid != null) {
                if (pendingDelUid.equals(currentUid)) {
                    Set<String> pendingUrls = mStatePrefs.getStringSet(KEY_PENDING_DELETE_HISTORY_URLS, null);
                    if (pendingUrls != null && !pendingUrls.isEmpty()) {
                        JSONArray delArr = new JSONArray();
                        for (String u : pendingUrls) {
                            if (delArr.length() >= 100) break;
                            JSONObject item = new JSONObject();
                            item.put("url", u);
                            item.put("deleted", 1);
                            delArr.put(item);
                        }
                        JSONObject delPayload = new JSONObject();
                        delPayload.put("history", delArr);
                        SupabaseAuthClient.HttpResult delResp = SupabaseAuthClient.requestJson(
                                "POST", CloudConfig.SYNC_WORKER_URL + "/sync",
                                token, delPayload.toString(), false);
                        if (delResp.code >= 200 && delResp.code < 300) {
                            Set<String> remaining = new HashSet<>(pendingUrls);
                            for (int i = 0; i < delArr.length(); i++) {
                                remaining.remove(delArr.getJSONObject(i).optString("url", ""));
                            }
                            SharedPreferences.Editor ed = mStatePrefs.edit();
                            if (remaining.isEmpty()) {
                                ed.remove(KEY_PENDING_DELETE_HISTORY_UID)
                                  .remove(KEY_PENDING_DELETE_HISTORY_URLS);
                            } else {
                                ed.putStringSet(KEY_PENDING_DELETE_HISTORY_URLS, remaining);
                            }
                            ed.apply();
                        } else {
                            return new SyncResult(false, "History deletion sync failed (HTTP " + delResp.code + ")");
                        }
                    } else {
                        mStatePrefs.edit()
                                .remove(KEY_PENDING_DELETE_HISTORY_UID)
                                .remove(KEY_PENDING_DELETE_HISTORY_URLS)
                                .apply();
                    }
                } else {
                    mStatePrefs.edit()
                            .remove(KEY_PENDING_DELETE_HISTORY_UID)
                            .remove(KEY_PENDING_DELETE_HISTORY_URLS)
                            .apply();
                }
            }

            // 1. ALWAYS PULL FIRST so a fresh device (since == 0) restores cloud data
            //    instead of overwriting cloud settings/bookmarks with fresh defaults.
            //    On manual "Sync now" (forcePushAll), always pull with since=0 so no
            //    server rows are ever missed due to an earlier cursor advance.
            long since = mAuth.getStore().getLastSyncedAt();
            long pullSince = forcePushAll ? 0L : since;
            SupabaseAuthClient.HttpResult pullResp = SupabaseAuthClient.requestJson(
                    "GET", CloudConfig.SYNC_WORKER_URL + "/sync?since=" + pullSince,
                    token, null, false);
            if (pullResp.code < 200 || pullResp.code >= 300) {
                return new SyncResult(false, "Sync pull failed (HTTP " + pullResp.code + ")");
            }

            mStatePrefs.edit().putLong(KEY_LAST_PULL_AT, System.currentTimeMillis()).apply();

            JSONObject delta = new JSONObject(pullResp.body);
            boolean restoredRemoteSettings = delta.optJSONObject("settings") != null
                    && !delta.isNull("settings");
            applyRemoteDelta(delta);

            long serverTime = delta.optLong("serverTime", System.currentTimeMillis());

            // 2. Push ONLY what is dirty (or all enabled categories if user tapped "Sync now")
            if (allowPush) {
                boolean pushBookmarks = isSyncBookmarksEnabled()
                        && (forcePushAll || mStatePrefs.getBoolean(KEY_DIRTY_BOOKMARKS, false));
                boolean pushHistory = isSyncHistoryEnabled()
                        && (forcePushAll || mStatePrefs.getBoolean(KEY_DIRTY_HISTORY, false));
                boolean pushSettings = isSyncSettingsEnabled()
                        && !(since == 0L && restoredRemoteSettings)
                        && (forcePushAll || mStatePrefs.getBoolean(KEY_DIRTY_SETTINGS, false));
                boolean pushPasswords = isSyncPasswordsEnabled()
                        && (forcePushAll || mStatePrefs.getBoolean(KEY_DIRTY_PASSWORDS, false));

                if (pushBookmarks || pushHistory || pushSettings || pushPasswords || forcePushAll) {
                    long localHistoryPushStart = System.currentTimeMillis();
                    JSONObject payload = buildPushPayload(
                            pushBookmarks, pushHistory, pushSettings, pushPasswords, forcePushAll);
                    SupabaseAuthClient.HttpResult pushResp = SupabaseAuthClient.requestJson(
                            "POST", CloudConfig.SYNC_WORKER_URL + "/sync",
                            token, payload.toString(), false);
                    if (pushResp.code < 200 || pushResp.code >= 300) {
                        return new SyncResult(false, "Sync push failed (HTTP " + pushResp.code + ")");
                    }
                    // Clear dirty flags for pushed categories
                    SharedPreferences.Editor clearEd = mStatePrefs.edit();
                    if (pushBookmarks) clearEd.putBoolean(KEY_DIRTY_BOOKMARKS, false);
                    if (pushHistory) {
                        clearEd.putBoolean(KEY_DIRTY_HISTORY, false);
                        clearEd.putLong(KEY_LAST_LOCAL_HISTORY_PUSH_AT, localHistoryPushStart);
                    }
                    if (pushSettings) clearEd.putBoolean(KEY_DIRTY_SETTINGS, false);
                    if (pushPasswords) clearEd.putBoolean(KEY_DIRTY_PASSWORDS, false);
                    clearEd.apply();

                    try {
                        JSONObject pushJson = new JSONObject(pushResp.body);
                        serverTime = Math.max(serverTime, pushJson.optLong("serverTime", serverTime));
                    } catch (Exception ignored) {
                    }
                }
            }

            mAuth.getStore().setLastSyncedAt(serverTime);
            return new SyncResult(true, null);
        } catch (Exception e) {
            Log.e(TAG, "performSyncBlocking failed", e);
            return new SyncResult(false, e.getMessage());
        }
    }

    private JSONObject buildPushPayload(boolean includeBookmarks,
            boolean includeHistory, boolean includeSettings, boolean includePasswords,
            boolean forcePushAll) throws Exception {
        JSONObject root = new JSONObject();

        // Device heartbeat
        JSONObject dev = new JSONObject();
        dev.put("id", mAuth.getStore().getOrCreateDeviceId());
        dev.put("name", (Build.MANUFACTURER + " " + Build.MODEL).trim());
        root.put("device", dev);

        if (includeBookmarks) {
            JSONArray bms = collectLocalBookmarks();
            if (bms.length() > 0) root.put("bookmarks", bms);
        }
        if (includeHistory) {
            JSONArray hist = collectLocalHistory(forcePushAll);
            if (hist.length() > 0) root.put("history", hist);
        }
        if (includeSettings) {
            JSONObject settings = collectSyncableSettings();
            if (settings.length() > 0) root.put("settings", settings);
        }
        if (includePasswords) {
            JSONArray pws = PasswordVaultStore.getInstance(mContext).collectForSync();
            if (pws.length() > 0) root.put("passwords", pws);
        }
        return root;
    }

    private JSONArray collectLocalBookmarks() throws Exception {
        JSONArray arr = new JSONArray();
        ContentResolver cr = mContext.getContentResolver();
        Cursor c = cr.query(
                BookmarkUtils.getBookmarksUri(mContext),
                new String[] {
                        BrowserContract.Bookmarks._ID,
                        BrowserContract.Bookmarks.TITLE,
                        BrowserContract.Bookmarks.URL,
                        BrowserContract.Bookmarks.IS_FOLDER,
                        BrowserContract.Bookmarks.IS_DELETED
                },
                BrowserContract.Bookmarks.IS_FOLDER + "=0",
                null,
                BrowserContract.Bookmarks.DATE_MODIFIED + " DESC");
        if (c != null) {
            try {
                while (c.moveToNext() && arr.length() < 100) {
                    String url = c.getString(2);
                    if (!isSyncableUrl(url)) continue;
                    String title = c.getString(1);
                    JSONObject b = new JSONObject();
                    b.put("id", "bm_" + c.getLong(0));
                    b.put("title", truncate(title != null ? title : url, 200));
                    b.put("url", truncate(url, 2048));
                    b.put("is_folder", 0);
                    b.put("deleted", c.getInt(4) != 0 ? 1 : 0);
                    arr.put(b);
                }
            } finally {
                c.close();
            }
        }
        return arr;
    }

    private JSONArray collectLocalHistory(boolean forcePushAll) throws Exception {
        JSONArray arr = new JSONArray();
        // Use the device's own local clock (never Cloudflare's serverTime) to avoid clock-skew drops.
        // On manual "Sync now" (forcePushAll), push up to the 100 most recent visits unconditionally.
        long lastLocalPush = mStatePrefs.getLong(KEY_LAST_LOCAL_HISTORY_PUSH_AT, 0L);
        String selection = null;
        String[] selectionArgs = null;
        if (!forcePushAll && lastLocalPush > 0L) {
            long cutoff = Math.max(0L, lastLocalPush - 60_000L);
            selection = BrowserContract.History.DATE_LAST_VISITED + " > ?";
            selectionArgs = new String[] { String.valueOf(cutoff) };
        }
        ContentResolver cr = mContext.getContentResolver();
        Cursor c = cr.query(
                BrowserContract.History.CONTENT_URI,
                new String[] {
                        BrowserContract.History.URL,
                        BrowserContract.History.TITLE,
                        BrowserContract.History.VISITS,
                        BrowserContract.History.DATE_LAST_VISITED
                },
                selection,
                selectionArgs,
                BrowserContract.History.DATE_LAST_VISITED + " DESC");
        if (c != null) {
            try {
                while (c.moveToNext() && arr.length() < 100) {
                    String url = c.getString(0);
                    if (!isSyncableUrl(url)) continue;
                    String title = c.getString(1);
                    JSONObject h = new JSONObject();
                    h.put("url", truncate(url, 2048));
                    h.put("title", truncate(title != null ? title : url, 200));
                    h.put("visit_count", Math.max(1, c.getInt(2)));
                    h.put("deleted", 0);
                    arr.put(h);
                }
            } finally {
                c.close();
            }
        }
        return arr;
    }

    private JSONObject collectSyncableSettings() throws Exception {
        SharedPreferences p = getPrefs();
        JSONObject s = new JSONObject();

        for (String key : SYNC_STRING_KEYS) {
            if (p.contains(key)) {
                String val = p.getString(key, null);
                if (val != null) {
                    if ("adblock_source".equals(key) && "local_file".equals(val)) {
                        val = "builtin";
                    }
                    s.put(key, val);
                }
            }
        }
        for (String key : SYNC_BOOL_KEYS) {
            if (p.contains(key)) {
                try {
                    s.put(key, p.getBoolean(key, false));
                } catch (ClassCastException ignored) {
                }
            }
        }
        for (String key : SYNC_INT_KEYS) {
            if (p.contains(key)) {
                try {
                    s.put(key, p.getInt(key, 0));
                } catch (ClassCastException ignored) {
                }
            }
        }

        Set<String> wl = p.getStringSet("adblock_whitelist", null);
        if (wl != null) {
            JSONArray wlArr = new JSONArray();
            int count = 0;
            for (String host : wl) {
                if (host != null && !host.isEmpty() && count < 100) {
                    wlArr.put(truncate(host, 200));
                    count++;
                }
            }
            s.put("adblock_whitelist", wlArr);
        }
        return s;
    }

    private void applyRemoteDelta(JSONObject delta) {
        mApplyingRemote = true;
        try {
            ContentResolver cr = mContext.getContentResolver();

            if (isSyncBookmarksEnabled()) {
                JSONArray bms = delta.optJSONArray("bookmarks");
                if (bms != null) {
                    for (int i = 0; i < bms.length(); i++) {
                        JSONObject b = bms.optJSONObject(i);
                        if (b == null || b.optInt("is_folder", 0) != 0) continue;
                        String url = b.optString("url", "");
                        if (!isSyncableUrl(url)) continue;
                        if (b.optInt("deleted", 0) != 0) {
                            cr.delete(BookmarkUtils.getBookmarksUri(mContext),
                                    BrowserContract.Bookmarks.URL + "=?",
                                    new String[] { url });
                        } else {
                            Cursor existing = cr.query(BookmarkUtils.getBookmarksUri(mContext),
                                    new String[] { BrowserContract.Bookmarks._ID },
                                    BrowserContract.Bookmarks.URL + "=?",
                                    new String[] { url }, null);
                            boolean exists = false;
                            if (existing != null) {
                                exists = existing.moveToFirst();
                                existing.close();
                            }
                            if (!exists) {
                                ContentValues cv = new ContentValues();
                                cv.put(BrowserContract.Bookmarks.TITLE, truncate(b.optString("title", url), 200));
                                cv.put(BrowserContract.Bookmarks.URL, truncate(url, 2048));
                                cv.put(BrowserContract.Bookmarks.IS_FOLDER, 0);
                                cv.put(BrowserContract.Bookmarks.PARENT, 1L);
                                cr.insert(BookmarkUtils.getBookmarksUri(mContext), cv);
                            }
                        }
                    }
                }
            }

            if (isSyncHistoryEnabled()) {
                JSONArray hist = delta.optJSONArray("history");
                if (hist != null) {
                    // Apply any remote full-history clear sentinel AT MOST ONCE per account/timestamp
                    // so subsequent manual syncs (since=0) never re-wipe newly visited pages.
                    String curUid = mAuth.getStore().getUserId();
                    String appliedUid = mStatePrefs.getString(KEY_LAST_APPLIED_CLEAR_UID, null);
                    long appliedTs = (curUid != null && curUid.equals(appliedUid))
                            ? mStatePrefs.getLong(KEY_LAST_APPLIED_CLEAR_TS, 0L) : 0L;
                    for (int i = 0; i < hist.length(); i++) {
                        JSONObject h = hist.optJSONObject(i);
                        if (h != null && HISTORY_CLEAR_ALL_SENTINEL.equals(h.optString("url", ""))
                                && h.optInt("deleted", 0) != 0) {
                            long clearTs = h.optLong("updated_at", 0L);
                            if (clearTs > appliedTs) {
                                cr.delete(BrowserContract.History.CONTENT_URI,
                                        BrowserContract.History.DATE_LAST_VISITED + " <= ?",
                                        new String[] { String.valueOf(clearTs) });
                                appliedTs = clearTs;
                                if (curUid != null) {
                                    mStatePrefs.edit()
                                            .putString(KEY_LAST_APPLIED_CLEAR_UID, curUid)
                                            .putLong(KEY_LAST_APPLIED_CLEAR_TS, clearTs)
                                            .apply();
                                }
                            }
                        }
                    }
                    for (int i = 0; i < hist.length(); i++) {
                        JSONObject h = hist.optJSONObject(i);
                        if (h == null) continue;
                        String url = h.optString("url", "");
                        if (HISTORY_CLEAR_ALL_SENTINEL.equals(url)) continue;
                        if (!isSyncableUrl(url)) continue;
                        if (h.optInt("deleted", 0) != 0) {
                            cr.delete(BrowserContract.History.CONTENT_URI,
                                    BrowserContract.History.URL + "=?",
                                    new String[] { url });
                        } else {
                            ContentValues cv = new ContentValues();
                            cv.put(BrowserContract.History.TITLE, truncate(h.optString("title", url), 200));
                            cv.put(BrowserContract.History.VISITS, Math.max(1, h.optInt("visit_count", 1)));
                            cv.put(BrowserContract.History.DATE_LAST_VISITED, h.optLong("updated_at", System.currentTimeMillis()));
                            int updated = cr.update(BrowserContract.History.CONTENT_URI, cv,
                                    BrowserContract.History.URL + "=?", new String[] { url });
                            if (updated == 0) {
                                cv.put(BrowserContract.History.URL, truncate(url, 2048));
                                cv.put(BrowserContract.History.DATE_CREATED, 0);
                                cv.put(BrowserContract.History.USER_ENTERED, 0);
                                cr.insert(BrowserContract.History.CONTENT_URI, cv);
                            }
                        }
                    }
                    if (hist.length() > 0) {
                        cr.notifyChange(BrowserContract.Combined.CONTENT_URI, null);
                    }
                }
            }

            if (isSyncPasswordsEnabled()) {
                JSONArray remotePws = delta.optJSONArray("passwords");
                if (remotePws != null && remotePws.length() > 0) {
                    PasswordVaultStore.getInstance(mContext).applyRemotePasswords(remotePws);
                }
            }

            if (isSyncSettingsEnabled()) {
                JSONObject settingsRow = delta.optJSONObject("settings");
                if (settingsRow != null && settingsRow.has("payload")) {
                    try {
                        JSONObject s = new JSONObject(settingsRow.getString("payload"));
                        SharedPreferences.Editor ed = getPrefs().edit();
                        for (String key : SYNC_STRING_KEYS) {
                            if (s.has(key) && !s.isNull(key)) {
                                ed.putString(key, s.optString(key, ""));
                            }
                        }
                        for (String key : SYNC_BOOL_KEYS) {
                            if (s.has(key) && !s.isNull(key)) {
                                ed.putBoolean(key, s.optBoolean(key));
                            }
                        }
                        for (String key : SYNC_INT_KEYS) {
                            if (s.has(key) && !s.isNull(key)) {
                                ed.putInt(key, s.optInt(key));
                            }
                        }
                        JSONArray wlArr = s.optJSONArray("adblock_whitelist");
                        if (wlArr != null) {
                            Set<String> wl = new HashSet<>();
                            for (int i = 0; i < wlArr.length() && i < 100; i++) {
                                String host = wlArr.optString(i, "").trim();
                                if (!host.isEmpty()) wl.add(host);
                            }
                            ed.putStringSet("adblock_whitelist", wl);
                        }
                        ed.apply();
                        com.android.browser.AdBlocker.init(mContext);
                        if (s.optBoolean("adblock_enabled", false)) {
                            String src = s.optString("adblock_source", com.android.browser.AdBlocker.SOURCE_BUILTIN);
                            String listUrl = null;
                            if (com.android.browser.AdBlocker.SOURCE_ADGUARD_MOBILE.equals(src)) {
                                listUrl = com.android.browser.AdBlocker.URL_ADGUARD_MOBILE;
                            } else if (com.android.browser.AdBlocker.SOURCE_EASYLIST.equals(src)) {
                                listUrl = com.android.browser.AdBlocker.URL_EASYLIST;
                            } else if (com.android.browser.AdBlocker.SOURCE_PETER_LOWE.equals(src)) {
                                listUrl = com.android.browser.AdBlocker.URL_PETER_LOWE;
                            } else if (com.android.browser.AdBlocker.SOURCE_STEVENBLACK.equals(src)) {
                                listUrl = com.android.browser.AdBlocker.URL_STEVENBLACK;
                            } else if (com.android.browser.AdBlocker.SOURCE_CUSTOM_URL.equals(src)) {
                                String custom = s.optString("adblock_custom_url", "").trim();
                                if (custom.startsWith("http://") || custom.startsWith("https://")) {
                                    listUrl = custom;
                                }
                            }
                            if (listUrl != null) {
                                com.android.browser.AdBlocker.downloadList(mContext, listUrl, null);
                            }
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "Failed to apply synced settings", e);
                    }
                }
            }
        } finally {
            mApplyingRemote = false;
        }
    }

    private static boolean isSyncableUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }
}
