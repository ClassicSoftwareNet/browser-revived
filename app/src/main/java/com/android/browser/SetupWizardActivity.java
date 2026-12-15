package com.android.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.android.browser.cloud.AccountValidation;
import com.android.browser.cloud.AvatarManager;
import com.android.browser.cloud.CloudSyncManager;
import com.android.browser.cloud.PasswordVaultStore;
import com.android.browser.cloud.SecureAuthStore;
import com.android.browser.cloud.SupabaseAuthClient;

import java.util.Calendar;

/**
 * Authentic Android 4.4 KitKat Holo-styled First-Run Setup Wizard.
 * Runs once on fresh install:
 *   1. Welcome (app icon + Browser Revived overview)
 *   2. Account & Sync (Sign in / Create account / Skip for later)
 *   3. Customize Theme (Dark / Light / System + Custom Color swatches & HEX with live preview)
 *   4. All Set! (Opt-in Crash Reports checkbox, unchecked by default in wizard)
 */
public class SetupWizardActivity extends Activity {
    public static final String PREF_SETUP_COMPLETED = "setup_completed_v1";
    public static final String PRIVACY_POLICY_URL =
            "https://classicsoftwarenet.github.io/browser-revived-privacy/";
    private static final int TOTAL_STEPS = 5;

    private static final int[] PRESET_SWATCHES = {
            0xFF212121, 0xFF0D47A1, 0xFF00695C, 0xFF2E7D32, 0xFF6A1B9A, 0xFFB71C1C,
            0xFFF5F5F5, 0xFFBBDEFB, 0xFFB2DFDB, 0xFFC8E6C9, 0xFFE1BEE7, 0xFFFFCDD2
    };

    private int mStep = 0;
    private boolean mCrashReportsChecked = false; // Unchecked by default (opt-in)
    private boolean mAdBlockChecked = true;      // Checked by default in setup screen
    private String mAdBlockSource = AdBlocker.SOURCE_BUILTIN;
    private boolean mBusy = false;

    private SupabaseAuthClient mAuth;
    private CloudSyncManager mSync;
    private ProgressDialog mProgressDialog;

    private TextView mHeaderTitle;
    private TextView mStepIndicator;
    private FrameLayout mContentHost;
    private Button mBtnBack;
    private Button mBtnNext;

    public static boolean needsSetup(Context context) {
        return !PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(PREF_SETUP_COMPLETED, false);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setTheme(android.R.style.Theme_Holo_NoActionBar);
        super.onCreate(savedInstanceState);

        if (savedInstanceState != null) {
            mStep = savedInstanceState.getInt("step", 0);
            mCrashReportsChecked = savedInstanceState.getBoolean("crash", false);
        }

        mAuth = new SupabaseAuthClient(this);
        mSync = CloudSyncManager.getInstance(this);

        buildShell();
        renderStep();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("step", mStep);
        outState.putBoolean("crash", mCrashReportsChecked);
    }

    @Override
    protected void onDestroy() {
        dismissProgress();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (mStep > 0) {
            mStep--;
            renderStep();
        } else {
            super.onBackPressed();
        }
    }

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF181818);
        root.setFitsSystemWindows(true);

        // Centered max-width container so tablets look crisp and balanced
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int maxW = dp(580);
        LinearLayout.LayoutParams containerLp = new LinearLayout.LayoutParams(
                Math.min(screenW, maxW), ViewGroup.LayoutParams.MATCH_PARENT);
        containerLp.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(container, containerLp);

        // Classic KitKat Holo Setup Header
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(24), dp(22), dp(24), dp(12));

        mHeaderTitle = new TextView(this);
        mHeaderTitle.setTextColor(0xFF33B5E5);
        mHeaderTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        mHeaderTitle.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        headerRow.addView(mHeaderTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mStepIndicator = new TextView(this);
        mStepIndicator.setTextColor(0xFF888888);
        mStepIndicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        headerRow.addView(mStepIndicator);
        container.addView(headerRow);

        // Iconic 2dp Holo Blue divider
        View holoLine = new View(this);
        holoLine.setBackgroundColor(0xFF33B5E5);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2));
        lineLp.leftMargin = dp(24);
        lineLp.rightMargin = dp(24);
        container.addView(holoLine, lineLp);

        // Scrollable step content area
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        mContentHost = new FrameLayout(this);
        mContentHost.setPadding(dp(24), dp(20), dp(24), dp(20));
        scroll.addView(mContentHost, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom divider + KitKat Back / Next navigation bar
        View bottomDivider = new View(this);
        bottomDivider.setBackgroundColor(0xFF333333);
        container.addView(bottomDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER_VERTICAL);
        navBar.setPadding(dp(16), dp(10), dp(16), dp(12));

        mBtnBack = new Button(this, null, android.R.attr.borderlessButtonStyle);
        mBtnBack.setText(R.string.setup_back);
        mBtnBack.setTextColor(0xFFCCCCCC);
        mBtnBack.setOnClickListener(v -> {
            if (mStep > 0) {
                mStep--;
                renderStep();
            }
        });
        navBar.addView(mBtnBack);

        View spacer = new View(this);
        navBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        mBtnNext = new Button(this, null, android.R.attr.borderlessButtonStyle);
        mBtnNext.setTextColor(0xFF33B5E5);
        mBtnNext.setTypeface(null, Typeface.BOLD);
        mBtnNext.setOnClickListener(v -> {
            if (mStep < TOTAL_STEPS - 1) {
                mStep++;
                renderStep();
            } else {
                finishSetup();
            }
        });
        navBar.addView(mBtnNext);
        container.addView(navBar);

        setContentView(root);
    }

    private void renderStep() {
        mContentHost.removeAllViews();
        mStepIndicator.setText((mStep + 1) + " / " + TOTAL_STEPS);
        mBtnBack.setVisibility(mStep == 0 ? View.INVISIBLE : View.VISIBLE);

        switch (mStep) {
            case 0:
                mHeaderTitle.setText(R.string.setup_welcome_title);
                mBtnNext.setText(R.string.setup_next);
                buildStepWelcome();
                break;
            case 1:
                mHeaderTitle.setText(R.string.pref_privacy_policy_title);
                mBtnNext.setText(R.string.setup_next);
                buildStepPrivacy();
                break;
            case 2:
                mHeaderTitle.setText(R.string.setup_account_title);
                mBtnNext.setText(mAuth.getStore().isSignedIn()
                        ? R.string.setup_next : R.string.setup_skip);
                buildStepAccount();
                break;
            case 3:
                mHeaderTitle.setText(R.string.setup_theme_title);
                mBtnNext.setText(R.string.setup_next);
                buildStepTheme();
                break;
            case 4:
                mHeaderTitle.setText(R.string.setup_done_title);
                mBtnNext.setText(R.string.setup_finish);
                buildStepDone();
                break;
        }
    }

    private void buildStepPrivacy() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView desc = new TextView(this);
        desc.setText(R.string.setup_privacy_desc);
        desc.setTextColor(0xFFEEEEEE);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        desc.setLineSpacing(dp(4), 1f);
        col.addView(desc, lpMatch(dp(8), dp(18)));

        LinearLayout linkCard = makeHoloCard();
        linkCard.setClickable(true);
        linkCard.setOnClickListener(v -> showPrivacyPolicyWebViewDialog(this));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(R.string.setup_privacy_read_link);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvTitle.setTypeface(null, Typeface.BOLD);
        linkCard.addView(tvTitle);

        TextView tvUrl = new TextView(this);
        tvUrl.setText(PRIVACY_POLICY_URL);
        tvUrl.setTextColor(0xFF33B5E5);
        tvUrl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvUrl.setPaintFlags(tvUrl.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        tvUrl.setPadding(0, dp(4), 0, 0);
        linkCard.addView(tvUrl);

        col.addView(linkCard, lpMatch(0, dp(14)));

        TextView note = new TextView(this);
        note.setText(R.string.setup_privacy_continue_note);
        note.setTextColor(0xFF999999);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        note.setPadding(dp(4), 0, dp(4), 0);
        col.addView(note, lpMatch(0, dp(8)));

        mContentHost.addView(col);
    }

    public static void showPrivacyPolicyWebViewDialog(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        float d = activity.getResources().getDisplayMetrics().density;
        int webHeight = (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.62f);

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);

        final android.widget.ProgressBar bar = new android.widget.ProgressBar(
                activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        container.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (4 * d)));

        final android.webkit.WebView webView = new android.webkit.WebView(activity);
        webView.getSettings().setJavaScriptEnabled(false);
        webView.getSettings().setDomStorageEnabled(false);
        webView.setBackgroundColor(0xFF111111);
        webView.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public void onPageFinished(android.webkit.WebView view, String url) {
                bar.setVisibility(View.GONE);
            }

            @Override
            public void onReceivedError(android.webkit.WebView view, int errorCode,
                    String description, String failingUrl) {
                bar.setVisibility(View.GONE);
            }
        });
        webView.loadUrl(PRIVACY_POLICY_URL);
        container.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, webHeight));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.pref_privacy_policy_title)
                .setView(container)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.setOnDismissListener(di -> {
            try {
                webView.stopLoading();
                webView.destroy();
            } catch (Throwable ignored) {}
        });
        dialog.show();
    }

    private void buildStepWelcome() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher_browser);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(84), dp(84));
        iconLp.topMargin = dp(16);
        iconLp.bottomMargin = dp(16);
        col.addView(icon, iconLp);

        TextView appTitle = new TextView(this);
        appTitle.setText(R.string.app_revived_name);
        appTitle.setTextColor(Color.WHITE);
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        appTitle.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        appTitle.setGravity(Gravity.CENTER);
        col.addView(appTitle, lpWrap(0, dp(10)));

        TextView desc = new TextView(this);
        desc.setText(R.string.setup_welcome_desc);
        desc.setTextColor(0xFFCCCCCC);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(dp(4), 1f);
        col.addView(desc, lpMatch(0, dp(22)));

        // Subtle Holo feature list card
        LinearLayout card = makeHoloCard();
        addBullet(card, getString(R.string.setup_feature_adblock));
        addBullet(card, getString(R.string.setup_feature_sync));
        addBullet(card, getString(R.string.setup_feature_themes));
        col.addView(card, lpMatch(0, dp(8)));

        mContentHost.addView(col);
    }

    private void buildStepAccount() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView desc = new TextView(this);
        desc.setText(R.string.setup_account_desc);
        desc.setTextColor(0xFFCCCCCC);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        desc.setLineSpacing(dp(3), 1f);
        col.addView(desc, lpMatch(dp(4), dp(18)));

        SecureAuthStore store = mAuth.getStore();
        if (store.isSignedIn()) {
            LinearLayout card = makeHoloCard();
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);

            ImageView pfp = new ImageView(this);
            LinearLayout.LayoutParams pfpLp = new LinearLayout.LayoutParams(dp(52), dp(52));
            pfpLp.rightMargin = dp(14);
            AvatarManager.loadToolbarAvatarAsync(this, pfp);
            card.addView(pfp, pfpLp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView tvName = new TextView(this);
            tvName.setText(store.getDisplayName() != null ? store.getDisplayName() : store.getEmail());
            tvName.setTextColor(Color.WHITE);
            tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            tvName.setTypeface(null, Typeface.BOLD);
            info.addView(tvName);

            TextView tvEmail = new TextView(this);
            tvEmail.setText(store.getEmail() != null ? store.getEmail() : "");
            tvEmail.setTextColor(0xFFAAAAAA);
            tvEmail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            info.addView(tvEmail);

            card.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            col.addView(card, lpMatch(0, dp(12)));
        } else {
            Button btnSignIn = new Button(this);
            btnSignIn.setText(R.string.cloud_sign_in);
            btnSignIn.setOnClickListener(v -> showSignInDialog());
            col.addView(btnSignIn, lpMatch(0, dp(10)));

            Button btnCreate = new Button(this);
            btnCreate.setText(R.string.cloud_create_account);
            btnCreate.setOnClickListener(v -> showCreateAccountDialog());
            col.addView(btnCreate, lpMatch(0, dp(16)));

            TextView laterNote = new TextView(this);
            laterNote.setText(R.string.setup_account_later_note);
            laterNote.setTextColor(0xFF999999);
            laterNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            col.addView(laterNote, lpMatch(0, dp(8)));
        }

        mContentHost.addView(col);
    }

    private void buildStepTheme() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // Live miniature browser toolbar preview
        final LinearLayout previewFrame = new LinearLayout(this);
        previewFrame.setOrientation(LinearLayout.VERTICAL);
        previewFrame.setPadding(dp(1), dp(1), dp(1), dp(1));
        previewFrame.setBackgroundColor(0xFF444444);

        final LinearLayout previewTabStrip = new LinearLayout(this);
        previewTabStrip.setOrientation(LinearLayout.HORIZONTAL);
        previewTabStrip.setPadding(dp(8), dp(6), dp(8), 0);
        final TextView previewTab = new TextView(this);
        previewTab.setText("Browser Revived   ×");
        previewTab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        previewTab.setPadding(dp(12), dp(6), dp(12), dp(6));
        previewTabStrip.addView(previewTab);
        previewFrame.addView(previewTabStrip);

        final LinearLayout previewToolbar = new LinearLayout(this);
        previewToolbar.setOrientation(LinearLayout.HORIZONTAL);
        previewToolbar.setGravity(Gravity.CENTER_VERTICAL);
        previewToolbar.setPadding(dp(10), dp(8), dp(10), dp(8));
        final TextView previewUrl = new TextView(this);
        previewUrl.setText("https://example.com");
        previewUrl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        previewUrl.setPadding(dp(10), dp(6), dp(10), dp(6));
        previewToolbar.addView(previewUrl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        previewFrame.addView(previewToolbar);

        col.addView(previewFrame, lpMatch(0, dp(16)));

        final Runnable refreshPreview = () -> {
            ThemeHelper.Palette p = ThemeHelper.getPalette(this);
            previewTabStrip.setBackgroundColor(p.tabStripColor);
            previewTab.setBackgroundColor(p.toolbarColor);
            previewTab.setTextColor(p.textPrimary);
            previewToolbar.setBackgroundColor(p.toolbarColor);
            previewUrl.setBackgroundColor(p.urlInputBgColor);
            previewUrl.setTextColor(p.textPrimary);
        };
        refreshPreview.run();

        // Standard Theme RadioGroup (Dark / Light / System)
        final RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(RadioGroup.VERTICAL);
        final String[] values = {
                ThemeHelper.THEME_DARK, ThemeHelper.THEME_LIGHT, ThemeHelper.THEME_SYSTEM
        };
        final String[] labels = getResources().getStringArray(R.array.pref_theme_choices);
        String curTheme = ThemeHelper.getThemePref(this);
        boolean hasCustom = ThemeHelper.hasCustomColor(this);

        for (int i = 0; i < values.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(View.generateViewId());
            rb.setText(i < labels.length ? labels[i] : values[i]);
            rb.setTextColor(0xFFEEEEEE);
            rb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            rb.setPadding(dp(6), dp(8), dp(6), dp(8));
            rb.setTag(values[i]);
            rg.addView(rb);
            if (!hasCustom && values[i].equals(curTheme)) {
                rb.setChecked(true);
            }
        }

        rg.setOnCheckedChangeListener((group, checkedId) -> {
            View v = group.findViewById(checkedId);
            if (v != null && v.getTag() instanceof String) {
                String chosen = (String) v.getTag();
                PreferenceManager.getDefaultSharedPreferences(this).edit()
                        .putString(ThemeHelper.PREF_APP_THEME, chosen).apply();
                ThemeHelper.setCustomColorString(this, "");
                refreshPreview.run();
            }
        });
        col.addView(rg, lpMatch(0, dp(14)));

        // Custom color swatches + HEX input
        TextView customLbl = new TextView(this);
        customLbl.setText(R.string.pref_custom_color_title);
        customLbl.setTextColor(0xFF33B5E5);
        customLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        customLbl.setTypeface(null, Typeface.BOLD);
        col.addView(customLbl, lpMatch(0, dp(8)));

        final EditText etHex = new EditText(this);
        etHex.setHint("#33B5E5 or rgb(51, 181, 229)");
        etHex.setSingleLine(true);
        etHex.setText(ThemeHelper.getCustomColorString(this));

        for (int row = 0; row < 2; row++) {
            LinearLayout swRow = new LinearLayout(this);
            swRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 6; c++) {
                final int color = PRESET_SWATCHES[row * 6 + c];
                View sw = new View(this);
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(color);
                gd.setCornerRadius(dp(4));
                gd.setStroke(dp(1), 0x66FFFFFF);
                sw.setBackground(gd);
                sw.setOnClickListener(v -> {
                    String hex = ThemeHelper.toHexString(color);
                    etHex.setText(hex);
                    ThemeHelper.setCustomColorString(this, hex);
                    rg.clearCheck();
                    refreshPreview.run();
                });
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(36), 1f);
                slp.setMargins(dp(3), dp(3), dp(3), dp(3));
                swRow.addView(sw, slp);
            }
            col.addView(swRow);
        }

        LinearLayout hexRow = new LinearLayout(this);
        hexRow.setOrientation(LinearLayout.HORIZONTAL);
        hexRow.setGravity(Gravity.CENTER_VERTICAL);
        hexRow.addView(etHex, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnApplyHex = new Button(this);
        btnApplyHex.setText(android.R.string.ok);
        btnApplyHex.setOnClickListener(v -> {
            Integer parsed = ThemeHelper.parseColorString(etHex.getText().toString());
            if (parsed == null) {
                Toast.makeText(this, R.string.pref_custom_color_invalid, Toast.LENGTH_SHORT).show();
                return;
            }
            String hex = ThemeHelper.toHexString(parsed);
            etHex.setText(hex);
            ThemeHelper.setCustomColorString(this, hex);
            rg.clearCheck();
            refreshPreview.run();
        });
        hexRow.addView(btnApplyHex);
        col.addView(hexRow, lpMatch(dp(8), dp(8)));

        mContentHost.addView(col);
    }

    private void buildStepDone() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView ready = new TextView(this);
        ready.setText(R.string.setup_done_desc);
        ready.setTextColor(0xFFEEEEEE);
        ready.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        ready.setLineSpacing(dp(4), 1f);
        col.addView(ready, lpMatch(dp(8), dp(20)));

        // 1. Crash reports — checkbox inside card, info separated below
        LinearLayout crashCard = makeHoloCard();
        CheckBox cbCrash = new CheckBox(this);
        cbCrash.setText(R.string.setup_crash_reports_checkbox);
        cbCrash.setTextColor(Color.WHITE);
        cbCrash.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cbCrash.setChecked(mCrashReportsChecked);
        cbCrash.setOnCheckedChangeListener((btn, isChecked) -> mCrashReportsChecked = isChecked);
        crashCard.addView(cbCrash);
        col.addView(crashCard, lpMatch(0, dp(6)));

        TextView crashNote = new TextView(this);
        crashNote.setText(R.string.pref_crash_reports_enabled_summary);
        crashNote.setTextColor(0xFFAAAAAA);
        crashNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        crashNote.setPadding(dp(4), 0, dp(4), 0);
        col.addView(crashNote, lpMatch(0, dp(18)));

        // 2. Ad blocker — checkbox inside card, info + filter list picker separated below
        LinearLayout adCard = makeHoloCard();
        CheckBox cbAdBlock = new CheckBox(this);
        cbAdBlock.setText(R.string.pref_adblock_enabled);
        cbAdBlock.setTextColor(Color.WHITE);
        cbAdBlock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cbAdBlock.setChecked(mAdBlockChecked);
        adCard.addView(cbAdBlock);
        col.addView(adCard, lpMatch(0, dp(6)));

        TextView adNote = new TextView(this);
        adNote.setText(R.string.pref_adblock_enabled_summary);
        adNote.setTextColor(0xFFAAAAAA);
        adNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        adNote.setPadding(dp(4), 0, dp(4), 0);
        col.addView(adNote, lpMatch(0, dp(10)));

        // Filter list picker (preset lists only for clean first-run setup)
        final LinearLayout listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(dp(4), 0, dp(4), 0);

        TextView tvListLabel = new TextView(this);
        tvListLabel.setText(R.string.pref_adblock_source);
        tvListLabel.setTextColor(0xFF33B5E5);
        tvListLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvListLabel.setTypeface(null, Typeface.BOLD);
        listContainer.addView(tvListLabel, lpMatch(0, dp(4)));

        String[] allChoices = getResources().getStringArray(R.array.pref_adblock_source_choices);
        String[] allValues = getResources().getStringArray(R.array.pref_adblock_source_values);
        final java.util.List<String> presetLabels = new java.util.ArrayList<String>();
        final java.util.List<String> presetValues = new java.util.ArrayList<String>();
        int selectedIdx = 0;
        for (int i = 0; i < allValues.length && i < allChoices.length; i++) {
            String val = allValues[i];
            if (AdBlocker.SOURCE_CUSTOM_URL.equals(val) || AdBlocker.SOURCE_LOCAL_FILE.equals(val)) {
                continue;
            }
            if (val.equals(mAdBlockSource)) {
                selectedIdx = presetValues.size();
            }
            presetLabels.add(allChoices[i]);
            presetValues.add(val);
        }

        final Spinner spAdList = new Spinner(this);
        ArrayAdapter<String> listAdapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, presetLabels);
        listAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spAdList.setAdapter(listAdapter);
        if (selectedIdx < presetValues.size()) {
            spAdList.setSelection(selectedIdx);
        }
        spAdList.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < presetValues.size()) {
                    mAdBlockSource = presetValues.get(pos);
                }
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        listContainer.addView(spAdList, lpMatch(0, dp(8)));

        listContainer.setVisibility(mAdBlockChecked ? View.VISIBLE : View.GONE);
        cbAdBlock.setOnCheckedChangeListener((btn, isChecked) -> {
            mAdBlockChecked = isChecked;
            listContainer.setVisibility(isChecked ? View.VISIBLE : View.GONE);
        });

        col.addView(listContainer, lpMatch(0, dp(12)));
        mContentHost.addView(col);
    }

    private void finishSetup() {
        SharedPreferences.Editor ed = PreferenceManager.getDefaultSharedPreferences(this).edit();
        ed.putBoolean(PreferenceKeys.PREF_CRASH_REPORTS_ENABLED, mCrashReportsChecked);
        ed.putBoolean(PreferenceKeys.PREF_ADBLOCK_ENABLED, mAdBlockChecked);
        ed.putString(PreferenceKeys.PREF_ADBLOCK_SOURCE, mAdBlockSource);
        ed.putBoolean(PREF_SETUP_COMPLETED, true);
        ed.apply();

        AdBlocker.setEnabled(mAdBlockChecked);
        if (mAdBlockChecked) {
            Context appCtx = getApplicationContext();
            if (AdBlocker.SOURCE_ADGUARD_MOBILE.equals(mAdBlockSource)) {
                AdBlocker.downloadList(appCtx, AdBlocker.URL_ADGUARD_MOBILE, null);
            } else if (AdBlocker.SOURCE_EASYLIST.equals(mAdBlockSource)) {
                AdBlocker.downloadList(appCtx, AdBlocker.URL_EASYLIST, null);
            } else if (AdBlocker.SOURCE_PETER_LOWE.equals(mAdBlockSource)) {
                AdBlocker.downloadList(appCtx, AdBlocker.URL_PETER_LOWE, null);
            } else if (AdBlocker.SOURCE_STEVENBLACK.equals(mAdBlockSource)) {
                AdBlocker.downloadList(appCtx, AdBlocker.URL_STEVENBLACK, null);
            } else {
                AdBlocker.loadBuiltinAsync(appCtx, null);
            }
        }

        Intent launch = new Intent(this, BrowserActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(launch);
        finish();
    }

    private void showSignInDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(16), dp(10), dp(16), dp(4));

        final EditText etEmail = new EditText(this);
        etEmail.setHint(R.string.cloud_email_hint);
        etEmail.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        etEmail.setSingleLine(true);
        form.addView(etEmail);

        final EditText etPassword = new EditText(this);
        etPassword.setHint(R.string.cloud_password_hint);
        etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPassword.setSingleLine(true);
        form.addView(etPassword);

        new AlertDialog.Builder(this)
                .setTitle(R.string.cloud_sign_in)
                .setView(form)
                .setPositiveButton(R.string.cloud_sign_in, (d, w) -> {
                    if (mBusy) return;
                    String email = etEmail.getText().toString().trim();
                    String pass = etPassword.getText().toString();
                    mBusy = true;
                    showProgress(R.string.cloud_progress_signing_in);
                    BackgroundHandler.execute(() -> {
                        SupabaseAuthClient.AuthResult res = mAuth.signIn(email, pass);
                        runOnUiThread(() -> handleAuthResult(res, pass));
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCreateAccountDialog() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(16), dp(10), dp(16), dp(4));
        scroll.addView(form);

        final EditText etDisplayName = new EditText(this);
        etDisplayName.setHint(R.string.cloud_display_name_hint);
        etDisplayName.setSingleLine(true);
        form.addView(etDisplayName);

        TextView ageLabel = new TextView(this);
        ageLabel.setText(R.string.cloud_birth_date_label);
        ageLabel.setPadding(0, dp(8), 0, dp(4));
        form.addView(ageLabel);

        LinearLayout dobRow = new LinearLayout(this);
        dobRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams third = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

        final Spinner spDay = new Spinner(this);
        String[] days = new String[31];
        for (int i = 0; i < 31; i++) days[i] = String.format("%02d", i + 1);
        spDay.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, days));
        dobRow.addView(spDay, third);

        final Spinner spMonth = new Spinner(this);
        String[] months = new String[12];
        for (int i = 0; i < 12; i++) months[i] = String.format("%02d", i + 1);
        spMonth.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, months));
        dobRow.addView(spMonth, third);

        final Spinner spYear = new Spinner(this);
        int curYear = Calendar.getInstance().get(Calendar.YEAR);
        int yearCount = curYear - 1920 + 1;
        String[] years = new String[yearCount];
        for (int i = 0; i < yearCount; i++) years[i] = String.valueOf(curYear - i);
        spYear.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, years));
        spYear.setSelection(Math.min(20, yearCount - 1));
        dobRow.addView(spYear, third);
        form.addView(dobRow);

        final EditText etEmail = new EditText(this);
        etEmail.setHint(R.string.cloud_email_hint);
        etEmail.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        etEmail.setSingleLine(true);
        form.addView(etEmail);

        final EditText etPassword = new EditText(this);
        etPassword.setHint(R.string.cloud_password_hint);
        etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPassword.setSingleLine(true);
        form.addView(etPassword);

        new AlertDialog.Builder(this)
                .setTitle(R.string.cloud_create_account)
                .setView(scroll)
                .setPositiveButton(R.string.cloud_create_account, (d, w) -> {
                    if (mBusy) return;
                    String name = etDisplayName.getText().toString();
                    int day = spDay.getSelectedItemPosition() + 1;
                    int month = spMonth.getSelectedItemPosition() + 1;
                    int year = Integer.parseInt((String) spYear.getSelectedItem());
                    String email = etEmail.getText().toString().trim();
                    String pass = etPassword.getText().toString();

                    if (!AccountValidation.isAtLeast13(year, month, day)) {
                        Toast.makeText(this, R.string.cloud_age_gate_blocked, Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (AccountValidation.validateDisplayName(name) == null) {
                        Toast.makeText(this, R.string.cloud_display_name_invalid, Toast.LENGTH_LONG).show();
                        return;
                    }
                    mBusy = true;
                    showProgress(R.string.cloud_progress_creating_account);
                    BackgroundHandler.execute(() -> {
                        SupabaseAuthClient.AuthResult res = mAuth.signUp(email, pass, name, year, month, day);
                        runOnUiThread(() -> handleAuthResult(res, pass));
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void handleAuthResult(SupabaseAuthClient.AuthResult res, final String accountPassword) {
        mBusy = false;
        dismissProgress();
        if (isFinishing()) return;
        if (res.ok) {
            Toast.makeText(this, R.string.cloud_signed_in_ok, Toast.LENGTH_SHORT).show();
            CloudSyncManager.showChooseSyncDialog(this, mSync, () -> {
                if (isFinishing()) return;
                if (!mSync.isAnySyncEnabled()) {
                    BackgroundHandler.execute(() -> {
                        String uid = mAuth.getStore().getUserId();
                        PasswordVaultStore vault = PasswordVaultStore.getInstance(this);
                        vault.prepareForAccount(uid);
                        if (accountPassword != null && !accountPassword.isEmpty()) {
                            vault.onAccountAuthenticated(uid, accountPassword.toCharArray());
                        }
                    });
                    renderStep();
                    return;
                }
                mBusy = true;
                showProgress(R.string.cloud_progress_syncing);
                BackgroundHandler.execute(() -> {
                    String uid = mAuth.getStore().getUserId();
                    PasswordVaultStore vault = PasswordVaultStore.getInstance(this);
                    vault.prepareForAccount(uid);
                    final CloudSyncManager.SyncResult syncRes = mSync.syncNowBlocking();
                    if (accountPassword != null && !accountPassword.isEmpty()) {
                        vault.onAccountAuthenticated(uid, accountPassword.toCharArray());
                        if (mSync.isSyncPasswordsEnabled()) {
                            mSync.flushDirtyBlocking();
                        }
                    }
                    runOnUiThread(() -> {
                        mBusy = false;
                        dismissProgress();
                        if (!isFinishing()) {
                            if (!syncRes.ok && syncRes.message != null) {
                                Toast.makeText(SetupWizardActivity.this, syncRes.message, Toast.LENGTH_LONG).show();
                            }
                            renderStep();
                        }
                    });
                });
            });
        } else {
            String msg = res.errorMessage;
            if ("UNDERAGE".equals(msg)) msg = getString(R.string.cloud_age_gate_blocked);
            else if ("INVALID_DISPLAY_NAME".equals(msg)) msg = getString(R.string.cloud_display_name_invalid);
            else if ("INVALID_CREDENTIALS".equals(msg)) msg = getString(R.string.cloud_invalid_credentials);
            Toast.makeText(this, msg != null ? msg : getString(R.string.cloud_generic_error),
                    Toast.LENGTH_LONG).show();
        }
    }

    @SuppressWarnings("deprecation")
    private void showProgress(int msgResId) {
        if (isFinishing()) return;
        dismissProgress();
        mProgressDialog = new ProgressDialog(this);
        mProgressDialog.setIndeterminate(true);
        mProgressDialog.setCancelable(false);
        mProgressDialog.setMessage(getString(msgResId));
        mProgressDialog.show();
    }

    private void dismissProgress() {
        if (mProgressDialog != null) {
            try { if (mProgressDialog.isShowing()) mProgressDialog.dismiss(); } catch (Exception ignored) {}
            mProgressDialog = null;
        }
    }

    private LinearLayout makeHoloCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF222222);
        bg.setStroke(dp(1), 0xFF333333);
        bg.setCornerRadius(dp(2));
        card.setBackground(bg);
        return card;
    }

    private void addBullet(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText("•  " + text);
        tv.setTextColor(0xFFDDDDDD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setPadding(0, dp(4), 0, dp(4));
        parent.addView(tv);
    }

    private LinearLayout.LayoutParams lpMatch(int top, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = top;
        lp.bottomMargin = bottom;
        return lp;
    }

    private LinearLayout.LayoutParams lpWrap(int top, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = top;
        lp.bottomMargin = bottom;
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
