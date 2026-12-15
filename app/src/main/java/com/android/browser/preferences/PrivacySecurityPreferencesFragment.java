/*
 * Copyright (C) 2010 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License
 */

package com.android.browser.preferences;

import com.android.browser.AdBlocker;
import com.android.browser.BrowserSettings;
import com.android.browser.PreferenceKeys;
import com.android.browser.R;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.widget.EditText;
import android.widget.Toast;

public class PrivacySecurityPreferencesFragment extends PreferenceFragment
        implements Preference.OnPreferenceChangeListener, Preference.OnPreferenceClickListener {

    private static final int REQUEST_PICK_ADBLOCK_FILE = 401;

    private ListPreference mAdBlockSource;
    private Preference mAdBlockUpdate;
    private Preference mAdBlockStats;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Load the preferences from an XML resource
        addPreferencesFromResource(R.xml.privacy_security_preferences);

        Preference e = findPreference(PreferenceKeys.PREF_PRIVACY_CLEAR_HISTORY);
        e.setOnPreferenceChangeListener(this);

        Preference adBlockToggle = findPreference(PreferenceKeys.PREF_ADBLOCK_ENABLED);
        if (adBlockToggle != null) {
            adBlockToggle.setOnPreferenceChangeListener(this);
        }

        mAdBlockSource = (ListPreference) findPreference(PreferenceKeys.PREF_ADBLOCK_SOURCE);
        if (mAdBlockSource != null) {
            mAdBlockSource.setOnPreferenceChangeListener(this);
            updateSourceSummary();
        }

        mAdBlockUpdate = findPreference(PreferenceKeys.PREF_ADBLOCK_UPDATE);
        if (mAdBlockUpdate != null) {
            mAdBlockUpdate.setOnPreferenceClickListener(this);
            updateCountSummary();
        }

        mAdBlockStats = findPreference("adblock_stats");
        if (mAdBlockStats != null) {
            mAdBlockStats.setOnPreferenceClickListener(this);
            updateStatsSummary();
        }

        Preference viewCookies = findPreference("privacy_view_cookies");
        if (viewCookies != null) {
            viewCookies.setOnPreferenceClickListener(this);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        updateSourceSummary();
        updateCountSummary();
        updateStatsSummary();
    }

    private void updateSourceSummary() {
        if (mAdBlockSource == null) return;
        String val = mAdBlockSource.getValue();
        if (AdBlocker.SOURCE_CUSTOM_URL.equals(val)) {
            String customUrl = BrowserSettings.getInstance().getAdBlockCustomUrl();
            mAdBlockSource.setSummary(customUrl != null && !customUrl.isEmpty()
                    ? customUrl : mAdBlockSource.getEntry());
        } else {
            mAdBlockSource.setSummary(mAdBlockSource.getEntry());
        }
    }

    private void updateCountSummary() {
        if (mAdBlockUpdate == null || !isAdded()) return;
        mAdBlockUpdate.setSummary(getString(R.string.pref_adblock_loaded_count, AdBlocker.getLoadedCount()));
    }

    private void updateStatsSummary() {
        if (mAdBlockStats == null || !isAdded() || getActivity() == null) return;
        int today = AdBlocker.getBlockedTodayCount(getActivity());
        int week = AdBlocker.getBlockedWeekCount(getActivity());
        mAdBlockStats.setSummary(getString(R.string.pref_adblock_stats_summary, today, week));
    }

    @Override
    public boolean onPreferenceChange(Preference pref, Object objValue) {
        if (pref.getKey().equals(PreferenceKeys.PREF_PRIVACY_CLEAR_HISTORY)
                && ((Boolean) objValue).booleanValue() == true) {
            getActivity().setResult(Activity.RESULT_OK, (new Intent()).putExtra(Intent.EXTRA_TEXT,
                    pref.getKey()));
            return true;
        }
        if (pref.getKey().equals(PreferenceKeys.PREF_ADBLOCK_ENABLED)) {
            boolean enabled = ((Boolean) objValue).booleanValue();
            AdBlocker.setEnabled(enabled);
            BrowserSettings.getInstance().clearCache();
            return true;
        }
        if (pref.getKey().equals(PreferenceKeys.PREF_ADBLOCK_SOURCE)) {
            String selected = (String) objValue;
            if (AdBlocker.SOURCE_BUILTIN.equals(selected)) {
                mAdBlockSource.setValue(selected);
                updateSourceSummary();
                AdBlocker.loadBuiltinAsync(getActivity(), makeCallback());
            } else if (AdBlocker.SOURCE_ADGUARD_MOBILE.equals(selected)) {
                mAdBlockSource.setValue(selected);
                updateSourceSummary();
                startDownload(AdBlocker.URL_ADGUARD_MOBILE);
            } else if (AdBlocker.SOURCE_EASYLIST.equals(selected)) {
                mAdBlockSource.setValue(selected);
                updateSourceSummary();
                startDownload(AdBlocker.URL_EASYLIST);
            } else if (AdBlocker.SOURCE_PETER_LOWE.equals(selected)) {
                mAdBlockSource.setValue(selected);
                updateSourceSummary();
                startDownload(AdBlocker.URL_PETER_LOWE);
            } else if (AdBlocker.SOURCE_STEVENBLACK.equals(selected)) {
                mAdBlockSource.setValue(selected);
                updateSourceSummary();
                startDownload(AdBlocker.URL_STEVENBLACK);
            } else if (AdBlocker.SOURCE_CUSTOM_URL.equals(selected)) {
                showCustomUrlDialog();
            } else if (AdBlocker.SOURCE_LOCAL_FILE.equals(selected)) {
                launchFilePicker();
            }
            return false;
        }
        return false;
    }

    @Override
    public boolean onPreferenceClick(Preference preference) {
        if (PreferenceKeys.PREF_ADBLOCK_UPDATE.equals(preference.getKey())) {
            String source = BrowserSettings.getInstance().getAdBlockSource();
            if (AdBlocker.SOURCE_BUILTIN.equals(source)) {
                AdBlocker.loadBuiltinAsync(getActivity(), makeCallback());
            } else if (AdBlocker.SOURCE_ADGUARD_MOBILE.equals(source)) {
                startDownload(AdBlocker.URL_ADGUARD_MOBILE);
            } else if (AdBlocker.SOURCE_EASYLIST.equals(source)) {
                startDownload(AdBlocker.URL_EASYLIST);
            } else if (AdBlocker.SOURCE_PETER_LOWE.equals(source)) {
                startDownload(AdBlocker.URL_PETER_LOWE);
            } else if (AdBlocker.SOURCE_STEVENBLACK.equals(source)) {
                startDownload(AdBlocker.URL_STEVENBLACK);
            } else if (AdBlocker.SOURCE_CUSTOM_URL.equals(source)) {
                String url = BrowserSettings.getInstance().getAdBlockCustomUrl();
                if (url != null && !url.isEmpty()) {
                    startDownload(url);
                } else {
                    showCustomUrlDialog();
                }
            } else if (AdBlocker.SOURCE_LOCAL_FILE.equals(source)) {
                launchFilePicker();
            }
            return true;
        }
        if ("adblock_stats".equals(preference.getKey())) {
            showBlockedStatsDialog();
            return true;
        }
        if ("privacy_view_cookies".equals(preference.getKey())) {
            Activity act = getActivity();
            if (act != null) {
                String currentPage = act.getIntent() != null
                        ? act.getIntent().getStringExtra(com.android.browser.BrowserPreferencesPage.CURRENT_PAGE)
                        : null;
                com.android.browser.CookieManagerHelper.showCookiesDialog(act, currentPage);
            }
            return true;
        }
        return false;
    }

    private void showBlockedStatsDialog() {
        final Activity act = getActivity();
        if (act == null || !isAdded()) return;
        int today = AdBlocker.getBlockedTodayCount(act);
        int week = AdBlocker.getBlockedWeekCount(act);
        final java.util.List<AdBlocker.BlockedEntry> recent = AdBlocker.getRecentBlocked(act);

        AlertDialog.Builder builder = new AlertDialog.Builder(act)
                .setTitle(getString(R.string.pref_adblock_stats_summary, today, week))
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.pref_adblock_stats_clear, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        AdBlocker.clearStats(act);
                        updateStatsSummary();
                    }
                });

        if (recent.isEmpty()) {
            builder.setMessage(R.string.pref_adblock_stats_empty);
        } else {
            String[] items = new String[recent.size()];
            for (int i = 0; i < recent.size(); i++) {
                AdBlocker.BlockedEntry entry = recent.get(i);
                items[i] = entry.host + " — " + entry.count;
            }
            builder.setItems(items, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    AdBlocker.BlockedEntry entry = recent.get(which);
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            act.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("blocked_host", entry.host));
                        Toast.makeText(act, R.string.vault_copied_toast, Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }
        builder.show();
    }

    private void startDownload(String url) {
        if (!isAdded()) return;
        if (mAdBlockUpdate != null) {
            mAdBlockUpdate.setSummary(R.string.pref_adblock_downloading);
        }
        Toast.makeText(getActivity(), R.string.pref_adblock_downloading, Toast.LENGTH_SHORT).show();
        AdBlocker.downloadList(getActivity(), url, makeCallback());
    }

    private void showCustomUrlDialog() {
        if (!isAdded()) return;
        final EditText input = new EditText(getActivity());
        input.setSingleLine(true);
        input.setHint("https://example.com/hosts.txt");
        String current = BrowserSettings.getInstance().getAdBlockCustomUrl();
        if (current != null && !current.isEmpty()) {
            input.setText(current);
            input.setSelection(current.length());
        }
        new AlertDialog.Builder(getActivity())
                .setTitle(R.string.pref_adblock_custom_url_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String url = input.getText().toString().trim();
                        if (!url.isEmpty()) {
                            BrowserSettings.getInstance().setAdBlockCustomUrl(url);
                            if (mAdBlockSource != null) {
                                mAdBlockSource.setValue(AdBlocker.SOURCE_CUSTOM_URL);
                                updateSourceSummary();
                            }
                            startDownload(url);
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void launchFilePicker() {
        if (!isAdded()) return;
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQUEST_PICK_ADBLOCK_FILE);
        } catch (Exception e) {
            Toast.makeText(getActivity(), R.string.pref_adblock_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_PICK_ADBLOCK_FILE && resultCode == Activity.RESULT_OK
                && data != null && data.getData() != null) {
            Uri uri = data.getData();
            if (mAdBlockSource != null) {
                mAdBlockSource.setValue(AdBlocker.SOURCE_LOCAL_FILE);
                updateSourceSummary();
            }
            if (mAdBlockUpdate != null) {
                mAdBlockUpdate.setSummary(R.string.pref_adblock_downloading);
            }
            AdBlocker.importFromUri(getActivity(), uri, makeCallback());
        }
    }

    private AdBlocker.Callback makeCallback() {
        return new AdBlocker.Callback() {
            @Override
            public void onComplete(boolean success, int count, String errorMessage) {
                if (!isAdded() || getActivity() == null) return;
                updateCountSummary();
                if (success) {
                    BrowserSettings.getInstance().clearCache();
                    Toast.makeText(getActivity(),
                            getString(R.string.pref_adblock_loaded_count, count),
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(getActivity(),
                            getString(R.string.pref_adblock_failed)
                                    + (errorMessage != null ? " (" + errorMessage + ")" : ""),
                            Toast.LENGTH_LONG).show();
                }
            }
        };
    }
}
