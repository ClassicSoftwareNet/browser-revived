package com.android.browser.preferences;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;

import com.android.browser.R;
import com.android.browser.SetupWizardActivity;

/**
 * Dedicated "About" Settings tab (last item in Settings headers).
 * Displays Browser Revived version info, Privacy Policy, and full Open-Source Credits.
 */
public class AboutPreferencesFragment extends PreferenceFragment {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final Activity act = getActivity();
        if (act == null) return;

        PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(act);
        setPreferenceScreen(screen);

        final String ver = getAppVersionName(act);

        Preference versionPref = new Preference(act);
        versionPref.setTitle(R.string.pref_about_title);
        versionPref.setSummary(getString(R.string.pref_about_version_summary, ver));
        versionPref.setOnPreferenceClickListener(p -> {
            showAboutDialog(act, ver);
            return true;
        });
        screen.addPreference(versionPref);

        Preference privacyPref = new Preference(act);
        privacyPref.setTitle(R.string.pref_privacy_policy_title);
        privacyPref.setSummary(R.string.pref_privacy_policy_summary);
        privacyPref.setOnPreferenceClickListener(p -> {
            showPrivacyPolicyDialog(act);
            return true;
        });
        screen.addPreference(privacyPref);

        Preference creditsPref = new Preference(act);
        creditsPref.setTitle(R.string.pref_about_credits_title);
        creditsPref.setSummary(R.string.pref_about_credits_summary);
        creditsPref.setOnPreferenceClickListener(p -> {
            showCreditsDialog(act);
            return true;
        });
        screen.addPreference(creditsPref);
    }

    private String getAppVersionName(Activity act) {
        try {
            return act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            return "1.6.0";
        }
    }

    private void showAboutDialog(final Activity act, String ver) {
        new AlertDialog.Builder(act)
                .setIcon(R.mipmap.ic_launcher_browser)
                .setTitle(R.string.app_revived_name)
                .setMessage(getString(R.string.about_dialog_message, ver))
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.pref_about_credits_title, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        showCreditsDialog(act);
                    }
                })
                .show();
    }

    private void showPrivacyPolicyDialog(final Activity act) {
        new AlertDialog.Builder(act)
                .setTitle(R.string.pref_privacy_policy_title)
                .setMessage(R.string.privacy_policy_body)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.privacy_policy_open_online, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        SetupWizardActivity.showPrivacyPolicyWebViewDialog(act);
                    }
                })
                .show();
    }

    private void showCreditsDialog(Activity act) {
        new AlertDialog.Builder(act)
                .setTitle(R.string.pref_about_credits_title)
                .setMessage(R.string.about_credits_body)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }
}
