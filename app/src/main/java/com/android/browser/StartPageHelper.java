package com.android.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.android.browser.search.SearchEngine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Generates and manages the minimal Ultra-Clean Holo Start Page (browser:home).
 */
public class StartPageHelper {

    public static final String START_PAGE_URL = "browser:home";
    private static final String PREF_SHORTCUTS_JSON = "start_page_shortcuts_v2";
    private static final String ICON_DIR_NAME = "startpage_icons_v2";
    private static volatile String sDefaultGlobeDataUri = null;

    public static class Shortcut {
        public final String title;
        public final String url;

        public Shortcut(String title, String url) {
            this.title = title;
            this.url = url;
        }
    }

    public static List<Shortcut> getShortcuts(Context context) {
        SharedPreferences prefs = BrowserSettings.getInstance().getPreferences();
        String json = prefs.getString(PREF_SHORTCUTS_JSON, null);
        if (json == null) {
            List<Shortcut> defaults = getDefaultShortcuts();
            saveShortcuts(context, defaults);
            return defaults;
        }
        List<Shortcut> list = new ArrayList<Shortcut>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    String t = o.optString("t", "");
                    String u = o.optString("u", "");
                    if (!TextUtils.isEmpty(u)) {
                        list.add(new Shortcut(TextUtils.isEmpty(t) ? hostFromUrl(u) : t, u));
                    }
                }
            }
        } catch (Throwable ignored) {
            return getDefaultShortcuts();
        }
        return list;
    }

    public static List<Shortcut> getDefaultShortcuts() {
        List<Shortcut> list = new ArrayList<Shortcut>();
        list.add(new Shortcut("Google", "https://www.google.com"));
        list.add(new Shortcut("YouTube", "https://www.youtube.com"));
        list.add(new Shortcut("Wikipedia", "https://www.wikipedia.org"));
        return list;
    }

    public static void saveShortcuts(Context context, List<Shortcut> shortcuts) {
        try {
            JSONArray arr = new JSONArray();
            for (Shortcut s : shortcuts) {
                JSONObject o = new JSONObject();
                o.put("t", s.title);
                o.put("u", s.url);
                arr.put(o);
            }
            BrowserSettings.getInstance().getPreferences()
                    .edit()
                    .putString(PREF_SHORTCUTS_JSON, arr.toString())
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static void addShortcut(Context context, String title, String url) {
        if (TextUtils.isEmpty(url)) return;
        String cleanUrl = url.trim();
        if (!cleanUrl.contains("://")) {
            cleanUrl = "https://" + cleanUrl;
        }
        String cleanTitle = TextUtils.isEmpty(title) ? hostFromUrl(cleanUrl) : title.trim();
        List<Shortcut> list = getShortcuts(context);
        list.add(new Shortcut(cleanTitle, cleanUrl));
        saveShortcuts(context, list);
    }

    public static void removeShortcut(Context context, int index) {
        List<Shortcut> list = getShortcuts(context);
        if (index >= 0 && index < list.size()) {
            list.remove(index);
            saveShortcuts(context, list);
        }
    }

    public static void resetShortcuts(Context context) {
        saveShortcuts(context, getDefaultShortcuts());
    }

    public static void showAddShortcutDialog(final Activity activity, final Runnable onSaved) {
        if (activity == null || activity.isFinishing()) return;
        float d = activity.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * d);
        box.setPadding(pad, (int) (10 * d), pad, (int) (6 * d));

        final EditText titleInput = new EditText(activity);
        titleInput.setHint(R.string.start_page_shortcut_name_hint);
        titleInput.setSingleLine(true);
        box.addView(titleInput);

        final EditText urlInput = new EditText(activity);
        urlInput.setHint("https://example.com");
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(urlInput);

        new AlertDialog.Builder(activity)
                .setTitle(R.string.start_page_add_shortcut)
                .setView(box)
                .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String u = urlInput.getText().toString().trim();
                        if (!TextUtils.isEmpty(u)) {
                            addShortcut(activity, titleInput.getText().toString(), u);
                            if (onSaved != null) onSaved.run();
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    public static void showEditShortcutDialog(final Activity activity, final int index,
            final Runnable onChanged) {
        if (activity == null || activity.isFinishing()) return;
        List<Shortcut> list = getShortcuts(activity);
        if (index < 0 || index >= list.size()) return;
        Shortcut item = list.get(index);

        new AlertDialog.Builder(activity)
                .setTitle(item.title)
                .setMessage(item.url)
                .setPositiveButton(R.string.remove, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        removeShortcut(activity, index);
                        if (onChanged != null) onChanged.run();
                    }
                })
                .setNeutralButton(R.string.start_page_reset, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        resetShortcuts(activity);
                        if (onChanged != null) onChanged.run();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    public static String buildHtml(Context context) {
        ThemeHelper.Palette p = ThemeHelper.getPalette(context);
        boolean light = p.isLight;
        String bg = light ? "#F2F2F2" : "#181818";
        String inputBg = light ? "#FFFFFF" : "#222222";
        String border = light ? "#CCCCCC" : "#3A3A3A";
        String textPrimary = light ? "#212121" : "#E0E0E0";
        String textSecondary = light ? "#757575" : "#9A9A9A";
        String accent = p.isCustom ? toHex(p.toolbarColor) : (light ? "#0099CC" : "#33B5E5");
        String pressHighlight = light ? "rgba(0,153,204,0.14)" : "rgba(51,181,229,0.18)";
        String iconStroke = light ? "#666666" : "#AAAAAA";

        List<Shortcut> shortcuts = getShortcuts(context);

        String titleApp = escapeHtml(context.getString(R.string.app_revived_name));
        String searchHint = escapeHtml(context.getString(R.string.start_page_search_hint));
        String addLabel = escapeHtml(context.getString(R.string.start_page_add));

        StringBuilder sb = new StringBuilder(4096);
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">");
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1\">");
        sb.append("<title>").append(titleApp).append("</title><style>");
        sb.append("*{box-sizing:border-box;-webkit-tap-highlight-color:transparent;user-select:none;-webkit-user-select:none;}");
        sb.append("html,body{margin:0;padding:0;min-height:100vh;background:").append(bg)
                .append(";color:").append(textPrimary)
                .append(";font-family:Roboto,sans-serif;}");
        sb.append("body{display:flex;align-items:center;justify-content:center;padding:24px 18px;}");
        sb.append(".wrap{width:100%;max-width:640px;margin-top:-6vh;}");
        sb.append(".search-form{display:flex;align-items:center;background:").append(inputBg)
                .append(";border:1px solid ").append(border)
                .append(";border-radius:2px;margin:0 auto 30px;max-width:520px;transition:border-color 0.15s;}");
        sb.append(".search-form:focus-within{border-color:").append(accent)
                .append(";box-shadow:inset 0 -2px 0 ").append(accent).append(";}");
        sb.append(".search-form input{flex:1;border:0;outline:0;background:transparent;color:").append(textPrimary)
                .append(";font-size:15px;padding:12px 14px;font-family:inherit;user-select:text;-webkit-user-select:text;}");
        sb.append(".search-form input::placeholder{color:").append(textSecondary).append(";}");
        sb.append(".sbtn{background:none;border:0;padding:10px 14px;cursor:pointer;display:flex;align-items:center;justify-content:center;}");
        sb.append(".sbtn svg{width:20px;height:20px;stroke:").append(iconStroke).append(";fill:none;stroke-width:2;stroke-linecap:round;stroke-linejoin:round;}");
        sb.append(".row{display:flex;flex-wrap:wrap;justify-content:center;gap:14px 8px;}");
        sb.append(".pin{width:84px;padding:10px 4px;border-radius:2px;display:flex;flex-direction:column;align-items:center;gap:8px;cursor:pointer;text-decoration:none;color:")
                .append(textPrimary).append(";}");
        sb.append(".pin:active{background:").append(pressHighlight).append(";}");
        sb.append(".pin img{width:36px;height:36px;object-fit:contain;display:block;}");
        sb.append(".plus{width:36px;height:36px;display:flex;align-items:center;justify-content:center;font-size:30px;font-weight:300;line-height:36px;color:")
                .append(textSecondary).append(";}");
        sb.append(".lbl{font-size:12px;color:").append(textPrimary)
                .append(";text-align:center;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;max-width:78px;}");
        sb.append(".add-lbl{color:").append(textSecondary).append(";}");
        sb.append("</style></head><body><div class=\"wrap\">");

        // Classic sharp-cornered search bar
        sb.append("<form class=\"search-form\" onsubmit=\"doSearch();return false;\">")
                .append("<input id=\"q\" type=\"search\" autocomplete=\"off\" placeholder=\"")
                .append(searchHint).append("\">")
                .append("<button class=\"sbtn\" type=\"submit\" aria-label=\"Search\">")
                .append("<svg viewBox=\"0 0 24 24\"><circle cx=\"11\" cy=\"11\" r=\"7\"/><line x1=\"21\" y1=\"21\" x2=\"16.65\" y2=\"16.65\"/></svg>")
                .append("</button></form>");

        // Borderless bare favicon shortcuts row (100% local/offline, zero external requests)
        sb.append("<div class=\"row\">");
        for (int i = 0; i < shortcuts.size(); i++) {
            Shortcut s = shortcuts.get(i);
            String host = hostFromUrl(s.url);
            String iconDataUri = getIconDataUri(context, host);
            sb.append("<div class=\"pin\" data-idx=\"").append(i)
                    .append("\" data-url=\"").append(escapeHtml(s.url)).append("\">")
                    .append("<img src=\"").append(iconDataUri).append("\">")
                    .append("<span class=\"lbl\">").append(escapeHtml(s.title)).append("</span>")
                    .append("</div>");
        }
        sb.append("<div class=\"pin\" onclick=\"if(window.__brHome)__brHome.addShortcut()\">")
                .append("<div class=\"plus\">+</div>")
                .append("<span class=\"lbl add-lbl\">").append(addLabel).append("</span>")
                .append("</div>");
        sb.append("</div></div>");

        // Search + tap / long-press edit script
        sb.append("<script>")
                .append("function doSearch(){var v=document.getElementById('q').value.trim();if(v&&window.__brHome)__brHome.search(v);}")
                .append("var pins=document.querySelectorAll('.pin[data-url]');")
                .append("for(var i=0;i<pins.length;i++){(function(el){")
                .append("var timer=null,longPressed=false;")
                .append("el.addEventListener('touchstart',function(){longPressed=false;timer=setTimeout(function(){longPressed=true;if(window.__brHome)__brHome.editShortcut(parseInt(el.getAttribute('data-idx'),10));},500);},{passive:true});")
                .append("el.addEventListener('touchmove',function(){if(timer){clearTimeout(timer);timer=null;}},{passive:true});")
                .append("el.addEventListener('touchend',function(){if(timer){clearTimeout(timer);timer=null;}},{passive:true});")
                .append("el.addEventListener('contextmenu',function(e){e.preventDefault();if(window.__brHome)__brHome.editShortcut(parseInt(el.getAttribute('data-idx'),10));});")
                .append("el.addEventListener('click',function(){if(!longPressed&&window.__brHome)__brHome.openUrl(el.getAttribute('data-url'));});")
                .append("})(pins[i]);}")
                .append("</script></body></html>");
        return sb.toString();
    }

    /**
     * Updates the cached icon for a pinned shortcut when the user visits that website.
     */
    public static void onFaviconReceived(Context context, String pageUrl, Bitmap icon) {
        if (context == null || TextUtils.isEmpty(pageUrl) || icon == null) return;
        if (icon.getWidth() < 8 || icon.getHeight() < 8) return;
        String visitedHost = hostFromUrl(pageUrl);
        if (TextUtils.isEmpty(visitedHost)) return;

        List<Shortcut> shortcuts = getShortcuts(context);
        String matchedShortcutHost = null;
        for (Shortcut s : shortcuts) {
            String sh = hostFromUrl(s.url);
            if (TextUtils.isEmpty(sh)) continue;
            // Strict exact host match (after stripping www./m.) so subdomains like
            // gemini.google.com never overwrite google.com's icon
            if (visitedHost.equals(sh)) {
                matchedShortcutHost = sh;
                break;
            }
        }
        if (matchedShortcutHost == null) return;

        final Context appCtx = context.getApplicationContext();
        final String targetHost = sanitizeHostFileName(matchedShortcutHost);
        final Bitmap copy = icon.copy(Bitmap.Config.ARGB_8888, false);
        if (copy == null) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                FileOutputStream out = null;
                try {
                    File dir = new File(appCtx.getFilesDir(), ICON_DIR_NAME);
                    if (!dir.exists()) dir.mkdirs();
                    File f = new File(dir, targetHost + ".png");
                    out = new FileOutputStream(f);
                    copy.compress(Bitmap.CompressFormat.PNG, 100, out);
                    out.flush();
                } catch (Throwable ignored) {
                } finally {
                    if (out != null) try { out.close(); } catch (Throwable ignored) {}
                    try { copy.recycle(); } catch (Throwable ignored) {}
                }
            }
        }, "StartPage-SaveIcon").start();
    }

    private static String getIconDataUri(Context context, String host) {
        String safe = sanitizeHostFileName(host);
        // 1. Check live icon updated from visiting the site
        try {
            File cached = new File(new File(context.getFilesDir(), ICON_DIR_NAME), safe + ".png");
            if (cached.exists() && cached.length() > 0) {
                byte[] bytes = readAllBytes(new FileInputStream(cached));
                if (bytes != null && bytes.length > 0) {
                    return "data:image/png;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP);
                }
            }
        } catch (Throwable ignored) {
        }
        // 2. Check bundled starter icon in assets/startpage/
        try {
            InputStream assetIn = context.getAssets().open("startpage/" + safe + ".png");
            byte[] bytes = readAllBytes(assetIn);
            if (bytes != null && bytes.length > 0) {
                return "data:image/png;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP);
            }
        } catch (Throwable ignored) {
        }
        // 3. Fallback to the browser's own built-in globe icon
        return getDefaultGlobeDataUri(context);
    }

    private static String getDefaultGlobeDataUri(Context context) {
        if (sDefaultGlobeDataUri != null) return sDefaultGlobeDataUri;
        try {
            Bitmap bmp = BitmapFactory.decodeResource(context.getResources(), R.drawable.app_web_browser_sm);
            if (bmp != null) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.PNG, 100, baos);
                sDefaultGlobeDataUri = "data:image/png;base64,"
                        + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                return sDefaultGlobeDataUri;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static byte[] readAllBytes(InputStream in) {
        if (in == null) return null;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static String sanitizeHostFileName(String host) {
        if (host == null) return "site";
        return host.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.-]", "_");
    }

    private static String hostFromUrl(String url) {
        try {
            Uri u = Uri.parse(url);
            String h = u.getHost();
            if (!TextUtils.isEmpty(h)) {
                h = h.toLowerCase(Locale.ROOT);
                if (h.startsWith("www.")) {
                    h = h.substring(4);
                } else if (h.startsWith("m.")) {
                    h = h.substring(2);
                }
                return h;
            }
        } catch (Throwable ignored) {
        }
        return url;
    }

    private static String toHex(int color) {
        return String.format(Locale.ROOT, "#%06X", (0xFFFFFF & color));
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
