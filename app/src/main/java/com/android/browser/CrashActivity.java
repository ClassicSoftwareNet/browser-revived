package com.android.browser;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class CrashActivity extends Activity {
    public static final String EXTRA_STACKTRACE = "stacktrace";
    public static final String EXTRA_AUTO_SEND = "auto_send";
    private static final String CRASH_REPORT_ENDPOINT =
            "https://crashlog.classicsoftwarenet.workers.dev/";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeHelper.applyHoloActivityTheme(this);
        super.onCreate(savedInstanceState);
        final String rawTrace = getIntent().getStringExtra(EXTRA_STACKTRACE);
        final String trace = (rawTrace != null && !rawTrace.isEmpty())
                ? redactExceptionMessages(rawTrace)
                : "";
        final boolean autoSend = getIntent().getBooleanExtra(EXTRA_AUTO_SEND, false);
        final String display = !trace.isEmpty() ? trace : "No crash details available.";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView header = new TextView(this);
        header.setText("Browser Revived Crash Log");
        header.setTextSize(18);
        root.addView(header);

        final TextView statusView = new TextView(this);
        statusView.setTextSize(13);
        statusView.setPadding(0, (int) (4 * getResources().getDisplayMetrics().density),
                0, (int) (8 * getResources().getDisplayMetrics().density));
        root.addView(statusView);

        Button copyBtn = new Button(this);
        copyBtn.setText("Copy Crash Log");
        copyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("Browser Crash Log", display));
                    Toast.makeText(CrashActivity.this, "Copied to clipboard", Toast.LENGTH_SHORT).show();
                }
            }
        });
        root.addView(copyBtn);

        ScrollView scroll = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(display);
        tv.setTextIsSelectable(true);
        tv.setTextSize(12);
        scroll.addView(tv);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        if (autoSend && trace != null && !trace.isEmpty()) {
            statusView.setText(R.string.crash_report_sending);
            sendCrashReportAsync(trace, statusView);
        } else {
            statusView.setVisibility(View.GONE);
        }
    }

    private void sendCrashReportAsync(final String trace, final TextView statusView) {
        final String appVersion = getAppVersionName();
        final String androidVersion = Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
        final String deviceModel = Build.MANUFACTURER + " " + Build.MODEL;

        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                HttpURLConnection conn = null;
                try {
                    JSONObject payload = new JSONObject();
                    payload.put("appVersion", appVersion);
                    payload.put("androidVersion", androidVersion);
                    payload.put("deviceModel", deviceModel);
                    payload.put("trace", trace);
                    byte[] body = payload.toString().getBytes("UTF-8");

                    URL url = new URL(CRASH_REPORT_ENDPOINT);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    conn.setFixedLengthStreamingMode(body.length);

                    OutputStream out = conn.getOutputStream();
                    out.write(body);
                    out.flush();
                    out.close();

                    int code = conn.getResponseCode();
                    ok = (code >= 200 && code < 300);
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) {
                        conn.disconnect();
                    }
                }
                final boolean sent = ok;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        statusView.setText(sent ? R.string.crash_report_sent : R.string.crash_report_failed);
                    }
                });
            }
        }, "CrashReporter-Send").start();
    }

    /**
     * Strips exception messages after the class name (e.g. "MalformedURLException: https://...")
     * while preserving exception class names and stack frames so URLs or user input never leak.
     */
    public static String redactExceptionMessages(String rawTrace) {
        if (rawTrace == null || rawTrace.isEmpty()) return "";
        String[] lines = rawTrace.split("\\r?\\n");
        StringBuilder sb = new StringBuilder(rawTrace.length());
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("at ") || trimmed.startsWith("... ")) {
                sb.append(line);
            } else if (trimmed.startsWith("Caused by: ")) {
                String rest = trimmed.substring("Caused by: ".length());
                int colon = rest.indexOf(':');
                sb.append("Caused by: ").append(colon > 0 ? rest.substring(0, colon) : rest);
            } else if (trimmed.startsWith("Suppressed: ")) {
                String rest = trimmed.substring("Suppressed: ".length());
                int colon = rest.indexOf(':');
                sb.append("Suppressed: ").append(colon > 0 ? rest.substring(0, colon) : rest);
            } else {
                int colon = line.indexOf(':');
                sb.append(colon > 0 ? line.substring(0, colon) : line);
            }
            if (i + 1 < lines.length) sb.append('\n');
        }
        return sb.toString();
    }

    private String getAppVersionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "unknown";
        } catch (Exception e) {
            return "unknown";
        }
    }
}
