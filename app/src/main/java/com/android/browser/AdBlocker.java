package com.android.browser;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.webkit.WebResourceResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedList;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * uBlock-inspired ad & tracker blocker supporting:
 * 1. Domain & subdomain blocking (hosts + ||domain.com^)
 * 2. $third-party rules & @@|| exception allowlists
 * 3. URL path/substring rules (/pagead/, /adservice/, etc.) for first-party ads
 * 4. Cosmetic CSS element hiding (##selector and domain.com##selector)
 * 5. Main-frame ad pop-up/redirect blocking
 * 6. Tracking query-parameter stripping (utm_*, fbclid, gclid, etc.)
 * 7. Per-site whitelist + AdGuard Mobile / EasyList / Peter Lowe / StevenBlack / Custom / Local lists
 */
public class AdBlocker {
    private static final String TAG = "AdBlocker";
    private static final String ASSET_PATH = "adblock_hosts.txt";
    private static final String SAVED_LIST_FILENAME = "adblock_custom_list.txt";
    private static final String PREF_WHITELIST = "adblock_whitelist";
    private static final String STATS_PREFS = "br_adblock_stats_v1";
    private static final String KEY_HOST_COUNTS = "blocked_host_counts_json";
    private static final int MAX_TRACKED_HOSTS = 80;

    public static final class BlockedEntry {
        public final String host;
        public final int count;

        public BlockedEntry(String host, int count) {
            this.host = host;
            this.count = count;
        }
    }

    private static final Object STATS_LOCK = new Object();
    private static final Map<String, Integer> sHostCounts = new HashMap<String, Integer>();
    private static boolean sCountsLoaded = false;

    public static final String SOURCE_BUILTIN = "builtin";
    public static final String SOURCE_ADGUARD_MOBILE = "adguard_mobile";
    public static final String SOURCE_EASYLIST = "easylist";
    public static final String SOURCE_PETER_LOWE = "peter_lowe";
    public static final String SOURCE_STEVENBLACK = "stevenblack";
    public static final String SOURCE_CUSTOM_URL = "custom_url";
    public static final String SOURCE_LOCAL_FILE = "local_file";

    public static final String URL_ADGUARD_MOBILE =
            "https://filters.adtidy.org/extension/ublock/filters/11.txt";
    public static final String URL_EASYLIST =
            "https://easylist.to/easylist/easylist.txt";
    public static final String URL_PETER_LOWE =
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext";
    public static final String URL_STEVENBLACK =
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts";

    // Built-in generic cosmetic selectors (collapse empty ad boxes even when using hosts-only lists)
    private static final String BUILTIN_COSMETIC_CSS =
            "ins.adsbygoogle,.adsbygoogle,[id^='google_ads_iframe'],[id^='div-gpt-ad'],"
            + "[data-ad-slot],[data-ad-client],[data-google-query-id],"
            + ".ad-container,.ad-wrapper,.ad-banner,.ad-slot,.ad-box,.ad-unit,.ad-placeholder,"
            + ".adsbox,.advertisement,.sponsored-ad,.sticky-ad,.bottom-ad,"
            + "iframe[src*='doubleclick.net'],iframe[src*='googlesyndication.com'],"
            + "iframe[src*='adnxs.com'],iframe[src*='taboola.com'],iframe[src*='outbrain.com'],"
            + "#taboola-below-article-thumbnails,.trc_rbox_container,.OUTBRAIN,"
            + "ytd-promoted-sparkles-web-renderer,ytd-display-ad-renderer,ytm-promoted-sparkles-web-renderer"
            + "{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;}";

    // Built-in high-confidence URL path rules (catches first-party ads even with compact hosts lists)
    private static final List<String> BUILTIN_PATH_PATTERNS = Arrays.asList(
            "/pagead/js/", "/pagead/ads?", "/pagead/show_ads",
            "/adservice/ads", "/ads/banner", "/ads/popunder",
            "/doubleclick/ad", "/gpt/pubads", "/prebid.js",
            "/popunder.js", "/adserver/ad", "/sponsor/ad"
    );

    // Tracking query parameters to strip (uBlock removeparam style)
    private static final Set<String> TRACKING_PARAMS = new HashSet<String>(Arrays.asList(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id",
            "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid",
            "mc_cid", "mc_eid", "igshid", "ref_src", "spm", "_hsenc", "_hsmi", "oly_enc_id"
    ));

    private static final class RuleSet {
        final Set<String> blockedHosts = new HashSet<String>(4096);
        final Set<String> thirdPartyBlockedHosts = new HashSet<String>(1024);
        final Set<String> allowedHosts = new HashSet<String>(256);
        final List<String> pathPatterns = new ArrayList<String>(256);
        final List<String> genericCosmetics = new ArrayList<String>(256);
        final Map<String, List<String>> domainCosmetics = new HashMap<String, List<String>>(256);

        int totalCount() {
            int c = blockedHosts.size() + thirdPartyBlockedHosts.size()
                    + pathPatterns.size() + genericCosmetics.size();
            for (List<String> l : domainCosmetics.values()) c += l.size();
            return c;
        }
    }

    private static volatile RuleSet sRules = new RuleSet();
    private static volatile boolean sEnabled = false;
    private static volatile Set<String> sWhitelistedHosts = Collections.emptySet();

    public static boolean isEnabled() {
        return sEnabled;
    }

    public static void setEnabled(boolean enabled) {
        sEnabled = enabled;
    }

    public interface Callback {
        void onComplete(boolean success, int count, String errorMessage);
    }

    public static int getLoadedCount() {
        return sRules.totalCount();
    }

    public static void init(final Context context) {
        final Context appCtx = context.getApplicationContext();
        sEnabled = BrowserSettings.getInstance().isAdBlockEnabled();
        Set<String> savedWl = BrowserSettings.getInstance().getPreferences()
                .getStringSet(PREF_WHITELIST, null);
        if (savedWl != null) {
            sWhitelistedHosts = new HashSet<String>(savedWl);
        } else {
            sWhitelistedHosts = Collections.emptySet();
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                loadActiveListSync(appCtx);
            }
        }, "AdBlocker-Init").start();
    }

    public static void loadBuiltinAsync(final Context context, final Callback callback) {
        final Context appCtx = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                File custom = new File(appCtx.getFilesDir(), SAVED_LIST_FILENAME);
                if (custom.exists()) {
                    custom.delete();
                }
                RuleSet parsed = parseBuiltin(appCtx);
                sRules = parsed;
                postResult(callback, true, parsed.totalCount(), null);
            }
        }, "AdBlocker-Builtin").start();
    }

    public static void downloadList(final Context context, final String urlString, final Callback callback) {
        final Context appCtx = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(urlString);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.setInstanceFollowRedirects(true);
                    conn.setRequestProperty("User-Agent", "BrowserRevived/1.4");
                    int code = conn.getResponseCode();
                    if (code != HttpURLConnection.HTTP_OK) {
                        postResult(callback, false, getLoadedCount(), "HTTP " + code);
                        return;
                    }
                    File tmpFile = new File(appCtx.getFilesDir(), SAVED_LIST_FILENAME + ".tmp");
                    try (InputStream in = conn.getInputStream();
                         OutputStream out = new FileOutputStream(tmpFile)) {
                        byte[] buf = new byte[8192];
                        int n;
                        int total = 0;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            if (total > 12 * 1024 * 1024) break; // 12 MB safety cap
                            out.write(buf, 0, n);
                        }
                    }
                    RuleSet parsed;
                    try (InputStream fin = new FileInputStream(tmpFile)) {
                        parsed = parseStream(fin);
                    }
                    if (parsed.totalCount() == 0) {
                        tmpFile.delete();
                        postResult(callback, false, getLoadedCount(), "No valid rules found");
                        return;
                    }
                    File finalFile = new File(appCtx.getFilesDir(), SAVED_LIST_FILENAME);
                    if (finalFile.exists()) finalFile.delete();
                    tmpFile.renameTo(finalFile);
                    sRules = parsed;
                    postResult(callback, true, parsed.totalCount(), null);
                } catch (Exception e) {
                    Log.w(TAG, "Download failed: " + urlString, e);
                    postResult(callback, false, getLoadedCount(), e.getMessage());
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }, "AdBlocker-Download").start();
    }

    public static void importFromUri(final Context context, final Uri fileUri, final Callback callback) {
        final Context appCtx = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File tmpFile = new File(appCtx.getFilesDir(), SAVED_LIST_FILENAME + ".tmp");
                    try (InputStream in = appCtx.getContentResolver().openInputStream(fileUri);
                         OutputStream out = new FileOutputStream(tmpFile)) {
                        if (in == null) {
                            postResult(callback, false, getLoadedCount(), "Could not open file");
                            return;
                        }
                        byte[] buf = new byte[8192];
                        int n;
                        int total = 0;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            if (total > 12 * 1024 * 1024) break;
                            out.write(buf, 0, n);
                        }
                    }
                    RuleSet parsed;
                    try (InputStream fin = new FileInputStream(tmpFile)) {
                        parsed = parseStream(fin);
                    }
                    if (parsed.totalCount() == 0) {
                        tmpFile.delete();
                        postResult(callback, false, getLoadedCount(), "No valid rules found in file");
                        return;
                    }
                    File finalFile = new File(appCtx.getFilesDir(), SAVED_LIST_FILENAME);
                    if (finalFile.exists()) finalFile.delete();
                    tmpFile.renameTo(finalFile);
                    sRules = parsed;
                    postResult(callback, true, parsed.totalCount(), null);
                } catch (Exception e) {
                    Log.w(TAG, "Import failed", e);
                    postResult(callback, false, getLoadedCount(), e.getMessage());
                }
            }
        }, "AdBlocker-Import").start();
    }

    private static void loadActiveListSync(Context appCtx) {
        String source = BrowserSettings.getInstance().getAdBlockSource();
        File customFile = new File(appCtx.getFilesDir(), SAVED_LIST_FILENAME);
        if (!SOURCE_BUILTIN.equals(source) && customFile.exists() && customFile.length() > 0) {
            try (InputStream in = new FileInputStream(customFile)) {
                RuleSet parsed = parseStream(in);
                if (parsed.totalCount() > 0) {
                    sRules = parsed;
                    return;
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed reading saved blocklist, falling back to built-in", e);
            }
        }
        sRules = parseBuiltin(appCtx);
    }

    private static RuleSet parseBuiltin(Context appCtx) {
        try (InputStream in = appCtx.getAssets().open(ASSET_PATH)) {
            return parseStream(in);
        } catch (Exception e) {
            return new RuleSet();
        }
    }

    private static RuleSet parseStream(InputStream in) throws IOException {
        RuleSet rs = new RuleSet();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        String line;
        while ((line = reader.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) {
                continue;
            }

            // 1. Cosmetic filtering rules: ##selector or domain1,domain2##selector
            int cosIdx = line.indexOf("##");
            if (cosIdx >= 0 && !line.contains("#@#") && !line.contains("#?#") && !line.contains(":has(")) {
                String domainsPart = line.substring(0, cosIdx).trim();
                String selector = line.substring(cosIdx + 2).trim();
                if (selector.isEmpty() || selector.length() > 160 || selector.contains("{") || selector.contains("}")) {
                    continue;
                }
                if (domainsPart.isEmpty()) {
                    if (rs.genericCosmetics.size() < 400) {
                        rs.genericCosmetics.add(selector);
                    }
                } else {
                    String[] domains = domainsPart.split(",");
                    for (String d : domains) {
                        d = d.trim().toLowerCase(Locale.ROOT);
                        if (d.isEmpty() || d.startsWith("~") || !d.contains(".")) continue;
                        if (d.startsWith("www.")) d = d.substring(4);
                        List<String> list = rs.domainCosmetics.get(d);
                        if (list == null) {
                            if (rs.domainCosmetics.size() >= 3000) continue;
                            list = new ArrayList<String>(4);
                            rs.domainCosmetics.put(d, list);
                        }
                        if (list.size() < 25) {
                            list.add(selector);
                        }
                    }
                }
                continue;
            }

            // Skip hosts comments (#...) only for non-cosmetic lines
            int hash = line.indexOf('#');
            if (hash >= 0) {
                line = line.substring(0, hash).trim();
                if (line.isEmpty()) continue;
            }

            // 2. Exception rules: @@||domain.com^
            if (line.startsWith("@@||")) {
                String rest = line.substring(4);
                int end = indexOfAny(rest, '^', '$', '/');
                String host = (end >= 0 ? rest.substring(0, end) : rest).toLowerCase(Locale.ROOT);
                if (isValidHost(host)) {
                    rs.allowedHosts.add(host);
                }
                continue;
            }

            // 3. Adblock network rules: ||domain.com^[$options] or ||domain.com/path
            if (line.startsWith("||")) {
                String opts = "";
                int dollar = line.indexOf('$');
                String rulePart = line.substring(2);
                if (dollar >= 0) {
                    opts = line.substring(dollar + 1).toLowerCase(Locale.ROOT);
                    rulePart = line.substring(2, dollar);
                }
                // Skip complex modifier rules we shouldn't misapply
                if (opts.contains("domain=") || opts.contains("csp=") || opts.contains("redirect")) {
                    continue;
                }
                boolean thirdPartyOnly = opts.contains("third-party") || opts.contains("3p");
                int caret = rulePart.indexOf('^');
                int slash = rulePart.indexOf('/');
                if (slash < 0) {
                    String host = (caret >= 0 ? rulePart.substring(0, caret) : rulePart)
                            .toLowerCase(Locale.ROOT);
                    if (isValidHost(host)) {
                        if (thirdPartyOnly) {
                            rs.thirdPartyBlockedHosts.add(host);
                        } else {
                            rs.blockedHosts.add(host);
                        }
                    }
                } else if (rs.pathPatterns.size() < 600 && !rulePart.contains("*")) {
                    String clean = rulePart.replace("^", "").toLowerCase(Locale.ROOT);
                    if (clean.length() >= 8 && clean.length() <= 120) {
                        rs.pathPatterns.add(clean);
                    }
                }
                continue;
            }

            // 4. Pure URL path rules: /ads/banner.js or /pagead/
            if (line.startsWith("/") && !line.endsWith("/") && !line.contains("*")
                    && !line.contains("$") && rs.pathPatterns.size() < 600) {
                String p = line.replace("^", "").toLowerCase(Locale.ROOT);
                if (p.length() >= 8 && p.length() <= 100) {
                    rs.pathPatterns.add(p);
                }
                continue;
            }

            // 5. Hosts-file format: "0.0.0.0 domain.com" or bare "domain.com"
            String[] parts = line.split("\\s+");
            String host = null;
            if (parts.length >= 2 && (parts[0].equals("0.0.0.0") || parts[0].equals("127.0.0.1") || parts[0].equals("::1"))) {
                host = parts[1].toLowerCase(Locale.ROOT);
            } else if (parts.length == 1) {
                host = parts[0].toLowerCase(Locale.ROOT);
            }
            if (isValidHost(host)) {
                rs.blockedHosts.add(host);
            }
        }
        return rs;
    }

    private static int indexOfAny(String s, char a, char b, char c) {
        int best = -1;
        int ia = s.indexOf(a);
        int ib = s.indexOf(b);
        int ic = s.indexOf(c);
        if (ia >= 0) best = ia;
        if (ib >= 0 && (best < 0 || ib < best)) best = ib;
        if (ic >= 0 && (best < 0 || ic < best)) best = ic;
        return best;
    }

    private static boolean isValidHost(String host) {
        return host != null
                && !host.isEmpty()
                && host.contains(".")
                && !host.equals("localhost")
                && !host.equals("localhost.localdomain")
                && !host.equals("broadcasthost")
                && !host.equals("local")
                && !host.equals("0.0.0.0")
                && !host.contains("/")
                && !host.contains("*")
                && !host.contains("$");
    }

    public static String normalizeHost(String urlOrHost) {
        if (urlOrHost == null || urlOrHost.isEmpty()) return null;
        String host = urlOrHost;
        if (host.contains("://")) {
            try {
                host = Uri.parse(host).getHost();
            } catch (Throwable ignored) {
                return null;
            }
        }
        if (host == null || host.isEmpty()) return null;
        host = host.toLowerCase(Locale.ROOT);
        if (host.startsWith("www.")) {
            host = host.substring(4);
        }
        return host;
    }

    public static boolean isSiteWhitelisted(String urlOrHost) {
        String host = normalizeHost(urlOrHost);
        return host != null && sWhitelistedHosts.contains(host);
    }

    public static boolean toggleSiteWhitelist(Context context, String urlOrHost) {
        String host = normalizeHost(urlOrHost);
        if (host == null) return false;
        Set<String> next = new HashSet<String>(sWhitelistedHosts);
        boolean nowWhitelisted;
        if (next.contains(host)) {
            next.remove(host);
            nowWhitelisted = false;
        } else {
            next.add(host);
            nowWhitelisted = true;
        }
        sWhitelistedHosts = next;
        BrowserSettings.getInstance().getPreferences()
                .edit()
                .putStringSet(PREF_WHITELIST, new HashSet<String>(next))
                .apply();
        return nowWhitelisted;
    }

    public static boolean isAd(String url) {
        return isAd(url, null);
    }

    /**
     * Evaluates @@ exceptions, domain rules, $third-party rules, and URL path rules.
     */
    public static boolean isAd(String url, String pageHost) {
        if (url == null || url.isEmpty()) return false;
        RuleSet rs = sRules;
        try {
            Uri uri = Uri.parse(url);
            String rawHost = uri.getHost();
            if (rawHost == null || rawHost.isEmpty()) return false;
            String host = rawHost.toLowerCase(Locale.ROOT);

            // 1. Check @@|| exception allowlist first
            if (matchesHostSet(host, rs.allowedHosts)) {
                return false;
            }

            // 2. Check unconditional domain/subdomain blocklist
            if (matchesHostSet(host, rs.blockedHosts)) {
                return true;
            }

            // 3. Check $third-party blocklist only when request is cross-site
            if (!rs.thirdPartyBlockedHosts.isEmpty() && isThirdParty(host, pageHost)) {
                if (matchesHostSet(host, rs.thirdPartyBlockedHosts)) {
                    return true;
                }
            }

            // 4. Check built-in + loaded URL path/substring patterns (catches first-party ads)
            String lowerUrl = url.toLowerCase(Locale.ROOT);
            for (int i = 0; i < BUILTIN_PATH_PATTERNS.size(); i++) {
                if (lowerUrl.contains(BUILTIN_PATH_PATTERNS.get(i))) {
                    return true;
                }
            }
            List<String> extraPaths = rs.pathPatterns;
            for (int i = 0; i < extraPaths.size(); i++) {
                if (lowerUrl.contains(extraPaths.get(i))) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static boolean matchesHostSet(String host, Set<String> set) {
        if (set.isEmpty()) return false;
        String cur = host;
        while (cur != null && !cur.isEmpty()) {
            if (set.contains(cur)) return true;
            int dot = cur.indexOf('.');
            if (dot < 0 || dot == cur.length() - 1) break;
            cur = cur.substring(dot + 1);
        }
        return false;
    }

    private static boolean isThirdParty(String requestHost, String pageHost) {
        if (TextUtils.isEmpty(pageHost)) return true;
        String normReq = requestHost.startsWith("www.") ? requestHost.substring(4) : requestHost;
        String normPage = pageHost.startsWith("www.") ? pageHost.substring(4) : pageHost;
        if (normReq.equals(normPage)) return false;
        return !baseDomain(normReq).equals(baseDomain(normPage));
    }

    private static String baseDomain(String host) {
        String[] parts = host.split("\\.");
        if (parts.length <= 2) return host;
        return parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    /**
     * Returns a lightweight JS snippet that injects cosmetic CSS (built-in + loaded generic +
     * domain-specific rules) to collapse empty ad containers on the current page.
     */
    public static String getCosmeticCssJs(String pageHost) {
        RuleSet rs = sRules;
        StringBuilder css = new StringBuilder(1024);
        css.append(BUILTIN_COSMETIC_CSS);

        if (!rs.genericCosmetics.isEmpty()) {
            int limit = Math.min(rs.genericCosmetics.size(), 250);
            for (int i = 0; i < limit; i++) {
                if (i > 0) css.append(',');
                css.append(rs.genericCosmetics.get(i));
            }
            css.append("{display:none!important;}");
        }

        String norm = normalizeHost(pageHost);
        if (norm != null && !rs.domainCosmetics.isEmpty()) {
            String cur = norm;
            List<String> matched = new ArrayList<String>();
            while (cur != null && !cur.isEmpty()) {
                List<String> rules = rs.domainCosmetics.get(cur);
                if (rules != null) matched.addAll(rules);
                int dot = cur.indexOf('.');
                if (dot < 0 || dot == cur.length() - 1) break;
                cur = cur.substring(dot + 1);
            }
            if (!matched.isEmpty()) {
                for (int i = 0; i < matched.size(); i++) {
                    if (i > 0) css.append(',');
                    css.append(matched.get(i));
                }
                css.append("{display:none!important;}");
            }
        }

        String quotedCss = JSONObject.quote(css.toString());
        return "(function(){try{"
                + "var s=document.getElementById('__br_cosmetic');"
                + "if(!s){s=document.createElement('style');s.id='__br_cosmetic';"
                + "(document.head||document.documentElement).appendChild(s);}"
                + "s.textContent=" + quotedCss + ";"
                + "}catch(e){}})();";
    }

    /**
     * Strips common tracking parameters (utm_*, fbclid, gclid, etc.) from http/https URLs.
     */
    public static String stripTrackingParams(String url) {
        if (url == null || !url.contains("?")) return url;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return url;
        try {
            Uri uri = Uri.parse(url);
            Set<String> names = uri.getQueryParameterNames();
            if (names == null || names.isEmpty()) return url;
            boolean changed = false;
            for (String n : names) {
                if (TRACKING_PARAMS.contains(n.toLowerCase(Locale.ROOT))) {
                    changed = true;
                    break;
                }
            }
            if (!changed) return url;
            Uri.Builder b = uri.buildUpon().clearQuery();
            for (String n : names) {
                if (!TRACKING_PARAMS.contains(n.toLowerCase(Locale.ROOT))) {
                    for (String v : uri.getQueryParameters(n)) {
                        b.appendQueryParameter(n, v);
                    }
                }
            }
            return b.build().toString();
        } catch (Throwable ignored) {
            return url;
        }
    }

    public static WebResourceResponse createEmptyResponse() {
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Cache-Control", "no-store, no-cache, must-revalidate");
        headers.put("Pragma", "no-cache");
        headers.put("Expires", "0");
        return new WebResourceResponse("text/plain", "utf-8", 200, "OK", headers,
                new ByteArrayInputStream(new byte[0]));
    }

    private static void postResult(final Callback callback, final boolean success,
            final int count, final String error) {
        if (callback == null) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                callback.onComplete(success, count, error);
            }
        });
    }

    // ==================== Local Ad & Tracker Statistics ====================

    private static String dayKey(Calendar cal) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd", Locale.US);
        return "day_" + fmt.format(cal.getTime());
    }

    private static void ensureCountsLoadedLocked(Context appCtx) {
        if (sCountsLoaded) return;
        sCountsLoaded = true;
        sHostCounts.clear();
        try {
            String raw = appCtx.getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_HOST_COUNTS, "{}");
            JSONObject obj = new JSONObject(raw);
            java.util.Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String k = it.next();
                int v = obj.optInt(k, 0);
                if (v > 0) sHostCounts.put(k, v);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void persistCountsLocked(Context appCtx) {
        try {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, Integer> e : sHostCounts.entrySet()) {
                obj.put(e.getKey(), e.getValue());
            }
            appCtx.getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_HOST_COUNTS, obj.toString())
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Records a blocked ad/tracker for Today / This Week counters and per-host block counts.
     * Skipped in Incognito so private browsing leaves zero trace.
     */
    public static void recordBlocked(Context context, String blockedUrl,
            String pageHost, boolean isPrivate) {
        if (isPrivate || context == null || TextUtils.isEmpty(blockedUrl)) return;
        final Context appCtx = context.getApplicationContext();
        String blockedHost = normalizeHost(blockedUrl);
        if (blockedHost == null) blockedHost = blockedUrl;

        synchronized (STATS_LOCK) {
            android.content.SharedPreferences sp =
                    appCtx.getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE);
            String today = dayKey(Calendar.getInstance());
            int cur = sp.getInt(today, 0);
            sp.edit().putInt(today, cur + 1).apply();

            ensureCountsLoadedLocked(appCtx);
            Integer prev = sHostCounts.get(blockedHost);
            if (prev != null) {
                sHostCounts.put(blockedHost, prev + 1);
            } else {
                if (sHostCounts.size() >= MAX_TRACKED_HOSTS) {
                    // Drop lowest-count host to stay bounded
                    String minKey = null;
                    int minVal = Integer.MAX_VALUE;
                    for (Map.Entry<String, Integer> e : sHostCounts.entrySet()) {
                        if (e.getValue() < minVal) {
                            minVal = e.getValue();
                            minKey = e.getKey();
                        }
                    }
                    if (minKey != null) sHostCounts.remove(minKey);
                }
                sHostCounts.put(blockedHost, 1);
            }
            persistCountsLocked(appCtx);
        }
    }

    public static int getBlockedTodayCount(Context context) {
        if (context == null) return 0;
        synchronized (STATS_LOCK) {
            android.content.SharedPreferences sp = context.getApplicationContext()
                    .getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE);
            return sp.getInt(dayKey(Calendar.getInstance()), 0);
        }
    }

    public static int getBlockedWeekCount(Context context) {
        if (context == null) return 0;
        synchronized (STATS_LOCK) {
            android.content.SharedPreferences sp = context.getApplicationContext()
                    .getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE);
            Calendar cal = Calendar.getInstance();
            int total = 0;
            for (int i = 0; i < 7; i++) {
                total += sp.getInt(dayKey(cal), 0);
                cal.add(Calendar.DAY_OF_YEAR, -1);
            }
            return total;
        }
    }

    public static List<BlockedEntry> getRecentBlocked(Context context) {
        if (context == null) return Collections.emptyList();
        synchronized (STATS_LOCK) {
            ensureCountsLoadedLocked(context.getApplicationContext());
            List<BlockedEntry> list = new ArrayList<BlockedEntry>(sHostCounts.size());
            for (Map.Entry<String, Integer> e : sHostCounts.entrySet()) {
                list.add(new BlockedEntry(e.getKey(), e.getValue()));
            }
            Collections.sort(list, new java.util.Comparator<BlockedEntry>() {
                @Override
                public int compare(BlockedEntry a, BlockedEntry b) {
                    return Integer.compare(b.count, a.count);
                }
            });
            return list;
        }
    }

    public static void clearStats(Context context) {
        if (context == null) return;
        synchronized (STATS_LOCK) {
            sHostCounts.clear();
            sCountsLoaded = true;
            context.getApplicationContext()
                    .getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE)
                    .edit().clear().apply();
        }
    }
}
