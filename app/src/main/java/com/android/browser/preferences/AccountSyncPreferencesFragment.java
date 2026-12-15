package com.android.browser.preferences;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.preference.CheckBoxPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.android.browser.BackgroundHandler;
import com.android.browser.R;
import com.android.browser.cloud.AccountValidation;
import com.android.browser.cloud.AvatarManager;
import com.android.browser.cloud.BookmarkImportExport;
import com.android.browser.cloud.CloudConfig;
import com.android.browser.cloud.CloudSyncManager;
import com.android.browser.cloud.PasswordVaultStore;
import com.android.browser.cloud.SecureAuthStore;
import com.android.browser.cloud.SupabaseAuthClient;

import java.util.Calendar;
import java.util.Date;

/**
 * Native Holo PreferenceFragment for Account, Cloud Sync, Profile Picture,
 * and Offline Bookmark Backup — renders seamlessly inside BrowserPreferencesPage's
 * two-pane tablet layout and phone settings screen.
 */
public class AccountSyncPreferencesFragment extends PreferenceFragment {
    private static final int REQ_PICK_AVATAR = 4101;
    private static final int REQ_EXPORT_HTML = 4102;
    private static final int REQ_EXPORT_JSON = 4103;
    private static final int REQ_IMPORT_BOOKMARKS = 4104;

    private SupabaseAuthClient mAuth;
    private CloudSyncManager mSync;
    private boolean mBusy = false;
    private ProgressDialog mProgressDialog;

    @SuppressWarnings("deprecation")
    private void showProgress(int msgResId) {
        Activity act = getActivity();
        if (act == null || act.isFinishing()) return;
        dismissProgress();
        mProgressDialog = new ProgressDialog(act);
        mProgressDialog.setIndeterminate(true);
        mProgressDialog.setCancelable(false);
        mProgressDialog.setMessage(act.getString(msgResId));
        mProgressDialog.show();
    }

    private void dismissProgress() {
        if (mProgressDialog != null) {
            try {
                if (mProgressDialog.isShowing()) {
                    mProgressDialog.dismiss();
                }
            } catch (Exception ignored) {
            }
            mProgressDialog = null;
        }
    }

    @Override
    public void onDestroy() {
        dismissProgress();
        super.onDestroy();
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Activity act = getActivity();
        mAuth = new SupabaseAuthClient(act);
        mSync = CloudSyncManager.getInstance(act);
        rebuildPreferences();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mAuth != null) {
            rebuildPreferences();
        }
    }

    private void rebuildPreferences() {
        final Activity act = getActivity();
        if (act == null || !isAdded()) return;

        PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(act);

        if (!CloudConfig.isSupabaseConfigured()) {
            Preference notice = new Preference(act);
            notice.setTitle(R.string.pref_account_sync_title);
            notice.setSummary(R.string.cloud_not_configured_notice);
            notice.setEnabled(false);
            screen.addPreference(notice);
        }

        if (mAuth.getStore().isSignedIn()) {
            buildSignedInPreferences(act, screen);
        } else {
            buildSignedOutPreferences(act, screen);
        }

        buildOfflineBackupPreferences(act, screen);
        setPreferenceScreen(screen);
    }

    private void buildSignedOutPreferences(Activity act, PreferenceScreen screen) {
        PreferenceCategory accountCat = new PreferenceCategory(act);
        accountCat.setTitle(R.string.pref_account_sync_title);
        screen.addPreference(accountCat);

        Preference signIn = new Preference(act);
        signIn.setTitle(R.string.cloud_sign_in);
        signIn.setSummary(R.string.cloud_email_hint);
        signIn.setOnPreferenceClickListener(p -> {
            showSignInDialog();
            return true;
        });
        accountCat.addPreference(signIn);

        Preference createAcc = new Preference(act);
        createAcc.setTitle(R.string.cloud_create_account);
        createAcc.setSummary(R.string.cloud_display_name_hint);
        createAcc.setOnPreferenceClickListener(p -> {
            showCreateAccountDialog();
            return true;
        });
        accountCat.addPreference(createAcc);
    }

    private void buildSignedInPreferences(Activity act, PreferenceScreen screen) {
        SecureAuthStore store = mAuth.getStore();
        final String displayName = store.getDisplayName();
        final String email = store.getEmail();
        final String avatarUrl = store.getAvatarUrl();
        final String preset = store.getAvatarPreset();

        // 1. Account & Profile Category
        PreferenceCategory accountCat = new PreferenceCategory(act);
        accountCat.setTitle(R.string.pref_account_sync_title);
        screen.addPreference(accountCat);

        final Preference profilePref = new Preference(act);
        profilePref.setTitle(displayName != null && !displayName.isEmpty() ? displayName : email);
        profilePref.setSummary(email != null ? email : "");
        int iconPx = Math.round(48 * act.getResources().getDisplayMetrics().density);
        Bitmap initialBmp = AvatarManager.renderPresetAvatar(preset, displayName, iconPx);
        profilePref.setIcon(new BitmapDrawable(act.getResources(), initialBmp));
        profilePref.setOnPreferenceClickListener(p -> {
            showAvatarDialog();
            return true;
        });
        accountCat.addPreference(profilePref);

        // Load real cached/remote circular profile picture asynchronously
        BackgroundHandler.execute(() -> {
            Bitmap loaded = AvatarManager.loadOrRenderAvatar(act, avatarUrl, preset, displayName);
            Bitmap circular = AvatarManager.toCircularBitmap(loaded);
            if (circular != null) {
                Bitmap scaled = Bitmap.createScaledBitmap(circular, iconPx, iconPx, true);
                act.runOnUiThread(() -> {
                    if (isAdded()) {
                        profilePref.setIcon(new BitmapDrawable(act.getResources(), scaled));
                    }
                });
            }
        });

        Preference editName = new Preference(act);
        editName.setTitle(R.string.cloud_edit_profile);
        editName.setSummary(displayName != null ? displayName : "");
        editName.setOnPreferenceClickListener(p -> {
            showEditDisplayNameDialog();
            return true;
        });
        accountCat.addPreference(editName);

        Preference changePic = new Preference(act);
        changePic.setTitle(R.string.cloud_change_avatar);
        changePic.setSummary(avatarUrl != null && !avatarUrl.isEmpty()
                ? getString(R.string.cloud_avatar_upload_photo)
                : getString(R.string.cloud_avatar_preset_initials));
        changePic.setOnPreferenceClickListener(p -> {
            showAvatarDialog();
            return true;
        });
        accountCat.addPreference(changePic);

        // 2. Cloud Sync Category
        PreferenceCategory syncCat = new PreferenceCategory(act);
        syncCat.setTitle(R.string.cloud_sync_section);
        screen.addPreference(syncCat);

        Preference syncNow = new Preference(act);
        syncNow.setTitle(R.string.cloud_sync_now);
        long lastSynced = store.getLastSyncedAt();
        if (lastSynced > 0) {
            String formatted = DateFormat.getMediumDateFormat(act).format(new Date(lastSynced))
                    + " " + DateFormat.getTimeFormat(act).format(new Date(lastSynced));
            syncNow.setSummary(getString(R.string.cloud_last_synced, formatted));
        } else {
            syncNow.setSummary(R.string.cloud_never_synced);
        }
        syncNow.setOnPreferenceClickListener(p -> {
            if (mBusy) return true;
            mBusy = true;
            final String oldTheme = com.android.browser.ThemeHelper.getThemePref(act);
            final String oldColor = com.android.browser.ThemeHelper.getCustomColorString(act);
            showProgress(R.string.cloud_progress_syncing);
            BackgroundHandler.execute(() -> {
                CloudSyncManager.SyncResult res = mSync.syncNowBlocking();
                act.runOnUiThread(() -> {
                    mBusy = false;
                    dismissProgress();
                    if (!isAdded()) return;
                    Toast.makeText(act,
                            res.ok ? getString(R.string.cloud_sync_done) : res.message,
                            Toast.LENGTH_SHORT).show();
                    String newTheme = com.android.browser.ThemeHelper.getThemePref(act);
                    String newColor = com.android.browser.ThemeHelper.getCustomColorString(act);
                    if (!oldTheme.equals(newTheme) || !oldColor.equals(newColor)) {
                        act.recreate();
                    } else {
                        rebuildPreferences();
                    }
                });
            });
            return true;
        });
        syncCat.addPreference(syncNow);

        CheckBoxPreference cbBookmarks = new CheckBoxPreference(act);
        cbBookmarks.setKey(CloudSyncManager.PREF_SYNC_BOOKMARKS);
        cbBookmarks.setTitle(R.string.cloud_sync_bookmarks);
        cbBookmarks.setChecked(mSync.isSyncBookmarksEnabled());
        cbBookmarks.setOnPreferenceChangeListener((p, newVal) -> {
            mSync.setCategoryEnabled(CloudSyncManager.PREF_SYNC_BOOKMARKS, (Boolean) newVal);
            return true;
        });
        syncCat.addPreference(cbBookmarks);

        CheckBoxPreference cbHistory = new CheckBoxPreference(act);
        cbHistory.setKey(CloudSyncManager.PREF_SYNC_HISTORY);
        cbHistory.setTitle(R.string.cloud_sync_history);
        cbHistory.setChecked(mSync.isSyncHistoryEnabled());
        cbHistory.setOnPreferenceChangeListener((p, newVal) -> {
            mSync.setCategoryEnabled(CloudSyncManager.PREF_SYNC_HISTORY, (Boolean) newVal);
            return true;
        });
        syncCat.addPreference(cbHistory);

        CheckBoxPreference cbSettings = new CheckBoxPreference(act);
        cbSettings.setKey(CloudSyncManager.PREF_SYNC_SETTINGS);
        cbSettings.setTitle(R.string.cloud_sync_settings);
        cbSettings.setChecked(mSync.isSyncSettingsEnabled());
        cbSettings.setOnPreferenceChangeListener((p, newVal) -> {
            mSync.setCategoryEnabled(CloudSyncManager.PREF_SYNC_SETTINGS, (Boolean) newVal);
            return true;
        });
        syncCat.addPreference(cbSettings);

        CheckBoxPreference cbPasswords = new CheckBoxPreference(act);
        cbPasswords.setKey(CloudSyncManager.PREF_SYNC_PASSWORDS);
        cbPasswords.setTitle(R.string.cloud_sync_passwords);
        cbPasswords.setChecked(mSync.isSyncPasswordsEnabled());
        cbPasswords.setOnPreferenceChangeListener((p, newVal) -> {
            mSync.setCategoryEnabled(CloudSyncManager.PREF_SYNC_PASSWORDS, (Boolean) newVal);
            return true;
        });
        syncCat.addPreference(cbPasswords);

        // Sign Out & Delete Account under Account category (authentic Holo placement)
        Preference signOut = new Preference(act);
        signOut.setTitle(R.string.cloud_sign_out);
        signOut.setOnPreferenceClickListener(p -> {
            confirmSignOut();
            return true;
        });
        accountCat.addPreference(signOut);

        Preference deleteAcc = new Preference(act);
        deleteAcc.setTitle(R.string.cloud_delete_account);
        deleteAcc.setOnPreferenceClickListener(p -> {
            confirmDeleteAccount();
            return true;
        });
        accountCat.addPreference(deleteAcc);
    }

    private void buildOfflineBackupPreferences(Activity act, PreferenceScreen screen) {
        PreferenceCategory backupCat = new PreferenceCategory(act);
        backupCat.setTitle(R.string.cloud_local_backup_section);
        screen.addPreference(backupCat);

        Preference exportHtml = new Preference(act);
        exportHtml.setTitle(R.string.bookmarks_export_html);
        exportHtml.setOnPreferenceClickListener(p -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/html");
            intent.putExtra(Intent.EXTRA_TITLE, "bookmarks.html");
            startActivityForResult(intent, REQ_EXPORT_HTML);
            return true;
        });
        backupCat.addPreference(exportHtml);

        Preference exportJson = new Preference(act);
        exportJson.setTitle(R.string.bookmarks_export_json);
        exportJson.setOnPreferenceClickListener(p -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "bookmarks.json");
            startActivityForResult(intent, REQ_EXPORT_JSON);
            return true;
        });
        backupCat.addPreference(exportJson);

        Preference importBm = new Preference(act);
        importBm.setTitle(R.string.bookmarks_import);
        importBm.setOnPreferenceClickListener(p -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[] { "text/html", "application/json", "text/plain" });
            startActivityForResult(intent, REQ_IMPORT_BOOKMARKS);
            return true;
        });
        backupCat.addPreference(importBm);
    }

    private void showSignInDialog() {
        final Activity act = getActivity();
        if (act == null) return;

        LinearLayout form = makeDialogContainer(act);
        final EditText etEmail = new EditText(act);
        etEmail.setHint(R.string.cloud_email_hint);
        etEmail.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        etEmail.setSingleLine(true);
        form.addView(etEmail);

        final EditText etPassword = new EditText(act);
        etPassword.setHint(R.string.cloud_password_hint);
        etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPassword.setSingleLine(true);
        form.addView(etPassword);

        new AlertDialog.Builder(act)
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
                        act.runOnUiThread(() -> handleAuthResult(res, pass));
                    });
                })
                .setNeutralButton(R.string.cloud_forgot_password, (d, w) -> {
                    String email = etEmail.getText().toString().trim();
                    if (!AccountValidation.isValidEmail(email)) {
                        Toast.makeText(act, R.string.cloud_enter_valid_email, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    mBusy = true;
                    showProgress(R.string.cloud_progress_sending);
                    BackgroundHandler.execute(() -> {
                        SupabaseAuthClient.AuthResult res = mAuth.sendPasswordReset(email);
                        act.runOnUiThread(() -> {
                            mBusy = false;
                            dismissProgress();
                            if (!isAdded()) return;
                            Toast.makeText(act,
                                    res.ok ? getString(R.string.cloud_reset_sent) : formatAuthError(res.errorMessage),
                                    Toast.LENGTH_LONG).show();
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCreateAccountDialog() {
        final Activity act = getActivity();
        if (act == null) return;

        ScrollView scroll = new ScrollView(act);
        LinearLayout form = makeDialogContainer(act);
        scroll.addView(form);

        final EditText etDisplayName = new EditText(act);
        etDisplayName.setHint(R.string.cloud_display_name_hint);
        etDisplayName.setSingleLine(true);
        form.addView(etDisplayName);

        TextView ageLabel = new TextView(act);
        ageLabel.setText(R.string.cloud_birth_date_label);
        ageLabel.setPadding(0, dp(8), 0, dp(4));
        form.addView(ageLabel);

        LinearLayout dobRow = new LinearLayout(act);
        dobRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams third = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

        final Spinner spDay = new Spinner(act);
        String[] days = new String[31];
        for (int i = 0; i < 31; i++) days[i] = String.format("%02d", i + 1);
        spDay.setAdapter(new ArrayAdapter<>(act, android.R.layout.simple_spinner_dropdown_item, days));
        dobRow.addView(spDay, third);

        final Spinner spMonth = new Spinner(act);
        String[] months = new String[12];
        for (int i = 0; i < 12; i++) months[i] = String.format("%02d", i + 1);
        spMonth.setAdapter(new ArrayAdapter<>(act, android.R.layout.simple_spinner_dropdown_item, months));
        dobRow.addView(spMonth, third);

        final Spinner spYear = new Spinner(act);
        int curYear = Calendar.getInstance().get(Calendar.YEAR);
        int yearCount = curYear - 1920 + 1;
        String[] years = new String[yearCount];
        for (int i = 0; i < yearCount; i++) years[i] = String.valueOf(curYear - i);
        spYear.setAdapter(new ArrayAdapter<>(act, android.R.layout.simple_spinner_dropdown_item, years));
        spYear.setSelection(Math.min(20, yearCount - 1));
        dobRow.addView(spYear, third);
        form.addView(dobRow);

        final EditText etEmail = new EditText(act);
        etEmail.setHint(R.string.cloud_email_hint);
        etEmail.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        etEmail.setSingleLine(true);
        form.addView(etEmail);

        final EditText etPassword = new EditText(act);
        etPassword.setHint(R.string.cloud_password_hint);
        etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPassword.setSingleLine(true);
        form.addView(etPassword);

        new AlertDialog.Builder(act)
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
                        Toast.makeText(act, R.string.cloud_age_gate_blocked, Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (AccountValidation.validateDisplayName(name) == null) {
                        Toast.makeText(act, R.string.cloud_display_name_invalid, Toast.LENGTH_LONG).show();
                        return;
                    }
                    mBusy = true;
                    showProgress(R.string.cloud_progress_creating_account);
                    BackgroundHandler.execute(() -> {
                        SupabaseAuthClient.AuthResult res = mAuth.signUp(email, pass, name, year, month, day);
                        act.runOnUiThread(() -> handleAuthResult(res, pass));
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showEditDisplayNameDialog() {
        final Activity act = getActivity();
        if (act == null) return;

        LinearLayout form = makeDialogContainer(act);
        final EditText input = new EditText(act);
        input.setSingleLine(true);
        input.setText(mAuth.getStore().getDisplayName());
        input.setHint(R.string.cloud_display_name_hint);
        form.addView(input);

        new AlertDialog.Builder(act)
                .setTitle(R.string.cloud_edit_profile)
                .setView(form)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String valid = AccountValidation.validateDisplayName(input.getText().toString());
                    if (valid == null) {
                        Toast.makeText(act, R.string.cloud_display_name_invalid, Toast.LENGTH_LONG).show();
                        return;
                    }
                    mBusy = true;
                    showProgress(R.string.cloud_progress_saving);
                    BackgroundHandler.execute(() -> {
                        SupabaseAuthClient.AuthResult res = mAuth.updateProfile(
                                valid, mAuth.getStore().getAvatarUrl(), mAuth.getStore().getAvatarPreset());
                        act.runOnUiThread(() -> {
                            mBusy = false;
                            dismissProgress();
                            if (!isAdded()) return;
                            Toast.makeText(act,
                                    res.ok ? getString(R.string.cloud_profile_updated) : formatAuthError(res.errorMessage),
                                    Toast.LENGTH_SHORT).show();
                            rebuildPreferences();
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showAvatarDialog() {
        final Activity act = getActivity();
        if (act == null) return;

        String[] options = new String[] {
                getString(R.string.cloud_avatar_upload_photo),
                getString(R.string.cloud_avatar_remove)
        };
        new AlertDialog.Builder(act)
                .setTitle(R.string.cloud_change_avatar)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        pick.addCategory(Intent.CATEGORY_OPENABLE);
                        pick.setType("image/*");
                        startActivityForResult(pick, REQ_PICK_AVATAR);
                    } else {
                        mBusy = true;
                        showProgress(R.string.cloud_progress_saving);
                        BackgroundHandler.execute(() -> {
                            AvatarManager.deleteAvatar(act, mAuth);
                            SupabaseAuthClient.AuthResult res = mAuth.updateProfile(
                                    mAuth.getStore().getDisplayName(), null, "initials");
                            act.runOnUiThread(() -> {
                                mBusy = false;
                                dismissProgress();
                                if (!isAdded()) return;
                                Toast.makeText(act,
                                        res.ok ? getString(R.string.cloud_profile_updated) : formatAuthError(res.errorMessage),
                                        Toast.LENGTH_SHORT).show();
                                rebuildPreferences();
                            });
                        });
                    }
                })
                .show();
    }

    private void confirmSignOut() {
        final Activity act = getActivity();
        if (act == null) return;

        final android.widget.CheckBox cbRemovePasswords = new android.widget.CheckBox(act);
        cbRemovePasswords.setText(R.string.cloud_also_remove_local_passwords);
        cbRemovePasswords.setChecked(false);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        box.setPadding(pad, dp(4), pad, dp(8));
        box.addView(cbRemovePasswords);

        new AlertDialog.Builder(act)
                .setTitle(R.string.cloud_sign_out)
                .setMessage(R.string.cloud_sign_out_confirm)
                .setView(box)
                .setPositiveButton(R.string.cloud_sign_out, (d, w) -> {
                    if (mBusy) return;
                    final boolean removeLocalPasswords = cbRemovePasswords.isChecked();
                    mBusy = true;
                    showProgress(R.string.cloud_progress_signing_out);
                    BackgroundHandler.execute(() -> {
                        mAuth.signOut(removeLocalPasswords);
                        act.runOnUiThread(() -> {
                            mBusy = false;
                            dismissProgress();
                            if (!isAdded()) return;
                            rebuildPreferences();
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void confirmDeleteAccount() {
        final Activity act = getActivity();
        if (act == null) return;

        final android.widget.CheckBox cbRemovePasswords = new android.widget.CheckBox(act);
        cbRemovePasswords.setText(R.string.cloud_also_remove_local_passwords);
        cbRemovePasswords.setChecked(false);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        box.setPadding(pad, dp(4), pad, dp(8));
        box.addView(cbRemovePasswords);

        new AlertDialog.Builder(act)
                .setTitle(R.string.cloud_delete_account)
                .setIconAttribute(android.R.attr.alertDialogIcon)
                .setMessage(R.string.cloud_delete_account_confirm)
                .setView(box)
                .setPositiveButton(R.string.cloud_delete_account, (d, w) -> {
                    final boolean removeLocalPasswords = cbRemovePasswords.isChecked();
                    mBusy = true;
                    showProgress(R.string.cloud_progress_deleting);
                    BackgroundHandler.execute(() -> {
                        SupabaseAuthClient.AuthResult res = mAuth.deleteAccount(removeLocalPasswords);
                        act.runOnUiThread(() -> {
                            mBusy = false;
                            dismissProgress();
                            if (!isAdded()) return;
                            Toast.makeText(act,
                                    res.ok ? getString(R.string.cloud_account_deleted) : formatAuthError(res.errorMessage),
                                    Toast.LENGTH_LONG).show();
                            rebuildPreferences();
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        final Activity act = getActivity();
        if (act == null || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();

        if (requestCode == REQ_PICK_AVATAR) {
            mBusy = true;
            showProgress(R.string.cloud_progress_saving);
            BackgroundHandler.execute(() -> {
                try {
                    byte[] webp = AvatarManager.compressUriToWebp(act, uri);
                    String publicUrl = AvatarManager.uploadAvatar(act, mAuth, webp);
                    SupabaseAuthClient.AuthResult res = mAuth.updateProfile(
                            mAuth.getStore().getDisplayName(), publicUrl, mAuth.getStore().getAvatarPreset());
                    act.runOnUiThread(() -> {
                        mBusy = false;
                        dismissProgress();
                        if (!isAdded()) return;
                        Toast.makeText(act,
                                res.ok ? getString(R.string.cloud_profile_updated) : formatAuthError(res.errorMessage),
                                Toast.LENGTH_SHORT).show();
                        rebuildPreferences();
                    });
                } catch (Exception e) {
                    act.runOnUiThread(() -> {
                        mBusy = false;
                        dismissProgress();
                        if (!isAdded()) return;
                        Toast.makeText(act, e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            });
        } else if (requestCode == REQ_EXPORT_HTML) {
            BackgroundHandler.execute(() -> {
                try {
                    int n = BookmarkImportExport.exportToHtml(act, uri);
                    act.runOnUiThread(() -> {
                        if (isAdded()) {
                            Toast.makeText(act, getString(R.string.bookmarks_exported_count, n),
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
                } catch (Exception e) {
                    act.runOnUiThread(() -> {
                        if (isAdded()) Toast.makeText(act, e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            });
        } else if (requestCode == REQ_EXPORT_JSON) {
            BackgroundHandler.execute(() -> {
                try {
                    int n = BookmarkImportExport.exportToJson(act, uri);
                    act.runOnUiThread(() -> {
                        if (isAdded()) {
                            Toast.makeText(act, getString(R.string.bookmarks_exported_count, n),
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
                } catch (Exception e) {
                    act.runOnUiThread(() -> {
                        if (isAdded()) Toast.makeText(act, e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            });
        } else if (requestCode == REQ_IMPORT_BOOKMARKS) {
            BackgroundHandler.execute(() -> {
                try {
                    int n = BookmarkImportExport.importFromUri(act, uri);
                    act.runOnUiThread(() -> {
                        if (isAdded()) {
                            Toast.makeText(act, getString(R.string.bookmarks_imported_count, n),
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
                } catch (Exception e) {
                    act.runOnUiThread(() -> {
                        if (isAdded()) Toast.makeText(act, e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            });
        }
    }

    private void handleAuthResult(SupabaseAuthClient.AuthResult res, final String accountPassword) {
        final Activity act = getActivity();
        mBusy = false;
        dismissProgress();
        if (act == null || !isAdded()) return;
        if (res.ok) {
            Toast.makeText(act, R.string.cloud_signed_in_ok, Toast.LENGTH_SHORT).show();
            rebuildPreferences();
            CloudSyncManager.showChooseSyncDialog(act, mSync, () -> {
                if (!isAdded()) return;
                rebuildPreferences();
                final String oldTheme = com.android.browser.ThemeHelper.getThemePref(act);
                final String oldColor = com.android.browser.ThemeHelper.getCustomColorString(act);
                if (!mSync.isAnySyncEnabled()) {
                    BackgroundHandler.execute(() -> {
                        String uid = mAuth.getStore().getUserId();
                        PasswordVaultStore vault = PasswordVaultStore.getInstance(act);
                        vault.prepareForAccount(uid);
                        if (accountPassword != null && !accountPassword.isEmpty()) {
                            vault.onAccountAuthenticated(uid, accountPassword.toCharArray());
                        }
                    });
                    return;
                }
                mBusy = true;
                showProgress(R.string.cloud_progress_syncing);
                BackgroundHandler.execute(() -> {
                    String uid = mAuth.getStore().getUserId();
                    PasswordVaultStore vault = PasswordVaultStore.getInstance(act);
                    vault.prepareForAccount(uid);
                    CloudSyncManager.SyncResult syncRes = mSync.syncNowBlocking();
                    if (accountPassword != null && !accountPassword.isEmpty()) {
                        vault.onAccountAuthenticated(uid, accountPassword.toCharArray());
                        if (mSync.isSyncPasswordsEnabled()) {
                            mSync.flushDirtyBlocking();
                        }
                    }
                    act.runOnUiThread(() -> {
                        mBusy = false;
                        dismissProgress();
                        if (!isAdded()) return;
                        if (syncRes.ok) {
                            Toast.makeText(act, R.string.cloud_sync_done, Toast.LENGTH_SHORT).show();
                        }
                        String newTheme = com.android.browser.ThemeHelper.getThemePref(act);
                        String newColor = com.android.browser.ThemeHelper.getCustomColorString(act);
                        if (!oldTheme.equals(newTheme) || !oldColor.equals(newColor)) {
                            act.recreate();
                        } else {
                            rebuildPreferences();
                        }
                    });
                });
            });
        } else {
            Toast.makeText(act, formatAuthError(res.errorMessage), Toast.LENGTH_LONG).show();
        }
    }

    private String formatAuthError(String code) {
        if ("UNDERAGE".equals(code)) return getString(R.string.cloud_age_gate_blocked);
        if ("INVALID_DISPLAY_NAME".equals(code)) return getString(R.string.cloud_display_name_invalid);
        if ("INVALID_CREDENTIALS".equals(code)) return getString(R.string.cloud_invalid_credentials);
        if ("NOT_CONFIGURED".equals(code)) return getString(R.string.cloud_not_configured_notice);
        return code != null ? code : getString(R.string.cloud_generic_error);
    }

    private LinearLayout makeDialogContainer(Activity act) {
        LinearLayout layout = new LinearLayout(act);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        layout.setPadding(pad, dp(10), pad, dp(4));
        return layout;
    }

    private int dp(int v) {
        Activity act = getActivity();
        float d = act != null ? act.getResources().getDisplayMetrics().density : 2f;
        return Math.round(v * d);
    }
}
