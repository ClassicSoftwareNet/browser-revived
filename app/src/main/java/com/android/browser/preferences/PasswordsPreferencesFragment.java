package com.android.browser.preferences;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.preference.CheckBoxPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.android.browser.BackgroundHandler;
import com.android.browser.BrowserSettings;
import com.android.browser.PreferenceKeys;
import com.android.browser.R;
import com.android.browser.cloud.PasswordVaultStore;

import java.util.List;

/**
 * Dedicated Settings tab for Saved Passwords & Encrypted Password Vault management.
 */
public class PasswordsPreferencesFragment extends PreferenceFragment {

    private boolean mBusy;
    private ProgressDialog mProgressDialog;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        rebuildPreferences();
    }

    @Override
    public void onResume() {
        super.onResume();
        rebuildPreferences();
    }

    @Override
    public void onDestroy() {
        dismissProgress();
        super.onDestroy();
    }

    private void showProgress(int msgRes) {
        Activity act = getActivity();
        if (act == null || act.isFinishing()) return;
        dismissProgress();
        mProgressDialog = new ProgressDialog(act);
        mProgressDialog.setMessage(getString(msgRes));
        mProgressDialog.setIndeterminate(true);
        mProgressDialog.setCancelable(false);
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

    private LinearLayout makeDialogContainer(Activity act) {
        float d = act.getResources().getDisplayMetrics().density;
        int pad = (int) (18 * d);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, (int) (10 * d), pad, (int) (6 * d));
        return box;
    }

    private void rebuildPreferences() {
        final Activity act = getActivity();
        if (act == null || !isAdded()) return;

        PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(act);
        setPreferenceScreen(screen);

        // 1. General toggle
        CheckBoxPreference rememberPref = new CheckBoxPreference(act);
        rememberPref.setKey(PreferenceKeys.PREF_REMEMBER_PASSWORDS);
        rememberPref.setTitle(R.string.pref_security_remember_passwords);
        rememberPref.setSummary(R.string.pref_security_remember_passwords_summary);
        rememberPref.setDefaultValue(true);
        rememberPref.setChecked(BrowserSettings.getInstance().rememberPasswords());
        screen.addPreference(rememberPref);

        // 2. Saved passwords list
        final PasswordVaultStore vault = PasswordVaultStore.getInstance(act);
        if (!vault.isVaultUnlocked() && !vault.hasEncryptedEntries()) {
            vault.ensureLocalUnlocked();
        }

        PreferenceCategory savedCat = new PreferenceCategory(act);
        savedCat.setTitle(R.string.vault_manage_passwords);
        screen.addPreference(savedCat);

        if (vault.isVaultUnlocked()) {
            Preference addPref = new Preference(act);
            addPref.setTitle(R.string.vault_add_password);
            addPref.setSummary(R.string.vault_add_password_summary);
            addPref.setOnPreferenceClickListener(p -> {
                showAddPasswordDialog();
                return true;
            });
            savedCat.addPreference(addPref);

            List<PasswordVaultStore.Credential> creds = vault.getAllCredentials();
            if (creds.isEmpty()) {
                Preference empty = new Preference(act);
                empty.setTitle(R.string.vault_empty_list);
                empty.setEnabled(false);
                savedCat.addPreference(empty);
            } else {
                for (final PasswordVaultStore.Credential c : creds) {
                    Preference item = new Preference(act);
                    item.setTitle(c.origin.replace("https://", ""));
                    item.setSummary(c.username.isEmpty() ? "••••••••" : c.username);
                    item.setOnPreferenceClickListener(p -> {
                        showCredentialActionsDialog(c);
                        return true;
                    });
                    savedCat.addPreference(item);
                }
            }
        } else {
            Preference unlockPref = new Preference(act);
            unlockPref.setTitle(R.string.vault_unlock_title);
            unlockPref.setSummary(R.string.vault_locked_summary);
            unlockPref.setOnPreferenceClickListener(p -> {
                showUnlockDialog();
                return true;
            });
            savedCat.addPreference(unlockPref);
        }

        // 3. Vault security options
        PreferenceCategory secCat = new PreferenceCategory(act);
        secCat.setTitle(R.string.vault_section_title);
        screen.addPreference(secCat);

        Preference customMasterPref = new Preference(act);
        customMasterPref.setTitle(R.string.vault_set_custom_master);
        customMasterPref.setSummary(vault.isCustomMasterMode()
                ? R.string.vault_custom_master_enabled_summary
                : R.string.vault_custom_master_optional_summary);
        customMasterPref.setOnPreferenceClickListener(p -> {
            showSetCustomMasterDialog();
            return true;
        });
        secCat.addPreference(customMasterPref);

        String recKey = vault.getRecoveryKey();
        if (recKey != null && !recKey.isEmpty()) {
            Preference recPref = new Preference(act);
            recPref.setTitle(R.string.vault_recovery_key_title);
            recPref.setSummary(R.string.vault_recovery_key_summary);
            recPref.setOnPreferenceClickListener(p -> {
                showRecoveryKeyDialog(recKey);
                return true;
            });
            secCat.addPreference(recPref);
        }
    }

    private void showUnlockDialog() {
        final Activity act = getActivity();
        if (act == null) return;
        final PasswordVaultStore vault = PasswordVaultStore.getInstance(act);

        LinearLayout form = makeDialogContainer(act);
        final EditText input = new EditText(act);
        input.setHint(R.string.vault_unlock_or_recovery_hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setSingleLine(true);
        form.addView(input);

        new AlertDialog.Builder(act)
                .setTitle(R.string.vault_unlock_title)
                .setMessage(R.string.vault_unlock_or_recovery_message)
                .setView(form)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    if (mBusy) return;
                    char[] pass = input.getText().toString().toCharArray();
                    if (pass.length < 4) {
                        Toast.makeText(act, R.string.vault_passphrase_too_short, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    mBusy = true;
                    showProgress(R.string.cloud_progress_saving);
                    BackgroundHandler.execute(() -> {
                        boolean ok = vault.unlockOrInitialize(pass);
                        act.runOnUiThread(() -> {
                            mBusy = false;
                            dismissProgress();
                            if (!isAdded()) return;
                            if (ok) {
                                rebuildPreferences();
                            } else {
                                Toast.makeText(act, R.string.vault_wrong_passphrase, Toast.LENGTH_LONG).show();
                            }
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showSetCustomMasterDialog() {
        final Activity act = getActivity();
        if (act == null) return;
        final PasswordVaultStore vault = PasswordVaultStore.getInstance(act);
        if (!vault.isVaultUnlocked() && !vault.ensureLocalUnlocked()) {
            showUnlockDialog();
            return;
        }

        LinearLayout form = makeDialogContainer(act);
        final EditText input = new EditText(act);
        input.setHint(R.string.vault_master_passphrase_hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setSingleLine(true);
        form.addView(input);

        new AlertDialog.Builder(act)
                .setTitle(R.string.vault_set_custom_master)
                .setMessage(R.string.vault_create_master_message)
                .setView(form)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    if (mBusy) return;
                    char[] pass = input.getText().toString().toCharArray();
                    if (pass.length < 4) {
                        Toast.makeText(act, R.string.vault_passphrase_too_short, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    mBusy = true;
                    showProgress(R.string.cloud_progress_saving);
                    BackgroundHandler.execute(() -> {
                        boolean ok = vault.setCustomMasterPassphrase(pass);
                        act.runOnUiThread(() -> {
                            mBusy = false;
                            dismissProgress();
                            if (!isAdded()) return;
                            Toast.makeText(act,
                                    ok ? R.string.vault_custom_master_saved : R.string.cloud_generic_error,
                                    Toast.LENGTH_SHORT).show();
                            rebuildPreferences();
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showRecoveryKeyDialog(final String recKey) {
        final Activity act = getActivity();
        if (act == null) return;
        new AlertDialog.Builder(act)
                .setTitle(R.string.vault_recovery_key_title)
                .setMessage(getString(R.string.vault_recovery_key_dialog_msg, recKey))
                .setPositiveButton(R.string.vault_copy_recovery_key, (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("recovery_key", recKey));
                        Toast.makeText(act, R.string.vault_copied_toast, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.ok, null)
                .show();
    }

    private void showAddPasswordDialog() {
        final Activity act = getActivity();
        if (act == null) return;

        LinearLayout form = makeDialogContainer(act);
        final EditText etSite = new EditText(act);
        etSite.setHint("https://example.com");
        etSite.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        etSite.setSingleLine(true);
        form.addView(etSite);

        final EditText etUser = new EditText(act);
        etUser.setHint(R.string.cloud_email_hint);
        etUser.setSingleLine(true);
        form.addView(etUser);

        final EditText etPass = new EditText(act);
        etPass.setHint(R.string.cloud_password_hint);
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setSingleLine(true);
        form.addView(etPass);

        new AlertDialog.Builder(act)
                .setTitle(R.string.vault_add_password)
                .setView(form)
                .setPositiveButton(R.string.vault_save_button, (d, w) -> {
                    String site = etSite.getText().toString().trim();
                    if (!site.startsWith("https://") && !site.startsWith("http://")) {
                        site = "https://" + site;
                    }
                    final String finalSite = site;
                    final String user = etUser.getText().toString().trim();
                    final String pass = etPass.getText().toString();
                    if (PasswordVaultStore.normalizeOrigin(finalSite) == null || pass.isEmpty()) {
                        Toast.makeText(act, R.string.cloud_generic_error, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    BackgroundHandler.execute(() -> {
                        boolean ok = PasswordVaultStore.getInstance(act).saveCredential(finalSite, user, pass);
                        act.runOnUiThread(() -> {
                            if (!isAdded()) return;
                            Toast.makeText(act,
                                    ok ? R.string.vault_saved_toast : R.string.cloud_generic_error,
                                    Toast.LENGTH_SHORT).show();
                            rebuildPreferences();
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCredentialActionsDialog(final PasswordVaultStore.Credential cred) {
        final Activity act = getActivity();
        if (act == null) return;
        String[] actions = new String[] {
                getString(R.string.vault_copy_username),
                getString(R.string.vault_copy_password),
                getString(R.string.vault_delete_entry)
        };
        new AlertDialog.Builder(act)
                .setTitle(cred.origin.replace("https://", ""))
                .setItems(actions, (d, which) -> {
                    ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (which == 0 && cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("username", cred.username));
                        Toast.makeText(act, R.string.vault_copied_toast, Toast.LENGTH_SHORT).show();
                    } else if (which == 1 && cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("password", cred.password));
                        Toast.makeText(act, R.string.vault_copied_toast, Toast.LENGTH_SHORT).show();
                    } else if (which == 2) {
                        PasswordVaultStore.getInstance(act).deleteCredential(cred.id);
                        Toast.makeText(act, R.string.vault_deleted_toast, Toast.LENGTH_SHORT).show();
                        rebuildPreferences();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
