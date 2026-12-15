package com.android.browser.cloud;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.text.TextUtils;

import com.android.browser.BookmarkUtils;
import com.android.browser.provider.BrowserContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline-first Bookmarks HTML (Netscape format) and JSON import/export via Android SAF.
 * Works with zero cloud overhead and zero storage permissions.
 */
public final class BookmarkImportExport {
    private static final int MAX_IMPORT_ITEMS = 1000;
    private static final int MAX_IMPORT_BYTES = 2 * 1024 * 1024; // 2 MB guard
    private static final Pattern HTML_LINK_PATTERN = Pattern.compile(
            "<A\\s+[^>]*HREF\\s*=\\s*\"([^\"]+)\"[^>]*>(.*?)</A>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private BookmarkImportExport() {}

    public static int exportToHtml(Context context, Uri destUri) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n");
        sb.append("<!-- Exported by Browser Revived -->\n");
        sb.append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n");
        sb.append("<TITLE>Bookmarks</TITLE>\n");
        sb.append("<H1>Bookmarks</H1>\n<DL><p>\n");

        int count = 0;
        Cursor c = queryBookmarks(context);
        if (c != null) {
            try {
                while (c.moveToNext()) {
                    String title = c.getString(0);
                    String url = c.getString(1);
                    long created = c.getLong(2);
                    if (!isAllowedUrl(url)) continue;
                    long addDateSec = created > 0 ? (created / 1000L) : (System.currentTimeMillis() / 1000L);
                    sb.append("    <DT><A HREF=\"")
                      .append(escapeHtml(url))
                      .append("\" ADD_DATE=\"")
                      .append(addDateSec)
                      .append("\">")
                      .append(escapeHtml(TextUtils.isEmpty(title) ? url : title))
                      .append("</A>\n");
                    count++;
                }
            } finally {
                c.close();
            }
        }
        sb.append("</DL><p>\n");

        try (OutputStream os = context.getContentResolver().openOutputStream(destUri)) {
            if (os == null) throw new IllegalStateException("Cannot write destination file");
            os.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        return count;
    }

    public static int exportToJson(Context context, Uri destUri) throws Exception {
        JSONArray arr = new JSONArray();
        Cursor c = queryBookmarks(context);
        if (c != null) {
            try {
                while (c.moveToNext()) {
                    String title = c.getString(0);
                    String url = c.getString(1);
                    long created = c.getLong(2);
                    if (!isAllowedUrl(url)) continue;
                    JSONObject item = new JSONObject();
                    item.put("title", TextUtils.isEmpty(title) ? url : title);
                    item.put("url", url);
                    item.put("created", created);
                    arr.put(item);
                }
            } finally {
                c.close();
            }
        }
        JSONObject root = new JSONObject();
        root.put("format", "browser-revived-bookmarks-v1");
        root.put("exportedAt", System.currentTimeMillis());
        root.put("bookmarks", arr);

        try (OutputStream os = context.getContentResolver().openOutputStream(destUri)) {
            if (os == null) throw new IllegalStateException("Cannot write destination file");
            os.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        return arr.length();
    }

    /**
     * Auto-detects JSON or Netscape HTML bookmark files and imports unique http/https bookmarks.
     */
    public static int importFromUri(Context context, Uri srcUri) throws Exception {
        String content = readBoundedText(context, srcUri);
        String trimmed = content.trim();
        Set<String> existingUrls = loadExistingBookmarkUrls(context);
        int imported = 0;

        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            JSONArray arr;
            if (trimmed.startsWith("[")) {
                arr = new JSONArray(trimmed);
            } else {
                JSONObject root = new JSONObject(trimmed);
                arr = root.optJSONArray("bookmarks");
            }
            if (arr != null) {
                for (int i = 0; i < arr.length() && imported < MAX_IMPORT_ITEMS; i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj == null) continue;
                    String url = obj.optString("url", "").trim();
                    String title = obj.optString("title", url).trim();
                    if (insertIfNew(context, existingUrls, title, url)) {
                        imported++;
                    }
                }
            }
        } else {
            Matcher m = HTML_LINK_PATTERN.matcher(content);
            while (m.find() && imported < MAX_IMPORT_ITEMS) {
                String url = unescapeHtml(m.group(1)).trim();
                String title = unescapeHtml(m.group(2)).replaceAll("<[^>]+>", "").trim();
                if (insertIfNew(context, existingUrls, title, url)) {
                    imported++;
                }
            }
        }
        if (imported > 0) {
            CloudSyncManager.getInstance(context).markBookmarksDirty();
        }
        return imported;
    }

    private static boolean insertIfNew(Context context, Set<String> existingUrls,
            String title, String url) {
        if (!isAllowedUrl(url) || url.length() > 2048 || existingUrls.contains(url)) {
            return false;
        }
        String safeTitle = TextUtils.isEmpty(title) ? url : title;
        if (safeTitle.length() > 200) safeTitle = safeTitle.substring(0, 200);

        ContentValues values = new ContentValues();
        values.put(BrowserContract.Bookmarks.TITLE, safeTitle);
        values.put(BrowserContract.Bookmarks.URL, url);
        values.put(BrowserContract.Bookmarks.IS_FOLDER, 0);
        values.put(BrowserContract.Bookmarks.PARENT, 1L);
        context.getContentResolver().insert(BookmarkUtils.getBookmarksUri(context), values);
        existingUrls.add(url);
        return true;
    }

    private static Cursor queryBookmarks(Context context) {
        ContentResolver cr = context.getContentResolver();
        return cr.query(
                BookmarkUtils.getBookmarksUri(context),
                new String[] {
                        BrowserContract.Bookmarks.TITLE,
                        BrowserContract.Bookmarks.URL,
                        BrowserContract.Bookmarks.DATE_CREATED
                },
                BrowserContract.Bookmarks.IS_FOLDER + "=0 AND "
                        + BrowserContract.Bookmarks.IS_DELETED + "=0",
                null,
                BrowserContract.Bookmarks.DATE_CREATED + " ASC");
    }

    private static Set<String> loadExistingBookmarkUrls(Context context) {
        Set<String> set = new HashSet<>();
        Cursor c = queryBookmarks(context);
        if (c != null) {
            try {
                while (c.moveToNext()) {
                    String u = c.getString(1);
                    if (u != null) set.add(u);
                }
            } finally {
                c.close();
            }
        }
        return set;
    }

    private static String readBoundedText(Context context, Uri uri) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IllegalStateException("Cannot open file");
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                char[] buf = new char[4096];
                int n;
                int total = 0;
                while ((n = br.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_IMPORT_BYTES) break;
                    sb.append(buf, 0, n);
                }
            }
        }
        return sb.toString();
    }

    private static boolean isAllowedUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String unescapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&quot;", "\"")
                .replace("&gt;", ">")
                .replace("&lt;", "<")
                .replace("&amp;", "&");
    }
}
