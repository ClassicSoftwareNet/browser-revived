package com.android.browser.preferences;

import android.os.Bundle;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceFragment;

import com.android.browser.PreferenceKeys;
import com.android.browser.R;

public class BandwidthPreferencesFragment extends PreferenceFragment
        implements Preference.OnPreferenceChangeListener {

    private ListPreference mSearchSuggestions;
    private ListPreference mLoadBgTabs;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        addPreferencesFromResource(R.xml.bandwidth_preferences);

        mSearchSuggestions = (ListPreference) findPreference(PreferenceKeys.PREF_SEARCH_SUGGESTIONS);
        if (mSearchSuggestions != null) {
            mSearchSuggestions.setOnPreferenceChangeListener(this);
        }
        mLoadBgTabs = (ListPreference) findPreference(PreferenceKeys.PREF_LOAD_BG_TABS);
        if (mLoadBgTabs != null) {
            mLoadBgTabs.setOnPreferenceChangeListener(this);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        updateSummary(mSearchSuggestions, R.string.pref_search_suggestions_summary);
        updateSummary(mLoadBgTabs, R.string.pref_load_bg_tabs_summary);
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (preference instanceof ListPreference) {
            ListPreference lp = (ListPreference) preference;
            lp.setValue((String) newValue);
            if (preference == mSearchSuggestions) {
                updateSummary(lp, R.string.pref_search_suggestions_summary);
            } else if (preference == mLoadBgTabs) {
                updateSummary(lp, R.string.pref_load_bg_tabs_summary);
            }
            return false;
        }
        return true;
    }

    private void updateSummary(ListPreference lp, int descRes) {
        if (lp == null || !isAdded()) return;
        CharSequence entry = lp.getEntry();
        if (entry != null) {
            lp.setSummary(entry + " — " + getString(descRes));
        }
    }
}
