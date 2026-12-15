package com.android.browser.cloud;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.android.browser.BackgroundHandler;
import com.android.browser.R;
import com.android.browser.ThemeHelper;

import java.util.Calendar;
import java.util.Date;

/**
 * Native Account, Profile, Sync & Offline Bookmark Backup screen.
 * Lives completely outside the visited-website WebView for strict session isolation.
 */
public class AccountSyncActivity extends Activity {
    private static final int REQ_PICK_AVATAR = 4001;
    private static final int REQ_EXPORT_HTML = 4002;
    private static final int REQ_EXPORT_JSON = 4003;
    private static final int REQ_IMPORT_BOOKMARKS = 4004;

    private SupabaseAuthClient mAuth;
    private CloudSyncManager mSync;
    private LinearLayout mRoot;
    private boolean mSignUpMode = false;
    private boolean mBusy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeHelper.applyHoloActivityTheme(this);
        super.onCreate(savedInstanceState);
        ThemeHelper.applyActionBarColor(this);

        ActionBar bar = getActionBar();
        if (bar != null) {
            bar.setDisplayHomeAsUpEnabled(true);
            bar.setTitle(R.string.pref_account_sync_title);
        }

        mAuth = new SupabaseAuthClient(this);
        mSync = CloudSyncManager.getInstance(this);

        ScrollView scroll = new ScrollView(this);
        mRoot = new LinearLayout(this);
        mRoot.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        mRoot.setPadding(pad, pad, pad, pad);
        scroll.addView(mRoot, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        rebuildUi();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void rebuildUi() {
        mRoot.removeAllViews();

        if (!CloudConfig.isSupabaseConfigured()) {
            TextView banner = new TextView(this);
            banner.setText(R.string.cloud_not_configured_notice);
            banner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            banner.setPadding(dp(12), dp(10), dp(12), dp(10));
            banner.setBackgroundColor(ThemeHelper.getPalette(this).isLight ? 0x22FF9800 : 0x33FF9800);
            mRoot.addView(banner, lpMatchWrap(0, dp(12)));
        }

        if (mAuth.getStore().isSignedIn()) {
            buildSignedInUi();
        } else {
            buildSignedOutUi();
        }

        addDivider();
        buildOfflineBackupSection();
    }

    private void buildSignedOutUi() {
        // Mode switcher: Sign In / Create Account
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        Button btnSignIn = new Button(this);
        btnSignIn.setText(R.string.cloud_sign_in);
        btnSignIn.setEnabled(mSignUpMode);
        btnSignIn.setOnClickListener(v -> {
            mSignUpMode = false;
            rebuildUi();
        });

        Button btnSignUp = new Button(this);
        btnSignUp.setText(R.string.cloud_create_account);
        btnSignUp.setEnabled(!mSignUpMode);
        btnSignUp.setOnClickListener(v -> {
            mSignUpMode = true;
            rebuildUi();
        });

        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tabs.addView(btnSignIn, half);
        tabs.addView(btnSignUp, half);
        mRoot.addView(tabs, lpMatchWrap(0, dp(12)));

        final EditText etDisplayName = new EditText(this);
        final Spinner spMonth = new Spinner(this);
        final Spinner spYear = new Spinner(this);

        if (mSignUpMode) {
            etDisplayName.setHint(R.string.cloud_display_name_hint);
            etDisplayName.setSingleLine(true);
            mRoot.addView(etDisplayName, lpMatchWrap(0, dp(8)));

            TextView ageLabel = new TextView(this);
            ageLabel.setText(R.string.cloud_birth_date_label);
            ageLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            mRoot.addView(ageLabel, lpMatchWrap(dp(4), dp(4)));

            LinearLayout dobRow = new LinearLayout(this);
            dobRow.setOrientation(LinearLayout.HORIZONTAL);

            String[] months = new String[12];
            for (int i = 0; i < 12; i++) months[i] = String.format("%02d", i + 1);
            spMonth.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, months));

            int curYear = Calendar.getInstance().get(Calendar.YEAR);
            int yearCount = curYear - 1920 + 1;
            String[] years = new String[yearCount];
            for (int i = 0; i < yearCount; i++) years[i] = String.valueOf(curYear - i);
            spYear.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, years));
            spYear.setSelection(Math.min(20, yearCount - 1));

            dobRow.addView(spMonth, half);
            dobRow.addView(spYear, half);
            mRoot.addView(dobRow, lpMatchWrap(0, dp(8)));
        }

        final EditText etEmail = new EditText(this);
        etEmail.setHint(R.string.cloud_email_hint);
        etEmail.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        etEmail.setSingleLine(true);
        mRoot.addView(etEmail, lpMatchWrap(0, dp(8)));

        final EditText etPassword = new EditText(this);
        etPassword.setHint(R.string.cloud_password_hint);
        etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPassword.setSingleLine(true);
        mRoot.addView(etPassword, lpMatchWrap(0, dp(12)));

        Button submit = new Button(this);
        submit.setText(mSignUpMode ? R.string.cloud_create_account : R.string.cloud_sign_in);
        submit.setOnClickListener(v -> {
            if (mBusy) return;
            String email = etEmail.getText().toString().trim();
            String pass = etPassword.getText().toString();
            if (mSignUpMode) {
                String name = etDisplayName.getText().toString();
                int month = spMonth.getSelectedItemPosition() + 1;
                int year = Integer.parseInt((String) spYear.getSelectedItem());
                // Neutral client-side 13+ age gate before any network call
                if (!AccountValidation.isAtLeast13(year, month)) {
                    Toast.makeText(this, R.string.cloud_age_gate_blocked, Toast.LENGTH_LONG).show();
                    return;
                }
                if (AccountValidation.validateDisplayName(name) == null) {
                    Toast.makeText(this, R.string.cloud_display_name_invalid, Toast.LENGTH_LONG).show();
                    return;
                }
                setBusy(true);
                BackgroundHandler.execute(() -> {
                    SupabaseAuthClient.AuthResult res = mAuth.signUp(email, pass, name, year, month);
                    runOnUiThread(() -> handleAuthResult(res));
                });
            } else {
                setBusy(true);
                BackgroundHandler.execute(() -> {
                    SupabaseAuthClient.AuthResult res = mAuth.signIn(email, pass);
                    runOnUiThread(() -> handleAuthResult(res));
                });
            }
        });
        mRoot.addView(submit, lpMatchWrap(0, dp(6)));

        if (!mSignUpMode) {
            Button forgot = new Button(this);
            forgot.setText(R.string.cloud_forgot_password);
            forgot.setOnClickListener(v -> {
                String email = etEmail.getText().toString().trim();
                if (!AccountValidation.isValidEmail(email)) {
                    Toast.makeText(this, R.string.cloud_enter_valid_email, Toast.LENGTH_SHORT).show();
                    return;
                }
                setBusy(true);
                BackgroundHandler.execute(() -> {
                    SupabaseAuthClient.AuthResult res = mAuth.sendPasswordReset(email);
                    runOnUiThread(() -> {
                        setBusy(false);
                        Toast.makeText(this,
                                res.ok ? getString(R.string.cloud_reset_sent) : formatAuthError(res.errorMessage),
                                Toast.LENGTH_LONG).show();
                    });
                });
            });
            mRoot.addView(forgot, lpMatchWrap(0, dp(4)));
        }
    }

    private void buildSignedInUi() {
        SecureAuthStore store = mAuth.getStore();
        String displayName = store.getDisplayName();
        String email = store.getEmail();
        String avatarUrl = store.getAvatarUrl();
        String preset = store.getAvatarPreset();

        // Profile Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        final ImageView avatarView = new ImageView(this);
        int avSize = dp(64);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(avSize, avSize);
        avLp.rightMargin = dp(14);
        avatarView.setImageBitmap(AvatarManager.renderPresetAvatar(preset, displayName, 128));
        avatarView.setOnClickListener(v -> showAvatarDialog());
        header.addView(avatarView, avLp);

        BackgroundHandler.execute(() -> {
            Bitmap bmp = AvatarManager.loadOrRenderAvatar(this, avatarUrl, preset, displayName);
            runOnUiThread(() -> avatarView.setImageBitmap(bmp));
        });

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);

        TextView tvName = new TextView(this);
        tvName.setText(displayName != null ? displayName : "");
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tvName.setTypeface(null, Typeface.BOLD);
        info.addView(tvName);

        TextView tvEmail = new TextView(this);
        tvEmail.setText(email != null ? email : "");
        tvEmail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvEmail.setAlpha(0.75f);
        info.addView(tvEmail);

        header.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mRoot.addView(header, lpMatchWrap(0, dp(12)));

        // Profile Actions Row
        LinearLayout profileBtns = new LinearLayout(this);
        profileBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

        Button btnEditProfile = new Button(this);
        btnEditProfile.setText(R.string.cloud_edit_profile);
        btnEditProfile.setOnClickListener(v -> showEditDisplayNameDialog());
        profileBtns.addView(btnEditProfile, half);

        Button btnChangeAvatar = new Button(this);
        btnChangeAvatar.setText(R.string.cloud_change_avatar);
        btnChangeAvatar.setOnClickListener(v -> showAvatarDialog());
        profileBtns.addView(btnChangeAvatar, half);
        mRoot.addView(profileBtns, lpMatchWrap(0, dp(12)));

        // Sync Categories
        addSectionTitle(getString(R.string.cloud_sync_section));

        CheckBox cbBookmarks = makeSyncCheckbox(getString(R.string.cloud_sync_bookmarks),
                CloudSyncManager.PREF_SYNC_BOOKMARKS, mSync.isSyncBookmarksEnabled());
        mRoot.addView(cbBookmarks);

        CheckBox cbHistory = makeSyncCheckbox(getString(R.string.cloud_sync_history),
                CloudSyncManager.PREF_SYNC_HISTORY, mSync.isSyncHistoryEnabled());
        mRoot.addView(cbHistory);

        CheckBox cbSettings = makeSyncCheckbox(getString(R.string.cloud_sync_settings),
                CloudSyncManager.PREF_SYNC_SETTINGS, mSync.isSyncSettingsEnabled());
        mRoot.addView(cbSettings);

        // Nonfunctional password vault placeholder (for future client-side AES-GCM implementation)
        CheckBox cbPasswords = new CheckBox(this);
        cbPasswords.setText(R.string.cloud_sync_passwords_coming_soon);
        cbPasswords.setChecked(false);
        cbPasswords.setEnabled(false);
        cbPasswords.setAlpha(0.55f);
        mRoot.addView(cbPasswords, lpMatchWrap(0, dp(8)));

        long lastSynced = store.getLastSyncedAt();
        TextView tvLastSync = new TextView(this);
        tvLastSync.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvLastSync.setAlpha(0.75f);
        if (lastSynced > 0) {
            String formatted = DateFormat.getMediumDateFormat(this).format(new Date(lastSynced))
                    + " " + DateFormat.getTimeFormat(this).format(new Date(lastSynced));
            tvLastSync.setText(getString(R.string.cloud_last_synced, formatted));
        } else {
            tvLastSync.setText(R.string.cloud_never_synced);
        }
        mRoot.addView(tvLastSync, lpMatchWrap(0, dp(8)));

        Button btnSyncNow = new Button(this);
        btnSyncNow.setText(R.string.cloud_sync_now);
        btnSyncNow.setOnClickListener(v -> {
            if (mBusy) return;
            setBusy(true);
            BackgroundHandler.execute(() -> {
                CloudSyncManager.SyncResult res = mSync.syncNowBlocking();
                runOnUiThread(() -> {
                    setBusy(false);
                    Toast.makeText(this,
                            res.ok ? getString(R.string.cloud_sync_done) : res.message,
                            Toast.LENGTH_SHORT).show();
                    rebuildUi();
                });
            });
        });
        mRoot.addView(btnSyncNow, lpMatchWrap(0, dp(8)));

        // Sign Out & Delete Account
        LinearLayout dangerRow = new LinearLayout(this);
        dangerRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnSignOut = new Button(this);
        btnSignOut.setText(R.string.cloud_sign_out);
        btnSignOut.setOnClickListener(v -> {
            if (mBusy) return;
            setBusy(true);
            BackgroundHandler.execute(() -> {
                mAuth.signOut();
                runOnUiThread(() -> {
                    setBusy(false);
                    rebuildUi();
                });
            });
        });
        dangerRow.addView(btnSignOut, half);

        Button btnDelete = new Button(this);
        btnDelete.setText(R.string.cloud_delete_account);
        btnDelete.setTextColor(0xFFE53935);
        btnDelete.setOnClickListener(v -> confirmDeleteAccount());
        dangerRow.addView(btnDelete, half);
        mRoot.addView(dangerRow, lpMatchWrap(dp(4), dp(8)));
    }

    private void buildOfflineBackupSection() {
        addSectionTitle(getString(R.string.cloud_local_backup_section));

        Button btnExportHtml = new Button(this);
        btnExportHtml.setText(R.string.bookmarks_export_html);
        btnExportHtml.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/html");
            intent.putExtra(Intent.EXTRA_TITLE, "bookmarks.html");
            startActivityForResult(intent, REQ_EXPORT_HTML);
        });
        mRoot.addView(btnExportHtml, lpMatchWrap(0, dp(6)));

        Button btnExportJson = new Button(this);
        btnExportJson.setText(R.string.bookmarks_export_json);
        btnExportJson.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "bookmarks.json");
            startActivityForResult(intent, REQ_EXPORT_JSON);
        });
        mRoot.addView(btnExportJson, lpMatchWrap(0, dp(6)));

        Button btnImport = new Button(this);
        btnImport.setText(R.string.bookmarks_import);
        btnImport.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "text/html", "application/json", "text/plain" });
            startActivityForResult(intent, REQ_IMPORT_BOOKMARKS);
        });
        mRoot.addView(btnImport, lpMatchWrap(0, dp(6)));
    }

    private CheckBox makeSyncCheckbox(String label, String prefKey, boolean checked) {
        CheckBox cb = new CheckBox(this);
        cb.setText(label);
        cb.setChecked(checked);
        cb.setOnCheckedChangeListener((btn, isChecked) -> mSync.setCategoryEnabled(prefKey, isChecked));
        return cb;
    }

    private void showEditDisplayNameDialog() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(mAuth.getStore().getDisplayName());
        input.setHint(R.string.cloud_display_name_hint);

        new AlertDialog.Builder(this)
                .setTitle(R.string.cloud_edit_profile)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String valid = AccountValidation.validateDisplayName(input.getText().toString());
                    if (valid == null) {
                        Toast.makeText(this, R.string.cloud_display_name_invalid, Toast.LENGTH_LONG).show();
                        return;
                    }
                    setBusy(true);
                    BackgroundHandler.execute(() -> {
                        SupabaseAuthClient.AuthResult res = mAuth.updateProfile(
                                valid, mAuth.getStore().getAvatarUrl(), mAuth.getStore().getAvatarPreset());
                        runOnUiThread(() -> {
                            setBusy(false);
                            Toast.makeText(this,
                                    res.ok ? getString(R.string.cloud_profile_updated) : formatAuthError(res.errorMessage),
                                    Toast.LENGTH_SHORT).show();
                            rebuildUi();
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showAvatarDialog() {
        String[] options = new String[] {
                getString(R.string.cloud_avatar_upload_photo),
                getString(R.string.cloud_avatar_preset_initials),
                "Holo Blue",
                "Emerald",
                "Amber",
                "Crimson",
                "Slate"
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.cloud_change_avatar)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        pick.addCategory(Intent.CATEGORY_OPENABLE);
                        pick.setType("image/*");
                        startActivityForResult(pick, REQ_PICK_AVATAR);
                    } else {
                        String preset = AvatarManager.PRESET_IDS[which - 1];
                        setBusy(true);
                        BackgroundHandler.execute(() -> {
                            AvatarManager.clearLocalCache(this);
                            SupabaseAuthClient.AuthResult res = mAuth.updateProfile(
                                    mAuth.getStore().getDisplayName(), null, preset);
                            runOnUiThread(() -> {
                                setBusy(false);
                                Toast.makeText(this,
                                        res.ok ? getString(R.string.cloud_profile_updated) : formatAuthError(res.errorMessage),
                                        Toast.LENGTH_SHORT).show();
                                rebuildUi();
                            });
                        });
                    }
                })
                .show();
    }

    private void confirmDeleteAccount() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.cloud_delete_account)
                .setMessage(R.string.cloud_delete_account_confirm)
                .setPositiveButton(R.string.cloud_delete_account, (d, w) -> {
                    setBusy(true);
                    BackgroundHandler.execute(() -> {
                        SupabaseAuthClient.AuthResult res = mAuth.deleteAccount();
                        runOnUiThread(() -> {
                            setBusy(false);
                            Toast.makeText(this,
                                    res.ok ? getString(R.string.cloud_account_deleted) : formatAuthError(res.errorMessage),
                                    Toast.LENGTH_LONG).show();
                            rebuildUi();
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();

        if (requestCode == REQ_PICK_AVATAR) {
            setBusy(true);
            BackgroundHandler.execute(() -> {
                try {
                    byte[] webp = AvatarManager.compressUriToWebp(this, uri);
                    String publicUrl = AvatarManager.uploadAvatar(this, mAuth, webp);
                    SupabaseAuthClient.AuthResult res = mAuth.updateProfile(
                            mAuth.getStore().getDisplayName(), publicUrl, mAuth.getStore().getAvatarPreset());
                    runOnUiThread(() -> {
                        setBusy(false);
                        Toast.makeText(this,
                                res.ok ? getString(R.string.cloud_profile_updated) : formatAuthError(res.errorMessage),
                                Toast.LENGTH_SHORT).show();
                        rebuildUi();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        setBusy(false);
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            });
        } else if (requestCode == REQ_EXPORT_HTML) {
            BackgroundHandler.execute(() -> {
                try {
                    int n = BookmarkImportExport.exportToHtml(this, uri);
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.bookmarks_exported_count, n), Toast.LENGTH_SHORT).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show());
                }
            });
        } else if (requestCode == REQ_EXPORT_JSON) {
            BackgroundHandler.execute(() -> {
                try {
                    int n = BookmarkImportExport.exportToJson(this, uri);
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.bookmarks_exported_count, n), Toast.LENGTH_SHORT).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show());
                }
            });
        } else if (requestCode == REQ_IMPORT_BOOKMARKS) {
            BackgroundHandler.execute(() -> {
                try {
                    int n = BookmarkImportExport.importFromUri(this, uri);
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.bookmarks_imported_count, n), Toast.LENGTH_SHORT).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show());
                }
            });
        }
    }

    private void handleAuthResult(SupabaseAuthClient.AuthResult res) {
        setBusy(false);
        if (res.ok) {
            Toast.makeText(this, R.string.cloud_signed_in_ok, Toast.LENGTH_SHORT).show();
            rebuildUi();
            // Trigger initial background sync
            mSync.scheduleFlush();
        } else {
            Toast.makeText(this, formatAuthError(res.errorMessage), Toast.LENGTH_LONG).show();
        }
    }

    private String formatAuthError(String code) {
        if ("UNDERAGE".equals(code)) return getString(R.string.cloud_age_gate_blocked);
        if ("INVALID_DISPLAY_NAME".equals(code)) return getString(R.string.cloud_display_name_invalid);
        if ("INVALID_CREDENTIALS".equals(code)) return getString(R.string.cloud_invalid_credentials);
        if ("NOT_CONFIGURED".equals(code)) return getString(R.string.cloud_not_configured_notice);
        return code != null ? code : getString(R.string.cloud_generic_error);
    }

    private void setBusy(boolean busy) {
        mBusy = busy;
        mRoot.setAlpha(busy ? 0.55f : 1.0f);
    }

    private void addSectionTitle(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(0xFF33B5E5);
        mRoot.addView(tv, lpMatchWrap(dp(6), dp(6)));
    }

    private void addDivider() {
        View v = new View(this);
        v.setBackgroundColor(ThemeHelper.getPalette(this).isLight ? 0x22000000 : 0x22FFFFFF);
        mRoot.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private LinearLayout.LayoutParams lpMatchWrap(int topPx, int bottomPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topPx;
        lp.bottomMargin = bottomPx;
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
