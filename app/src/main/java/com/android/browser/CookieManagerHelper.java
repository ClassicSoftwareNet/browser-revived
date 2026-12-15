package com.android.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.text.InputType;
import android.webkit.CookieManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.android.browser.provider.BrowserContract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Native Cookie Viewer & Editor backed by Android's CookieManager.
 * Automatically tracks origins that set cookies (and scans recent history + current page)
 * since Android's CookieManager API does not expose a domain enumeration method.
 */
public final class CookieManagerHelper {

    private static final String PREFS_NAME = "br_cookie_origins";
    private static final String KEY_ORIGINS = "origins";
    private static final int MAX_TRACKED_ORIGINS = 300;

    private CookieManagerHelper() {}

    public static final class CookieEntry {
        public final String name;
        public final String value;

        CookieEntry(String name, String value) {
            this.name = name;
            this.value = value;
        }
    }

    private static final class SiteCookies {
        final String origin;
        final String host;
        final List<CookieEntry> cookies;

        SiteCookies(String origin, String host, List<CookieEntry> cookies) {
            this.origin = origin;
            this.host = host;
            this.cookies = cookies;
        }
    }

    public static String normalizeOrigin(String rawUrl) {
        if (rawUrl == null) return null;
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) return null;
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            trimmed = "https://" + trimmed;
        }
        try {
            Uri uri = Uri.parse(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || host.isEmpty()) return null;
            scheme = scheme.toLowerCase(Locale.US);
            if (!"http".equals(scheme) && !"https".equals(scheme)) return null;
            host = host.toLowerCase(Locale.US);
            int port = uri.getPort();
            if (port > 0) {
                return scheme + "://" + host + ":" + port;
            }
            return scheme + "://" + host;
        } catch (Exception e) {
            return null;
        }
    }

    private static String extractHost(String origin) {
        try {
            Uri uri = Uri.parse(origin);
            String host = uri.getHost();
            return (host != null) ? host.toLowerCase(Locale.US) : origin;
        } catch (Exception e) {
            return origin;
        }
    }

    /**
     * Called from Tab.onPageFinished (non-Incognito) to remember origins that have cookies.
     */
    public static void recordOriginIfCookiesExist(Context context, String url) {
        if (context == null || url == null) return;
        final String origin = normalizeOrigin(url);
        if (origin == null) return;
        try {
            String raw = CookieManager.getInstance().getCookie(origin);
            if (raw == null || raw.trim().isEmpty()) return;
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            Set<String> existing = prefs.getStringSet(KEY_ORIGINS, null);
            if (existing != null && existing.contains(origin)) return;
            Set<String> updated = new HashSet<String>();
            if (existing != null) updated.addAll(existing);
            if (updated.size() >= MAX_TRACKED_ORIGINS) {
                // Keep bounded
                updated.remove(updated.iterator().next());
            }
            updated.add(origin);
            prefs.edit().putStringSet(KEY_ORIGINS, updated).apply();
        } catch (Throwable ignored) {
        }
    }

    public static void clearTrackedOrigins(Context context) {
        if (context == null) return;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_ORIGINS)
                .apply();
    }

    public static List<CookieEntry> getCookiesForOrigin(String origin) {
        List<CookieEntry> out = new ArrayList<CookieEntry>();
        if (origin == null) return out;
        try {
            String raw = CookieManager.getInstance().getCookie(origin);
            if (raw == null || raw.trim().isEmpty()) return out;
            String[] parts = raw.split(";");
            for (String part : parts) {
                String p = part.trim();
                if (p.isEmpty()) continue;
                int eq = p.indexOf('=');
                if (eq > 0) {
                    String name = p.substring(0, eq).trim();
                    String val = p.substring(eq + 1).trim();
                    out.add(new CookieEntry(name, val));
                } else {
                    out.add(new CookieEntry(p, ""));
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static void setCookie(Context context, String origin, String name, String value) {
        if (origin == null || name == null || name.trim().isEmpty()) return;
        String cleanName = name.trim().replace(";", "").replace("=", "");
        String cleanVal = (value != null) ? value.replace("\r", "").replace("\n", "") : "";
        boolean isHttps = origin.startsWith("https://");
        String cookieStr = cleanName + "=" + cleanVal + "; path=/" + (isHttps ? "; Secure" : "");
        CookieManager cm = CookieManager.getInstance();
        cm.setCookie(origin, cookieStr);
        cm.flush();
        recordOriginIfCookiesExist(context, origin);
    }

    public static void deleteCookie(String origin, String name) {
        if (origin == null || name == null || name.trim().isEmpty()) return;
        String cleanName = name.trim();
        CookieManager cm = CookieManager.getInstance();
        String host = extractHost(origin);
        // Expire on exact host and parent/dot-domain variants
        cm.setCookie(origin, cleanName + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/");
        cm.setCookie(origin, cleanName + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/; domain=" + host);
        cm.setCookie(origin, cleanName + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/; domain=." + host);
        int dot = host.indexOf('.');
        if (dot > 0 && host.indexOf('.', dot + 1) > 0) {
            String parentDomain = host.substring(dot);
            cm.setCookie(origin, cleanName + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/; domain=" + parentDomain);
        }
        cm.flush();
    }

    private static List<SiteCookies> collectSitesWithCookies(Context context, String currentPageUrl) {
        Map<String, String> candidates = new LinkedHashMap<String, String>();

        final String currentOrigin = normalizeOrigin(currentPageUrl);
        if (currentOrigin != null) {
            candidates.put(extractHost(currentOrigin), currentOrigin);
        }

        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        Set<String> tracked = prefs.getStringSet(KEY_ORIGINS, null);
        if (tracked != null) {
            for (String o : tracked) {
                String norm = normalizeOrigin(o);
                if (norm != null) {
                    String h = extractHost(norm);
                    if (!candidates.containsKey(h)) candidates.put(h, norm);
                }
            }
        }

        // Also scan recent History so sites visited before this update appear automatically
        Cursor c = null;
        try {
            c = context.getContentResolver().query(
                    BrowserContract.History.CONTENT_URI,
                    new String[] { BrowserContract.History.URL },
                    null, null,
                    BrowserContract.History.DATE_LAST_VISITED + " DESC");
            if (c != null) {
                int scanned = 0;
                while (c.moveToNext() && scanned < 150) {
                    String u = c.getString(0);
                    String norm = normalizeOrigin(u);
                    if (norm != null) {
                        String h = extractHost(norm);
                        if (!candidates.containsKey(h)) {
                            candidates.put(h, norm);
                            scanned++;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try { c.close(); } catch (Exception ignored) {}
            }
        }

        List<SiteCookies> results = new ArrayList<SiteCookies>();
        for (Map.Entry<String, String> entry : candidates.entrySet()) {
            List<CookieEntry> list = getCookiesForOrigin(entry.getValue());
            if (!list.isEmpty()) {
                results.add(new SiteCookies(entry.getValue(), entry.getKey(), list));
            }
        }

        final String curHost = (currentOrigin != null) ? extractHost(currentOrigin) : null;
        Collections.sort(results, new Comparator<SiteCookies>() {
            @Override
            public int compare(SiteCookies a, SiteCookies b) {
                if (curHost != null) {
                    if (curHost.equals(a.host) && !curHost.equals(b.host)) return -1;
                    if (curHost.equals(b.host) && !curHost.equals(a.host)) return 1;
                }
                return a.host.compareToIgnoreCase(b.host);
            }
        });
        return results;
    }

    /**
     * Opens the top-level Holo Cookie Manager dialog listing all sites with cookies.
     */
    public static void showCookiesDialog(final Activity activity, final String currentPageUrl) {
        if (activity == null || activity.isFinishing()) return;

        final List<SiteCookies> sites = collectSitesWithCookies(activity, currentPageUrl);

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(R.string.cookies_manager_title)
                .setPositiveButton(R.string.cookies_inspect_domain, (d, w) ->
                        showInspectDomainDialog(activity, currentPageUrl))
                .setNegativeButton(android.R.string.ok, null);

        if (sites.isEmpty()) {
            builder.setMessage(R.string.cookies_none_found);
        } else {
            String[] labels = new String[sites.size()];
            for (int i = 0; i < sites.size(); i++) {
                SiteCookies sc = sites.get(i);
                labels[i] = activity.getString(R.string.cookies_site_item, sc.host, sc.cookies.size());
            }
            builder.setItems(labels, (d, which) ->
                    showSiteCookiesDialog(activity, sites.get(which).origin, currentPageUrl));
        }
        builder.show();
    }

    private static void showInspectDomainDialog(final Activity activity, final String currentPageUrl) {
        if (activity == null || activity.isFinishing()) return;
        LinearLayout box = makeDialogContainer(activity);
        final EditText etDomain = new EditText(activity);
        etDomain.setHint("example.com");
        etDomain.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        etDomain.setSingleLine(true);
        String curOrigin = normalizeOrigin(currentPageUrl);
        if (curOrigin != null) {
            etDomain.setText(extractHost(curOrigin));
            etDomain.setSelection(etDomain.getText().length());
        }
        box.addView(etDomain);

        new AlertDialog.Builder(activity)
                .setTitle(R.string.cookies_inspect_domain)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String origin = normalizeOrigin(etDomain.getText().toString());
                    if (origin == null) {
                        Toast.makeText(activity, R.string.cookies_invalid_domain, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    showSiteCookiesDialog(activity, origin, currentPageUrl);
                })
                .setNegativeButton(android.R.string.cancel, (d, w) ->
                        showCookiesDialog(activity, currentPageUrl))
                .show();
    }

    private static void showSiteCookiesDialog(
            final Activity activity,
            final String origin,
            final String currentPageUrl) {
        if (activity == null || activity.isFinishing()) return;
        final String host = extractHost(origin);
        final List<CookieEntry> cookies = getCookiesForOrigin(origin);

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(host)
                .setPositiveButton(R.string.cookies_add_action, (d, w) ->
                        showEditCookieDialog(activity, origin, null, currentPageUrl))
                .setNegativeButton(R.string.cookies_back_action, (d, w) ->
                        showCookiesDialog(activity, currentPageUrl));

        if (cookies.isEmpty()) {
            builder.setMessage(R.string.cookies_site_empty);
        } else {
            String[] items = new String[cookies.size()];
            for (int i = 0; i < cookies.size(); i++) {
                CookieEntry ce = cookies.get(i);
                String preview = ce.value.length() > 48
                        ? (ce.value.substring(0, 48) + "\u2026")
                        : ce.value;
                items[i] = ce.name + " = " + preview;
            }
            builder.setItems(items, (d, which) ->
                    showEditCookieDialog(activity, origin, cookies.get(which), currentPageUrl));
            builder.setNeutralButton(R.string.cookies_clear_site, (d, w) -> {
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.cookies_clear_site)
                        .setIconAttribute(android.R.attr.alertDialogIcon)
                        .setMessage(activity.getString(R.string.cookies_clear_site_confirm, host))
                        .setPositiveButton(R.string.cookies_delete_action, (d2, w2) -> {
                            for (CookieEntry ce : cookies) {
                                deleteCookie(origin, ce.name);
                            }
                            Toast.makeText(activity, R.string.cookies_cleared_toast, Toast.LENGTH_SHORT).show();
                            showSiteCookiesDialog(activity, origin, currentPageUrl);
                        })
                        .setNegativeButton(android.R.string.cancel, (d2, w2) ->
                                showSiteCookiesDialog(activity, origin, currentPageUrl))
                        .show();
            });
        }
        builder.show();
    }

    private static void showEditCookieDialog(
            final Activity activity,
            final String origin,
            final CookieEntry existing,
            final String currentPageUrl) {
        if (activity == null || activity.isFinishing()) return;
        LinearLayout box = makeDialogContainer(activity);

        TextView tvName = new TextView(activity);
        tvName.setText(R.string.cookies_name_label);
        tvName.setTextSize(13f);
        box.addView(tvName);

        final EditText etName = new EditText(activity);
        etName.setSingleLine(true);
        if (existing != null) {
            etName.setText(existing.name);
        }
        box.addView(etName);

        TextView tvValue = new TextView(activity);
        tvValue.setText(R.string.cookies_value_label);
        tvValue.setTextSize(13f);
        box.addView(tvValue);

        final EditText etValue = new EditText(activity);
        etValue.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        etValue.setMaxLines(6);
        if (existing != null) {
            etValue.setText(existing.value);
        }
        box.addView(etValue);

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(existing != null ? R.string.cookies_edit_title : R.string.cookies_add_action)
                .setView(box)
                .setPositiveButton(R.string.cookies_save_action, (d, w) -> {
                    String newName = etName.getText().toString().trim();
                    String newVal = etValue.getText().toString();
                    if (newName.isEmpty()) {
                        Toast.makeText(activity, R.string.cookies_name_required, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (existing != null && !existing.name.equals(newName)) {
                        deleteCookie(origin, existing.name);
                    }
                    setCookie(activity, origin, newName, newVal);
                    Toast.makeText(activity, R.string.cookies_saved_toast, Toast.LENGTH_SHORT).show();
                    showSiteCookiesDialog(activity, origin, currentPageUrl);
                })
                .setNegativeButton(android.R.string.cancel, (d, w) ->
                        showSiteCookiesDialog(activity, origin, currentPageUrl));

        if (existing != null) {
            builder.setNeutralButton(R.string.cookies_delete_action, (d, w) -> {
                deleteCookie(origin, existing.name);
                Toast.makeText(activity, R.string.cookies_deleted_toast, Toast.LENGTH_SHORT).show();
                showSiteCookiesDialog(activity, origin, currentPageUrl);
            });
        }
        builder.show();
    }

    private static LinearLayout makeDialogContainer(Activity act) {
        float d = act.getResources().getDisplayMetrics().density;
        int pad = (int) (18 * d);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, (int) (10 * d), pad, (int) (6 * d));
        return box;
    }
}
