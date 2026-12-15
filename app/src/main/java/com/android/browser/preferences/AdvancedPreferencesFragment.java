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

import com.android.browser.BrowserActivity;
import com.android.browser.PreferenceKeys;
import com.android.browser.R;

import android.content.Intent;
import android.content.res.Resources;
import android.os.Bundle;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.util.Log;
import android.webkit.GeolocationPermissions;
import android.webkit.ValueCallback;
import android.webkit.WebStorage;

import java.util.Map;
import java.util.Set;

public class AdvancedPreferencesFragment extends PreferenceFragment
        implements Preference.OnPreferenceChangeListener {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Load the XML preferences file
        addPreferencesFromResource(R.xml.advanced_preferences);

        PreferenceScreen websiteSettings = (PreferenceScreen) findPreference(
                PreferenceKeys.PREF_WEBSITE_SETTINGS);
        websiteSettings.setFragment(WebsiteSettingsFragment.class.getName());

        Preference e = findPreference(PreferenceKeys.PREF_DEFAULT_ZOOM);
        e.setOnPreferenceChangeListener(this);
        e.setSummary(getVisualDefaultZoomName(
                getPreferenceScreen().getSharedPreferences()
                .getString(PreferenceKeys.PREF_DEFAULT_ZOOM, null)) );

        e = findPreference(PreferenceKeys.PREF_DEFAULT_TEXT_ENCODING);
        e.setOnPreferenceChangeListener(this);

        e = findPreference(PreferenceKeys.PREF_RESET_DEFAULT_PREFERENCES);
        e.setOnPreferenceChangeListener(this);

        e = findPreference(PreferenceKeys.PREF_SEARCH_ENGINE);
        e.setOnPreferenceChangeListener(this);
        updateSearchEngineSummary((ListPreference) e);

        e = findPreference(PreferenceKeys.PREF_PLUGIN_STATE);
        e.setOnPreferenceChangeListener(this);
        updateListPreferenceSummary((ListPreference) e);

        e = findPreference(PreferenceKeys.PREF_USER_AGENT);
        if (e instanceof ListPreference) {
            e.setOnPreferenceChangeListener(this);
            updateUserAgentSummary((ListPreference) e);
        }
    }

    void updateListPreferenceSummary(ListPreference e) {
        e.setSummary(e.getEntry());
    }

    void updateSearchEngineSummary(ListPreference lp) {
        if (com.android.browser.search.SearchEngineInfo.CUSTOM_NAME.equals(lp.getValue())) {
            com.android.browser.BrowserSettings s = com.android.browser.BrowserSettings.getInstance();
            String label = s.getCustomSearchName();
            String url = s.getCustomSearchUrl();
            if (label != null && !label.isEmpty()) {
                lp.setSummary(label);
            } else if (url != null && !url.isEmpty()) {
                lp.setSummary(url);
            } else {
                lp.setSummary(lp.getEntry());
            }
        } else {
            lp.setSummary(lp.getEntry());
        }
    }

    private void showCustomSearchEngineDialog(final ListPreference lp) {
        final android.content.Context ctx = getActivity();
        com.android.browser.BrowserSettings s = com.android.browser.BrowserSettings.getInstance();
        int pad = (int) (16 * ctx.getResources().getDisplayMetrics().density);
        android.widget.LinearLayout layout = new android.widget.LinearLayout(ctx);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        layout.setPadding(pad, pad, pad, pad);

        final android.widget.EditText nameInput = new android.widget.EditText(ctx);
        nameInput.setSingleLine(true);
        nameInput.setHint(R.string.pref_custom_search_name_hint);
        nameInput.setText(s.getCustomSearchName());
        layout.addView(nameInput);

        final android.widget.EditText urlInput = new android.widget.EditText(ctx);
        urlInput.setSingleLine(true);
        urlInput.setHint("https://example.com/search?q=%s");
        urlInput.setText(s.getCustomSearchUrl());
        layout.addView(urlInput);

        final android.widget.EditText suggestInput = new android.widget.EditText(ctx);
        suggestInput.setSingleLine(true);
        suggestInput.setHint(R.string.pref_custom_search_suggest_hint);
        suggestInput.setText(s.getCustomSearchSuggestUrl());
        layout.addView(suggestInput);

        new android.app.AlertDialog.Builder(ctx)
                .setTitle(R.string.pref_custom_search_dialog_title)
                .setView(layout)
                .setPositiveButton(android.R.string.ok, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String url = urlInput.getText().toString().trim();
                        if (!url.isEmpty()) {
                            String name = nameInput.getText().toString().trim();
                            String suggest = suggestInput.getText().toString().trim();
                            com.android.browser.BrowserSettings.getInstance()
                                    .setCustomSearchEngine(name, url, suggest);
                            lp.setValue(com.android.browser.search.SearchEngineInfo.CUSTOM_NAME);
                            updateSearchEngineSummary(lp);
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    void updateUserAgentSummary(ListPreference lp) {
        if ("6".equals(lp.getValue())) {
            String custom = com.android.browser.BrowserSettings.getInstance().getCustomUserAgent();
            lp.setSummary(custom != null && !custom.isEmpty() ? custom : lp.getEntry());
        } else {
            lp.setSummary(lp.getEntry());
        }
    }

    private void showCustomUserAgentDialog(final ListPreference lp) {
        final android.widget.EditText input = new android.widget.EditText(getActivity());
        input.setSingleLine(true);
        String current = com.android.browser.BrowserSettings.getInstance().getCustomUserAgent();
        if (current != null && !current.isEmpty()) {
            input.setText(current);
            input.setSelection(current.length());
        }
        new android.app.AlertDialog.Builder(getActivity())
                .setTitle(R.string.pref_user_agent_custom_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String val = input.getText().toString().trim();
                        com.android.browser.BrowserSettings.getInstance().setCustomUserAgent(val);
                        lp.setValue("6");
                        updateUserAgentSummary(lp);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /*
     * We need to set the PreferenceScreen state in onResume(), as the number of
     * origins with active features (WebStorage, Geolocation etc) could have
     * changed after calling the WebsiteSettingsActivity.
     */
    @Override
    public void onResume() {
        super.onResume();
        final PreferenceScreen websiteSettings = (PreferenceScreen) findPreference(
                PreferenceKeys.PREF_WEBSITE_SETTINGS);
        websiteSettings.setEnabled(false);
        WebStorage.getInstance().getOrigins(new ValueCallback<Map>() {
            @Override
            public void onReceiveValue(Map webStorageOrigins) {
                if ((webStorageOrigins != null) && !webStorageOrigins.isEmpty()) {
                    websiteSettings.setEnabled(true);
                }
            }
        });
        GeolocationPermissions.getInstance().getOrigins(new ValueCallback<Set<String> >() {
            @Override
            public void onReceiveValue(Set<String> geolocationOrigins) {
                if ((geolocationOrigins != null) && !geolocationOrigins.isEmpty()) {
                    websiteSettings.setEnabled(true);
                }
            }
        });
    }

    @Override
    public boolean onPreferenceChange(Preference pref, Object objValue) {
        if (getActivity() == null) {
            // We aren't attached, so don't accept preferences changes from the
            // invisible UI.
            Log.w("PageContentPreferencesFragment", "onPreferenceChange called from detached fragment!");
            return false;
        }

        if (pref.getKey().equals(PreferenceKeys.PREF_DEFAULT_ZOOM)) {
            pref.setSummary(getVisualDefaultZoomName((String) objValue));
            return true;
        } else if (pref.getKey().equals(PreferenceKeys.PREF_DEFAULT_TEXT_ENCODING)) {
            pref.setSummary((String) objValue);
            return true;
        } else if (pref.getKey().equals(PreferenceKeys.PREF_RESET_DEFAULT_PREFERENCES)) {
            Boolean value = (Boolean) objValue;
            if (value.booleanValue() == true) {
                startActivity(new Intent(BrowserActivity.ACTION_RESTART, null,
                        getActivity(), BrowserActivity.class));
                return true;
            }
        } else if (pref.getKey().equals(PreferenceKeys.PREF_USER_AGENT)) {
            ListPreference lp = (ListPreference) pref;
            String val = (String) objValue;
            if ("6".equals(val)) {
                showCustomUserAgentDialog(lp);
                return false;
            }
            lp.setValue(val);
            updateUserAgentSummary(lp);
            return false;
        } else if (pref.getKey().equals(PreferenceKeys.PREF_SEARCH_ENGINE)) {
            ListPreference lp = (ListPreference) pref;
            String val = (String) objValue;
            if (com.android.browser.search.SearchEngineInfo.CUSTOM_NAME.equals(val)) {
                showCustomSearchEngineDialog(lp);
                return false;
            }
            lp.setValue(val);
            updateSearchEngineSummary(lp);
            return false;
        } else if (pref.getKey().equals(PreferenceKeys.PREF_PLUGIN_STATE)) {
            ListPreference lp = (ListPreference) pref;
            lp.setValue((String) objValue);
            updateListPreferenceSummary(lp);
            return false;
        }
        return false;
    }

    private CharSequence getVisualDefaultZoomName(String enumName) {
        Resources res = getActivity().getResources();
        CharSequence[] visualNames = res.getTextArray(R.array.pref_default_zoom_choices);
        CharSequence[] enumNames = res.getTextArray(R.array.pref_default_zoom_values);

        // Sanity check
        if (visualNames.length != enumNames.length) {
            return "";
        }

        int length = enumNames.length;
        for (int i = 0; i < length; i++) {
            if (enumNames[i].equals(enumName)) {
                return visualNames[i];
            }
        }

        return "";
    }
}