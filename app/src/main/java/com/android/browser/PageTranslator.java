package com.android.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.tasks.OnCompleteListener;
import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Fully on-device webpage translator powered by Google ML Kit Translate + Language ID.
 * Features:
 * - Zero webpage text leaves the device; language models (~30 MB) download on demand with progress.
 * - Viewport-first DOM translation + MutationObserver for dynamically opened menus/popups/iframes/shadow DOM.
 * - Per-tab auto-translate persistence across navigations until "Show original" is tapped.
 */
public final class PageTranslator {

    private static final String TAG = "PageTranslator";
    private static final String PREF_TARGET_LANG = "pref_translate_target_lang";
    private static final int BATCH_SIZE = 25;
    private static final int MAX_INITIAL_NODES = 650;
    private static final long DYNAMIC_POLL_MS = 900L;
    private static final long DOWNLOAD_POLL_MS = 350L;

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final WeakHashMap<WebView, ActiveSession> sSessions = new WeakHashMap<WebView, ActiveSession>();

    private PageTranslator() {}

    private static final class ActiveSession {
        final WeakReference<Activity> activityRef;
        final WeakReference<WebView> webViewRef;
        final Translator translator;
        boolean cancelled;
        boolean drainingDynamic;
        Runnable pollRunnable;

        ActiveSession(Activity activity, WebView webView, Translator translator) {
            this.activityRef = new WeakReference<Activity>(activity);
            this.webViewRef = new WeakReference<WebView>(webView);
            this.translator = translator;
        }

        void stop() {
            if (cancelled) return;
            cancelled = true;
            if (pollRunnable != null) {
                sMainHandler.removeCallbacks(pollRunnable);
                pollRunnable = null;
            }
            try {
                translator.close();
            } catch (Exception ignored) {}
        }
    }

    private static void stopSession(WebView webView) {
        if (webView == null) return;
        ActiveSession prev = sSessions.remove(webView);
        if (prev != null) {
            prev.stop();
        }
    }

    private static final class LangItem {
        final String code;
        final String label;

        LangItem(String code, String label) {
            this.code = code;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static List<LangItem> getSupportedLanguages() {
        List<String> codes = TranslateLanguage.getAllLanguages();
        List<LangItem> items = new ArrayList<LangItem>(codes.size());
        Locale uiLocale = Locale.getDefault();
        for (String code : codes) {
            items.add(new LangItem(code, getDisplayLanguageName(code, uiLocale)));
        }
        Collections.sort(items, new Comparator<LangItem>() {
            @Override
            public int compare(LangItem a, LangItem b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        return items;
    }

    public static String getDisplayLanguageName(String code, Locale uiLocale) {
        if (code == null) return "";
        Locale loc = Locale.forLanguageTag(code);
        String name = loc.getDisplayLanguage(uiLocale);
        if (name == null || name.isEmpty()) {
            return code.toUpperCase(Locale.US);
        }
        return name.substring(0, 1).toUpperCase(uiLocale) + name.substring(1);
    }

    private static String getDefaultTargetLang(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String saved = prefs.getString(PREF_TARGET_LANG, null);
        if (saved != null && TranslateLanguage.fromLanguageTag(saved) != null) {
            return TranslateLanguage.fromLanguageTag(saved);
        }
        String sys = TranslateLanguage.fromLanguageTag(Locale.getDefault().getLanguage());
        return (sys != null) ? sys : TranslateLanguage.ENGLISH;
    }

    private static void saveTargetLang(Context context, String langCode) {
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit()
                .putString(PREF_TARGET_LANG, langCode)
                .apply();
    }

    private static String normalizeLangTag(String tag) {
        if (tag == null) return null;
        String clean = tag.trim().toLowerCase(Locale.US);
        if (clean.isEmpty()) return null;
        String direct = TranslateLanguage.fromLanguageTag(clean);
        if (direct != null) return direct;
        int dash = clean.indexOf('-');
        if (dash > 0) {
            return TranslateLanguage.fromLanguageTag(clean.substring(0, dash));
        }
        int under = clean.indexOf('_');
        if (under > 0) {
            return TranslateLanguage.fromLanguageTag(clean.substring(0, under));
        }
        return null;
    }

    /**
     * Entry point from the browser overflow menu.
     */
    public static void showTranslateDialog(final Activity activity, final Tab tab, final WebView webView) {
        if (activity == null || activity.isFinishing() || webView == null) return;

        final String jsSample =
                "(function(){" +
                "  var lang = (document.documentElement && document.documentElement.lang) || '';" +
                "  var active = !!window.__brTrActive;" +
                "  var sample = '';" +
                "  if (window.__brTrNodes && window.__brTrNodes.length > 0) {" +
                "    for (var i = 0; i < window.__brTrNodes.length && sample.length < 600; i++) {" +
                "      var s = (window.__brTrNodes[i].o || '').trim();" +
                "      if (s.length > 3) sample += s + ' ';" +
                "    }" +
                "  } else if (document.body) {" +
                "    sample = (document.body.innerText || '').replace(/\\s+/g, ' ').trim().slice(0, 600);" +
                "  }" +
                "  return JSON.stringify({ lang: lang, sample: sample, active: active });" +
                "})();";

        webView.evaluateJavascript(jsSample, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String rawResult) {
                if (activity.isFinishing()) return;
                String htmlLang = "";
                String sample = "";
                boolean isTranslated = (tab != null && tab.isAutoTranslateEnabled());
                try {
                    if (rawResult != null && !"null".equals(rawResult)) {
                        String unquoted = new JSONArray("[" + rawResult + "]").getString(0);
                        JSONObject obj = new JSONObject(unquoted);
                        htmlLang = obj.optString("lang", "");
                        sample = obj.optString("sample", "");
                        isTranslated = isTranslated || obj.optBoolean("active", false);
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Failed to parse page sample", e);
                }

                final String fallbackLang = normalizeLangTag(htmlLang);
                final boolean translatedFlag = isTranslated;

                if (sample.length() >= 12) {
                    final LanguageIdentifier identifier = LanguageIdentification.getClient();
                    identifier.identifyLanguage(sample)
                            .addOnSuccessListener(new OnSuccessListener<String>() {
                                @Override
                                public void onSuccess(String detected) {
                                    identifier.close();
                                    String src = (!LanguageIdentifier.UNDETERMINED_LANGUAGE_TAG.equals(detected))
                                            ? normalizeLangTag(detected) : null;
                                    if (src == null) src = fallbackLang;
                                    fetchDownloadedAndShowDialog(activity, tab, webView, src, translatedFlag);
                                }
                            })
                            .addOnFailureListener(new OnFailureListener() {
                                @Override
                                public void onFailure(Exception e) {
                                    identifier.close();
                                    fetchDownloadedAndShowDialog(activity, tab, webView, fallbackLang, translatedFlag);
                                }
                            });
                } else {
                    fetchDownloadedAndShowDialog(activity, tab, webView, fallbackLang, translatedFlag);
                }
            }
        });
    }

    /**
     * Automatically translates a newly loaded page on a tab where translation is active.
     */
    public static void autoTranslateTab(final Activity activity, final Tab tab, final WebView webView) {
        if (activity == null || activity.isFinishing() || tab == null || webView == null) return;
        if (!tab.isAutoTranslateEnabled()) return;
        final String targetLang = tab.getTranslateTargetLang();
        final String preferredSource = tab.getTranslateSourceLang();
        if (targetLang == null) return;

        // If this document is already actively translated (e.g. SPA pushState), let the observer handle it.
        webView.evaluateJavascript(
                "(function(){" +
                "  if (window.__brTrActive) return 'ACTIVE';" +
                "  var lang = (document.documentElement && document.documentElement.lang) || '';" +
                "  var sample = document.body ? (document.body.innerText || '').replace(/\\s+/g, ' ').trim().slice(0, 600) : '';" +
                "  return JSON.stringify({ lang: lang, sample: sample });" +
                "})();",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String rawResult) {
                        if (activity.isFinishing() || !tab.isAutoTranslateEnabled()) return;
                        if (rawResult == null || "null".equals(rawResult)) return;
                        String unquoted;
                        try {
                            unquoted = new JSONArray("[" + rawResult + "]").getString(0);
                        } catch (Exception e) {
                            return;
                        }
                        if ("ACTIVE".equals(unquoted)) return;

                        String htmlLang = "";
                        String sample = "";
                        try {
                            JSONObject obj = new JSONObject(unquoted);
                            htmlLang = obj.optString("lang", "");
                            sample = obj.optString("sample", "");
                        } catch (Exception ignored) {}

                        final String fallback = normalizeLangTag(htmlLang);
                        if (sample.length() >= 15) {
                            final LanguageIdentifier identifier = LanguageIdentification.getClient();
                            identifier.identifyLanguage(sample)
                                    .addOnSuccessListener(new OnSuccessListener<String>() {
                                        @Override
                                        public void onSuccess(String detected) {
                                            identifier.close();
                                            String src = (!LanguageIdentifier.UNDETERMINED_LANGUAGE_TAG.equals(detected))
                                                    ? normalizeLangTag(detected) : null;
                                            if (src == null) src = (fallback != null) ? fallback : preferredSource;
                                            if (src == null || src.equals(targetLang)) return;
                                            runAutoTranslateIfModelReady(activity, tab, webView, src, targetLang);
                                        }
                                    })
                                    .addOnFailureListener(new OnFailureListener() {
                                        @Override
                                        public void onFailure(Exception e) {
                                            identifier.close();
                                            String src = (fallback != null) ? fallback : preferredSource;
                                            if (src == null || src.equals(targetLang)) return;
                                            runAutoTranslateIfModelReady(activity, tab, webView, src, targetLang);
                                        }
                                    });
                        } else if (preferredSource != null && !preferredSource.equals(targetLang)) {
                            runAutoTranslateIfModelReady(activity, tab, webView, preferredSource, targetLang);
                        }
                    }
                });
    }

    private static void runAutoTranslateIfModelReady(
            final Activity activity,
            final Tab tab,
            final WebView webView,
            final String sourceLang,
            final String targetLang) {
        RemoteModelManager.getInstance()
                .getDownloadedModels(TranslateRemoteModel.class)
                .addOnCompleteListener(new OnCompleteListener<Set<TranslateRemoteModel>>() {
                    @Override
                    public void onComplete(Task<Set<TranslateRemoteModel>> task) {
                        if (activity.isFinishing() || !tab.isAutoTranslateEnabled()) return;
                        Set<String> downloaded = new HashSet<String>();
                        if (task.isSuccessful() && task.getResult() != null) {
                            for (TranslateRemoteModel m : task.getResult()) {
                                downloaded.add(m.getLanguage());
                            }
                        }
                        // If models for this pair are already downloaded, translate silently right away.
                        if (downloaded.contains(sourceLang) && downloaded.contains(targetLang)) {
                            beginDomTranslation(activity, webView, sourceLang, targetLang, true);
                        } else if (tab.getTranslateSourceLang() != null
                                && downloaded.contains(tab.getTranslateSourceLang())
                                && downloaded.contains(targetLang)) {
                            beginDomTranslation(activity, webView, tab.getTranslateSourceLang(), targetLang, true);
                        }
                    }
                });
    }

    private static void fetchDownloadedAndShowDialog(
            final Activity activity,
            final Tab tab,
            final WebView webView,
            final String detectedSource,
            final boolean isTranslated) {
        if (activity.isFinishing()) return;
        RemoteModelManager.getInstance()
                .getDownloadedModels(TranslateRemoteModel.class)
                .addOnCompleteListener(new OnCompleteListener<Set<TranslateRemoteModel>>() {
                    @Override
                    public void onComplete(Task<Set<TranslateRemoteModel>> task) {
                        if (activity.isFinishing()) return;
                        Set<String> downloaded = new HashSet<String>();
                        if (task.isSuccessful() && task.getResult() != null) {
                            for (TranslateRemoteModel m : task.getResult()) {
                                downloaded.add(m.getLanguage());
                            }
                        }
                        showPickerDialog(activity, tab, webView, detectedSource, isTranslated, downloaded);
                    }
                });
    }

    private static int findLangIndex(List<LangItem> items, String code) {
        if (code == null) return 0;
        for (int i = 0; i < items.size(); i++) {
            if (code.equals(items.get(i).code)) return i;
        }
        return 0;
    }

    private static void showPickerDialog(
            final Activity activity,
            final Tab tab,
            final WebView webView,
            String detectedSource,
            final boolean isTranslated,
            final Set<String> downloadedModels) {
        final List<LangItem> languages = getSupportedLanguages();
        final String defaultTarget = (tab != null && tab.getTranslateTargetLang() != null)
                ? tab.getTranslateTargetLang()
                : getDefaultTargetLang(activity);

        String initialSource = detectedSource;
        if (initialSource == null && tab != null && tab.getTranslateSourceLang() != null) {
            initialSource = tab.getTranslateSourceLang();
        }
        if (initialSource == null) {
            initialSource = TranslateLanguage.ENGLISH.equals(defaultTarget)
                    ? TranslateLanguage.SPANISH
                    : TranslateLanguage.ENGLISH;
        }

        float density = activity.getResources().getDisplayMetrics().density;
        int pad = (int) (18 * density);
        int gap = (int) (10 * density);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, (int) (12 * density), pad, (int) (8 * density));

        TextView tvFrom = new TextView(activity);
        tvFrom.setText(R.string.translate_from_label);
        tvFrom.setTextSize(13f);
        root.addView(tvFrom);

        final Spinner spFrom = new Spinner(activity);
        ArrayAdapter<LangItem> fromAdapter = new ArrayAdapter<LangItem>(
                activity, android.R.layout.simple_spinner_item, languages);
        fromAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spFrom.setAdapter(fromAdapter);
        spFrom.setSelection(findLangIndex(languages, initialSource));
        root.addView(spFrom);

        TextView tvTo = new TextView(activity);
        tvTo.setText(R.string.translate_to_label);
        tvTo.setTextSize(13f);
        LinearLayout.LayoutParams toLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        toLp.topMargin = gap;
        tvTo.setLayoutParams(toLp);
        root.addView(tvTo);

        final Spinner spTo = new Spinner(activity);
        ArrayAdapter<LangItem> toAdapter = new ArrayAdapter<LangItem>(
                activity, android.R.layout.simple_spinner_item, languages);
        toAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spTo.setAdapter(toAdapter);
        spTo.setSelection(findLangIndex(languages, defaultTarget));
        root.addView(spTo);

        final TextView tvStatus = new TextView(activity);
        tvStatus.setTextSize(12f);
        tvStatus.setAlpha(0.75f);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = gap;
        tvStatus.setLayoutParams(stLp);
        root.addView(tvStatus);

        final Runnable updateStatus = new Runnable() {
            @Override
            public void run() {
                LangItem from = (LangItem) spFrom.getSelectedItem();
                LangItem to = (LangItem) spTo.getSelectedItem();
                if (from == null || to == null) return;
                if (from.code.equals(to.code)) {
                    tvStatus.setText(R.string.translate_same_language);
                    return;
                }
                List<String> missing = getMissingModels(from.code, to.code, downloadedModels);
                if (missing.isEmpty()) {
                    tvStatus.setText(R.string.translate_status_ready_offline);
                } else {
                    tvStatus.setText(activity.getString(R.string.translate_status_will_download, missing.size() * 30));
                }
            }
        };

        AdapterView.OnItemSelectedListener listener = new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                updateStatus.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        };
        spFrom.setOnItemSelectedListener(listener);
        spTo.setOnItemSelectedListener(listener);
        updateStatus.run();

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(R.string.translate_page_title)
                .setView(root)
                .setPositiveButton(R.string.translate_action, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        LangItem from = (LangItem) spFrom.getSelectedItem();
                        LangItem to = (LangItem) spTo.getSelectedItem();
                        if (from == null || to == null) return;
                        if (from.code.equals(to.code)) {
                            Toast.makeText(activity, R.string.translate_same_language, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        saveTargetLang(activity, to.code);
                        if (tab != null) {
                            tab.setAutoTranslate(from.code, to.code);
                        }
                        downloadAndTranslate(activity, tab, webView, from.code, to.code, downloadedModels);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null);

        if (isTranslated) {
            builder.setNeutralButton(R.string.translate_show_original, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    restoreOriginal(activity, tab, webView);
                }
            });
        } else {
            builder.setNeutralButton(R.string.translate_manage_languages, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    showManageLanguagesDialog(activity);
                }
            });
        }

        builder.show();
    }

    private static List<String> getMissingModels(String sourceLang, String targetLang, Set<String> downloaded) {
        List<String> missing = new ArrayList<String>();
        if (!downloaded.contains(sourceLang)) {
            missing.add(sourceLang);
        }
        if (!targetLang.equals(sourceLang) && !downloaded.contains(targetLang)) {
            missing.add(targetLang);
        }
        return missing;
    }

    public static void restoreOriginal(final Activity activity, final Tab tab, final WebView webView) {
        if (tab != null) {
            tab.clearAutoTranslate();
        }
        stopSession(webView);
        if (webView == null) return;
        webView.evaluateJavascript(
                "(function(){ if (window.__brTrRestore) window.__brTrRestore(); })();",
                null);
        if (activity != null && !activity.isFinishing()) {
            Toast.makeText(activity, R.string.translate_restored, Toast.LENGTH_SHORT).show();
        }
    }

    public static void onTabClosed(WebView webView) {
        stopSession(webView);
    }

    private static void downloadAndTranslate(
            final Activity activity,
            final Tab tab,
            final WebView webView,
            final String sourceLang,
            final String targetLang,
            final Set<String> downloadedModels) {
        final List<String> missing = getMissingModels(sourceLang, targetLang, downloadedModels);
        if (missing.isEmpty()) {
            beginDomTranslation(activity, webView, sourceLang, targetLang, false);
            return;
        }

        final ProgressDialog progress = new ProgressDialog(activity);
        progress.setTitle(R.string.translate_page_title);
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setIndeterminate(true);
        progress.setCancelable(true);

        final boolean[] cancelled = new boolean[] { false };
        final Runnable[] pollHolder = new Runnable[1];

        progress.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface dialog) {
                cancelled[0] = true;
                if (pollHolder[0] != null) {
                    sMainHandler.removeCallbacks(pollHolder[0]);
                }
                if (tab != null) {
                    tab.clearAutoTranslate();
                }
            }
        });
        progress.show();

        downloadNextModel(activity, tab, webView, sourceLang, targetLang, missing, 0, progress, cancelled, pollHolder);
    }

    private static void downloadNextModel(
            final Activity activity,
            final Tab tab,
            final WebView webView,
            final String sourceLang,
            final String targetLang,
            final List<String> missing,
            final int index,
            final ProgressDialog progress,
            final boolean[] cancelled,
            final Runnable[] pollHolder) {
        if (cancelled[0] || activity.isFinishing()) {
            stopDownloadPolling(pollHolder);
            safeDismiss(progress);
            return;
        }

        if (index >= missing.size()) {
            stopDownloadPolling(pollHolder);
            safeDismiss(progress);
            beginDomTranslation(activity, webView, sourceLang, targetLang, false);
            return;
        }

        final String langCode = missing.get(index);
        final String langName = getDisplayLanguageName(langCode, Locale.getDefault());
        final int step = index + 1;
        final int total = missing.size();

        progress.setIndeterminate(true);
        progress.setProgress(0);
        progress.setMessage(activity.getString(R.string.translate_downloading_step, step, total, langName));

        // Poll Android DownloadManager for real byte progress of the active ML Kit model download
        stopDownloadPolling(pollHolder);
        final DownloadManager dm = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
        pollHolder[0] = new Runnable() {
            @Override
            public void run() {
                if (cancelled[0] || !progress.isShowing() || activity.isFinishing()) return;
                if (dm != null) {
                    Cursor cursor = null;
                    try {
                        DownloadManager.Query q = new DownloadManager.Query()
                                .setFilterByStatus(DownloadManager.STATUS_RUNNING | DownloadManager.STATUS_PENDING);
                        cursor = dm.query(q);
                        if (cursor != null && cursor.moveToFirst()) {
                            int idxDl = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
                            int idxTot = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
                            long bestDl = 0;
                            long bestTot = 0;
                            do {
                                long dl = (idxDl >= 0) ? cursor.getLong(idxDl) : 0;
                                long tot = (idxTot >= 0) ? cursor.getLong(idxTot) : 0;
                                if (tot > bestTot) {
                                    bestTot = tot;
                                    bestDl = dl;
                                }
                            } while (cursor.moveToNext());

                            if (bestTot > 0) {
                                int pct = (int) Math.min(100L, Math.max(0L, (bestDl * 100L) / bestTot));
                                float dlMb = bestDl / (1024f * 1024f);
                                float totMb = bestTot / (1024f * 1024f);
                                progress.setIndeterminate(false);
                                progress.setProgress(pct);
                                progress.setMessage(activity.getString(
                                        R.string.translate_downloading_step_mb,
                                        step, total, langName,
                                        String.format(Locale.US, "%.1f", dlMb),
                                        String.format(Locale.US, "%.1f", totMb)));
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (cursor != null) {
                            try { cursor.close(); } catch (Exception ignored) {}
                        }
                    }
                }
                sMainHandler.postDelayed(this, DOWNLOAD_POLL_MS);
            }
        };
        sMainHandler.postDelayed(pollHolder[0], DOWNLOAD_POLL_MS);

        TranslateRemoteModel model = new TranslateRemoteModel.Builder(langCode).build();
        DownloadConditions conditions = new DownloadConditions.Builder().build();
        RemoteModelManager.getInstance()
                .download(model, conditions)
                .addOnSuccessListener(new OnSuccessListener<Void>() {
                    @Override
                    public void onSuccess(Void unused) {
                        stopDownloadPolling(pollHolder);
                        if (!cancelled[0] && progress.isShowing()) {
                            progress.setIndeterminate(false);
                            progress.setProgress(100);
                        }
                        downloadNextModel(activity, tab, webView, sourceLang, targetLang,
                                missing, index + 1, progress, cancelled, pollHolder);
                    }
                })
                .addOnFailureListener(new OnFailureListener() {
                    @Override
                    public void onFailure(Exception e) {
                        stopDownloadPolling(pollHolder);
                        safeDismiss(progress);
                        if (tab != null) tab.clearAutoTranslate();
                        Log.e(TAG, "Model download failed for " + langCode, e);
                        if (!activity.isFinishing() && !cancelled[0]) {
                            Toast.makeText(activity, R.string.translate_download_failed, Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    private static void stopDownloadPolling(Runnable[] pollHolder) {
        if (pollHolder != null && pollHolder[0] != null) {
            sMainHandler.removeCallbacks(pollHolder[0]);
            pollHolder[0] = null;
        }
    }

    private static void safeDismiss(ProgressDialog dialog) {
        if (dialog != null && dialog.isShowing()) {
            try { dialog.dismiss(); } catch (Exception ignored) {}
        }
    }

    private static void beginDomTranslation(
            final Activity activity,
            final WebView webView,
            final String sourceLang,
            final String targetLang,
            final boolean silent) {
        stopSession(webView);

        TranslatorOptions options = new TranslatorOptions.Builder()
                .setSourceLanguage(sourceLang)
                .setTargetLanguage(targetLang)
                .build();
        final Translator translator = Translation.getClient(options);
        final ActiveSession session = new ActiveSession(activity, webView, translator);
        sSessions.put(webView, session);

        DownloadConditions conditions = new DownloadConditions.Builder().build();
        translator.downloadModelIfNeeded(conditions)
                .addOnSuccessListener(new OnSuccessListener<Void>() {
                    @Override
                    public void onSuccess(Void unused) {
                        if (session.cancelled || activity.isFinishing()) {
                            session.stop();
                            return;
                        }
                        if (!silent) {
                            Toast.makeText(activity, R.string.translate_in_progress, Toast.LENGTH_SHORT).show();
                        }
                        prepareAndTranslateDom(session, silent);
                    }
                })
                .addOnFailureListener(new OnFailureListener() {
                    @Override
                    public void onFailure(Exception e) {
                        session.stop();
                        Log.e(TAG, "Translator init failed", e);
                        if (!silent && !activity.isFinishing()) {
                            Toast.makeText(activity, R.string.translate_download_failed, Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    private static void prepareAndTranslateDom(final ActiveSession session, final boolean silent) {
        final WebView webView = session.webViewRef.get();
        final Activity activity = session.activityRef.get();
        if (session.cancelled || webView == null || activity == null || activity.isFinishing()) {
            session.stop();
            return;
        }

        // Walks document.body, Shadow DOM roots, and same-origin iframes; installs a MutationObserver
        // so dynamically opened menus/popups/dialogs/infinite scroll translate automatically.
        final String jsPrepare =
                "(function(){" +
                "  if (window.__brTrRestore) window.__brTrRestore();" +
                "  var skipTags = {SCRIPT:1,STYLE:1,NOSCRIPT:1,CODE:1,PRE:1,TEXTAREA:1,INPUT:1,SELECT:1,OPTION:1,SVG:1,MATH:1};" +
                "  var viewH = window.innerHeight || 800;" +
                "  var visible = [];" +
                "  var offscreen = [];" +
                "  var seen = (typeof WeakSet !== 'undefined') ? new WeakSet() : null;" +
                "  var letterRe = /[A-Za-z\\u00C0-\\u024F\\u0400-\\u04FF\\u0600-\\u06FF\\u0900-\\u097F\\u3040-\\u30FF\\u4E00-\\u9FFF\\uAC00-\\uD7AF]/;" +
                "  if (!document.body) return 0;" +
                "  function shouldSkip(p) {" +
                "    var cur = p;" +
                "    while (cur && cur.nodeType === 1) {" +
                "      if (skipTags[cur.tagName] || cur.isContentEditable) return true;" +
                "      cur = cur.parentElement;" +
                "    }" +
                "    return false;" +
                "  }" +
                "  function collectRoot(root, targetVis, targetOff) {" +
                "    if (!root) return;" +
                "    try {" +
                "      var doc = root.ownerDocument || document;" +
                "      var walker = doc.createTreeWalker(root, NodeFilter.SHOW_TEXT, null, false);" +
                "      var node;" +
                "      while ((node = walker.nextNode())) {" +
                "        if (seen && seen.has(node)) continue;" +
                "        var val = node.nodeValue;" +
                "        if (!val) continue;" +
                "        var trimmed = val.trim();" +
                "        if (trimmed.length < 2 || !letterRe.test(trimmed)) continue;" +
                "        var p = node.parentElement;" +
                "        if (!p || shouldSkip(p)) continue;" +
                "        var rect = p.getBoundingClientRect();" +
                "        if (rect.width === 0 && rect.height === 0) continue;" +
                "        if (seen) seen.add(node);" +
                "        var entry = { n: node, o: val };" +
                "        if (targetOff && (rect.bottom < 0 || rect.top > viewH)) {" +
                "          targetOff.push(entry);" +
                "        } else {" +
                "          targetVis.push(entry);" +
                "        }" +
                "      }" +
                "      var els = root.querySelectorAll ? root.querySelectorAll('*') : [];" +
                "      for (var i = 0; i < els.length; i++) {" +
                "        var el = els[i];" +
                "        if (el.shadowRoot) collectRoot(el.shadowRoot, targetVis, targetOff);" +
                "        if (el.tagName === 'IFRAME') {" +
                "          try {" +
                "            if (el.contentDocument && el.contentDocument.body) {" +
                "              collectRoot(el.contentDocument.body, targetVis, targetOff);" +
                "            }" +
                "          } catch(e) {}" +
                "        }" +
                "      }" +
                "    } catch(e) {}" +
                "  }" +
                "  collectRoot(document.body, visible, offscreen);" +
                "  var all = visible.concat(offscreen).slice(0, " + MAX_INITIAL_NODES + ");" +
                "  var pending = [];" +
                "  window.__brTrNodes = all;" +
                "  window.__brTrPending = pending;" +
                "  window.__brTrActive = true;" +
                "  window.__brTrGet = function(off, count) {" +
                "    var out = [];" +
                "    var end = Math.min(all.length, off + count);" +
                "    for (var i = off; i < end; i++) out.push(all[i].o.trim());" +
                "    return JSON.stringify(out);" +
                "  };" +
                "  window.__brTrSet = function(off, arr) {" +
                "    for (var i = 0; i < arr.length; i++) {" +
                "      var item = all[off + i];" +
                "      if (!item || !item.n || typeof arr[i] !== 'string') continue;" +
                "      var orig = item.o;" +
                "      var lead = orig.match(/^\\s*/)[0];" +
                "      var trail = orig.match(/\\s*$/)[0];" +
                "      item.n.nodeValue = lead + arr[i] + trail;" +
                "    }" +
                "  };" +
                "  window.__brTrDrain = function(limit) {" +
                "    if (!pending.length) return '[]';" +
                "    var slice = pending.splice(0, limit);" +
                "    var base = all.length;" +
                "    var out = [];" +
                "    for (var i = 0; i < slice.length; i++) {" +
                "      all.push(slice[i]);" +
                "      out.push(slice[i].o.trim());" +
                "    }" +
                "    return JSON.stringify({ base: base, texts: out });" +
                "  };" +
                "  var observers = [];" +
                "  function observeTarget(target) {" +
                "    if (!target || typeof MutationObserver === 'undefined') return;" +
                "    try {" +
                "      var mo = new MutationObserver(function(muts) {" +
                "        if (!window.__brTrActive) return;" +
                "        for (var i = 0; i < muts.length; i++) {" +
                "          var added = muts[i].addedNodes;" +
                "          for (var j = 0; j < added.length; j++) {" +
                "            var nd = added[j];" +
                "            if (nd.nodeType === 1) {" +
                "              collectRoot(nd, pending, null);" +
                "              if (nd.tagName === 'IFRAME') {" +
                "                nd.addEventListener('load', function() {" +
                "                  try {" +
                "                    if (this.contentDocument && this.contentDocument.body) {" +
                "                      collectRoot(this.contentDocument.body, pending, null);" +
                "                      observeTarget(this.contentDocument.body);" +
                "                    }" +
                "                  } catch(e) {}" +
                "                });" +
                "              }" +
                "            } else if (nd.nodeType === 3) {" +
                "              if (seen && seen.has(nd)) continue;" +
                "              var v = nd.nodeValue || '';" +
                "              var tr = v.trim();" +
                "              if (tr.length >= 2 && letterRe.test(tr) && nd.parentElement && !shouldSkip(nd.parentElement)) {" +
                "                if (seen) seen.add(nd);" +
                "                pending.push({ n: nd, o: v });" +
                "              }" +
                "            }" +
                "          }" +
                "        }" +
                "      });" +
                "      mo.observe(target, { childList: true, subtree: true });" +
                "      observers.push(mo);" +
                "    } catch(e) {}" +
                "  }" +
                "  observeTarget(document.body);" +
                "  window.__brTrRestore = function() {" +
                "    window.__brTrActive = false;" +
                "    for (var k = 0; k < observers.length; k++) { try { observers[k].disconnect(); } catch(e) {} }" +
                "    observers = [];" +
                "    pending.length = 0;" +
                "    if (window.__brTrNodes) {" +
                "      for (var i = 0; i < window.__brTrNodes.length; i++) {" +
                "        var item = window.__brTrNodes[i];" +
                "        if (item && item.n) item.n.nodeValue = item.o;" +
                "      }" +
                "    }" +
                "  };" +
                "  return all.length;" +
                "})();";

        webView.evaluateJavascript(jsPrepare, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                if (session.cancelled || activity.isFinishing()) {
                    session.stop();
                    return;
                }
                int total = 0;
                try {
                    total = Integer.parseInt(value != null ? value.trim() : "0");
                } catch (Exception ignored) {}

                if (total <= 0) {
                    if (!silent) {
                        Toast.makeText(activity, R.string.translate_nothing_to_translate, Toast.LENGTH_SHORT).show();
                    }
                    startDynamicPolling(session);
                    return;
                }
                translateNextBatch(session, 0, total, silent);
            }
        });
    }

    private static void translateNextBatch(
            final ActiveSession session,
            final int offset,
            final int total,
            final boolean silent) {
        final WebView webView = session.webViewRef.get();
        final Activity activity = session.activityRef.get();
        if (session.cancelled || webView == null || activity == null || activity.isFinishing()) {
            session.stop();
            return;
        }
        if (offset >= total) {
            if (!silent) {
                Toast.makeText(activity, R.string.translate_done, Toast.LENGTH_SHORT).show();
            }
            startDynamicPolling(session);
            return;
        }

        webView.evaluateJavascript("window.__brTrGet && window.__brTrGet(" + offset + "," + BATCH_SIZE + ")",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String rawResult) {
                        if (session.cancelled || activity.isFinishing()) {
                            session.stop();
                            return;
                        }
                        final List<String> originals = new ArrayList<String>();
                        try {
                            if (rawResult != null && !"null".equals(rawResult)) {
                                String unquoted = new JSONArray("[" + rawResult + "]").getString(0);
                                JSONArray arr = new JSONArray(unquoted);
                                for (int i = 0; i < arr.length(); i++) {
                                    originals.add(arr.optString(i, ""));
                                }
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "Batch parse failed at offset " + offset, e);
                        }

                        if (originals.isEmpty()) {
                            startDynamicPolling(session);
                            return;
                        }

                        translateBatchAndApply(session, offset, originals, new Runnable() {
                            @Override
                            public void run() {
                                translateNextBatch(session, offset + BATCH_SIZE, total, silent);
                            }
                        });
                    }
                });
    }

    private static void startDynamicPolling(final ActiveSession session) {
        if (session.cancelled) return;
        session.pollRunnable = new Runnable() {
            @Override
            public void run() {
                final WebView webView = session.webViewRef.get();
                final Activity activity = session.activityRef.get();
                if (session.cancelled || webView == null || activity == null || activity.isFinishing()) {
                    session.stop();
                    return;
                }
                if (session.drainingDynamic) {
                    sMainHandler.postDelayed(this, DYNAMIC_POLL_MS);
                    return;
                }
                session.drainingDynamic = true;
                webView.evaluateJavascript("window.__brTrDrain ? window.__brTrDrain(" + BATCH_SIZE + ") : '[]'",
                        new ValueCallback<String>() {
                            @Override
                            public void onReceiveValue(String rawResult) {
                                if (session.cancelled || activity.isFinishing()) {
                                    session.stop();
                                    return;
                                }
                                int base = -1;
                                List<String> texts = new ArrayList<String>();
                                try {
                                    if (rawResult != null && !"null".equals(rawResult)) {
                                        String unquoted = new JSONArray("[" + rawResult + "]").getString(0);
                                        if (unquoted.startsWith("{")) {
                                            JSONObject obj = new JSONObject(unquoted);
                                            base = obj.optInt("base", -1);
                                            JSONArray arr = obj.optJSONArray("texts");
                                            if (arr != null) {
                                                for (int i = 0; i < arr.length(); i++) {
                                                    texts.add(arr.optString(i, ""));
                                                }
                                            }
                                        }
                                    }
                                } catch (Exception ignored) {}

                                if (base >= 0 && !texts.isEmpty()) {
                                    translateBatchAndApply(session, base, texts, new Runnable() {
                                        @Override
                                        public void run() {
                                            session.drainingDynamic = false;
                                            if (!session.cancelled && session.pollRunnable != null) {
                                                sMainHandler.postDelayed(session.pollRunnable, 150L);
                                            }
                                        }
                                    });
                                } else {
                                    session.drainingDynamic = false;
                                    if (!session.cancelled && session.pollRunnable != null) {
                                        sMainHandler.postDelayed(session.pollRunnable, DYNAMIC_POLL_MS);
                                    }
                                }
                            }
                        });
            }
        };
        sMainHandler.postDelayed(session.pollRunnable, DYNAMIC_POLL_MS);
    }

    private static void translateBatchAndApply(
            final ActiveSession session,
            final int baseOffset,
            final List<String> originals,
            final Runnable onDone) {
        final List<Task<String>> tasks = new ArrayList<Task<String>>(originals.size());
        for (String text : originals) {
            tasks.add(session.translator.translate(text));
        }

        Tasks.whenAllComplete(tasks).addOnCompleteListener(new OnCompleteListener<List<Task<?>>>() {
            @Override
            public void onComplete(Task<List<Task<?>>> allTask) {
                final WebView webView = session.webViewRef.get();
                final Activity activity = session.activityRef.get();
                if (session.cancelled || webView == null || activity == null || activity.isFinishing()) {
                    session.stop();
                    return;
                }
                final JSONArray translatedArr = new JSONArray();
                for (int i = 0; i < tasks.size(); i++) {
                    Task<String> t = tasks.get(i);
                    if (t.isSuccessful() && t.getResult() != null) {
                        translatedArr.put(t.getResult());
                    } else {
                        translatedArr.put(originals.get(i));
                    }
                }

                final String jsApply = "window.__brTrSet && window.__brTrSet("
                        + baseOffset + "," + translatedArr.toString() + ");";
                sMainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (session.cancelled || activity.isFinishing()) {
                            session.stop();
                            return;
                        }
                        webView.evaluateJavascript(jsApply, null);
                        if (onDone != null) onDone.run();
                    }
                });
            }
        });
    }

    /**
     * Shows a Holo dialog listing all downloaded ML Kit offline language packs
     * so the user can inspect or delete them to free storage.
     */
    public static void showManageLanguagesDialog(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        RemoteModelManager.getInstance()
                .getDownloadedModels(TranslateRemoteModel.class)
                .addOnCompleteListener(new OnCompleteListener<Set<TranslateRemoteModel>>() {
                    @Override
                    public void onComplete(Task<Set<TranslateRemoteModel>> task) {
                        if (activity.isFinishing()) return;
                        if (!task.isSuccessful() || task.getResult() == null || task.getResult().isEmpty()) {
                            new AlertDialog.Builder(activity)
                                    .setTitle(R.string.translate_manage_languages)
                                    .setMessage(R.string.translate_no_models_downloaded)
                                    .setPositiveButton(android.R.string.ok, null)
                                    .show();
                            return;
                        }

                        final Locale uiLocale = Locale.getDefault();
                        final List<TranslateRemoteModel> models = new ArrayList<TranslateRemoteModel>(task.getResult());
                        Collections.sort(models, new Comparator<TranslateRemoteModel>() {
                            @Override
                            public int compare(TranslateRemoteModel a, TranslateRemoteModel b) {
                                return getDisplayLanguageName(a.getLanguage(), uiLocale)
                                        .compareToIgnoreCase(getDisplayLanguageName(b.getLanguage(), uiLocale));
                            }
                        });

                        String[] labels = new String[models.size()];
                        for (int i = 0; i < models.size(); i++) {
                            labels[i] = getDisplayLanguageName(models.get(i).getLanguage(), uiLocale)
                                    + " (" + activity.getString(R.string.translate_tap_to_delete) + ")";
                        }

                        new AlertDialog.Builder(activity)
                                .setTitle(R.string.translate_manage_languages)
                                .setItems(labels, new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        final TranslateRemoteModel model = models.get(which);
                                        final String name = getDisplayLanguageName(model.getLanguage(), uiLocale);
                                        new AlertDialog.Builder(activity)
                                                .setTitle(R.string.translate_delete_model_title)
                                                .setIconAttribute(android.R.attr.alertDialogIcon)
                                                .setMessage(activity.getString(R.string.translate_delete_model_confirm, name))
                                                .setPositiveButton(R.string.translate_delete_action, new DialogInterface.OnClickListener() {
                                                    @Override
                                                    public void onClick(DialogInterface d, int w) {
                                                        RemoteModelManager.getInstance()
                                                                .deleteDownloadedModel(model)
                                                                .addOnCompleteListener(new OnCompleteListener<Void>() {
                                                                    @Override
                                                                    public void onComplete(Task<Void> delTask) {
                                                                        if (!activity.isFinishing()) {
                                                                            Toast.makeText(activity,
                                                                                    R.string.translate_model_deleted,
                                                                                    Toast.LENGTH_SHORT).show();
                                                                            showManageLanguagesDialog(activity);
                                                                        }
                                                                    }
                                                                });
                                                    }
                                                })
                                                .setNegativeButton(android.R.string.cancel, null)
                                                .show();
                                    }
                                })
                                .setNegativeButton(android.R.string.ok, null)
                                .show();
                    }
                });
    }
}
