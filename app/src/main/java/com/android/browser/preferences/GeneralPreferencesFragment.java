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

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.DialogInterface.OnClickListener;
import android.content.res.Resources;
import android.os.Bundle;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.TextView.OnEditorActionListener;

import com.android.browser.BrowserPreferencesPage;
import com.android.browser.BrowserSettings;
import com.android.browser.PreferenceKeys;
import com.android.browser.R;
import com.android.browser.UrlUtils;
import com.android.browser.homepages.HomeProvider;

public class GeneralPreferencesFragment extends PreferenceFragment
        implements Preference.OnPreferenceChangeListener {

    static final String TAG = "PersonalPreferencesFragment";

    static final String BLANK_URL = "about:blank";
    static final String CURRENT = "current";
    static final String BLANK = "blank";
    static final String DEFAULT = "default";
    static final String MOST_VISITED = "most_visited";
    static final String OTHER = "other";

    static final String PREF_HOMEPAGE_PICKER = "homepage_picker";

    String[] mChoices, mValues;
    String mCurrentPage;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Resources res = getActivity().getResources();
        mChoices = res.getStringArray(R.array.pref_homepage_choices);
        mValues = res.getStringArray(R.array.pref_homepage_values);
        mCurrentPage = getActivity().getIntent()
                .getStringExtra(BrowserPreferencesPage.CURRENT_PAGE);

        // Load the XML preferences file
        addPreferencesFromResource(R.xml.general_preferences);

        ListPreference pref = (ListPreference) findPreference(PREF_HOMEPAGE_PICKER);
        pref.setSummary(getHomepageSummary());
        pref.setPersistent(false);
        pref.setValue(getHomepageValue());
        pref.setOnPreferenceChangeListener(this);

        ListPreference themePref = (ListPreference) findPreference(com.android.browser.ThemeHelper.PREF_APP_THEME);
        if (themePref != null) {
            themePref.setSummary(themePref.getEntry());
            themePref.setOnPreferenceChangeListener(this);
        }

        Preference colorPref = findPreference(com.android.browser.ThemeHelper.PREF_CUSTOM_COLOR);
        if (colorPref != null) {
            updateCustomColorSummary(colorPref);
            colorPref.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    showColorPickerDialog(preference);
                    return true;
                }
            });
        }

        Preference translateLangsPref = findPreference("translate_manage_languages");
        if (translateLangsPref != null) {
            translateLangsPref.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    if (getActivity() != null) {
                        com.android.browser.PageTranslator.showManageLanguagesDialog(getActivity());
                    }
                    return true;
                }
            });
        }
    }

    @Override
    public boolean onPreferenceChange(Preference pref, Object objValue) {
        if (getActivity() == null) {
            // We aren't attached, so don't accept preferences changes from the
            // invisible UI.
            Log.w("PageContentPreferencesFragment", "onPreferenceChange called from detached fragment!");
            return false;
        }

        if (pref.getKey().equals(com.android.browser.ThemeHelper.PREF_APP_THEME)) {
            ListPreference lp = (ListPreference) pref;
            lp.setValue((String) objValue);
            lp.setSummary(lp.getEntry());
            com.android.browser.ThemeHelper.setCustomColorString(getActivity(), "");
            applyThemeRestart();
            return false;
        }

        if (pref.getKey().equals(PREF_HOMEPAGE_PICKER)) {
            BrowserSettings settings = BrowserSettings.getInstance();
            if (CURRENT.equals(objValue)) {
                settings.setHomePage(mCurrentPage);
            }
            if (BLANK.equals(objValue)) {
                settings.setHomePage(BLANK_URL);
            }
            if (DEFAULT.equals(objValue)) {
                settings.setHomePage(BrowserSettings.getFactoryResetHomeUrl(
                        getActivity()));
            }
            if (MOST_VISITED.equals(objValue)) {
                settings.setHomePage(HomeProvider.MOST_VISITED);
            }
            if (OTHER.equals(objValue)) {
                promptForHomepage((ListPreference) pref);
                return false;
            }
            pref.setSummary(getHomepageSummary());
            ((ListPreference)pref).setValue(getHomepageValue());
            return false;
        }

        return true;
    }

    void promptForHomepage(final ListPreference pref) {
        final BrowserSettings settings = BrowserSettings.getInstance();
        final EditText editText = new EditText(getActivity());
        editText.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        editText.setText(settings.getHomePage());
        editText.setSelectAllOnFocus(true);
        editText.setSingleLine(true);
        editText.setImeActionLabel(null, EditorInfo.IME_ACTION_DONE);
        final AlertDialog dialog = new AlertDialog.Builder(getActivity())
                .setView(editText)
                .setPositiveButton(android.R.string.ok, new OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String homepage = editText.getText().toString().trim();
                        homepage = UrlUtils.smartUrlFilter(homepage);
                        settings.setHomePage(homepage);
                        pref.setValue(getHomepageValue());
                        pref.setSummary(getHomepageSummary());
                    }
                })
                .setNegativeButton(android.R.string.cancel, new OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.cancel();
                    }
                })
                .setTitle(R.string.pref_set_homepage_to)
                .create();
        editText.setOnEditorActionListener(new OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                    return true;
                }
                return false;
            }
        });
        dialog.getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    String getHomepageValue() {
        BrowserSettings settings = BrowserSettings.getInstance();
        String homepage = settings.getHomePage();
        if (TextUtils.isEmpty(homepage) || BLANK_URL.endsWith(homepage)) {
            return BLANK;
        }
        if (HomeProvider.MOST_VISITED.equals(homepage)) {
            return MOST_VISITED;
        }
        String defaultHomepage = BrowserSettings.getFactoryResetHomeUrl(
                getActivity());
        if (TextUtils.equals(defaultHomepage, homepage)) {
            return DEFAULT;
        }
        if (TextUtils.equals(mCurrentPage, homepage)) {
            return CURRENT;
        }
        return OTHER;
    }

    String getHomepageSummary() {
        BrowserSettings settings = BrowserSettings.getInstance();
        if (settings.useMostVisitedHomepage()) {
            return getHomepageLabel(MOST_VISITED);
        }
        String homepage = settings.getHomePage();
        if (TextUtils.isEmpty(homepage) || BLANK_URL.equals(homepage)) {
            return getHomepageLabel(BLANK);
        }
        if (com.android.browser.StartPageHelper.START_PAGE_URL.equals(homepage)) {
            return getHomepageLabel(DEFAULT);
        }
        return homepage;
    }

    String getHomepageLabel(String value) {
        for (int i = 0; i < mValues.length; i++) {
            if (value.equals(mValues[i])) {
                return mChoices[i];
            }
        }
        return null;
    }

    private void applyThemeRestart() {
        if (getActivity() != null) {
            getActivity().recreate();
        }
    }

    private void updateCustomColorSummary(Preference colorPref) {
        String hex = com.android.browser.ThemeHelper.getCustomColorString(getActivity());
        if (hex != null && !hex.isEmpty()) {
            colorPref.setSummary(hex);
        } else {
            colorPref.setSummary(R.string.pref_custom_color_default);
        }
    }

    private void showColorPickerDialog(final Preference colorPref) {
        final android.content.Context ctx = getActivity();
        final float d = ctx.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * d);

        android.widget.ScrollView scroll = new android.widget.ScrollView(ctx);
        android.widget.LinearLayout root = new android.widget.LinearLayout(ctx);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        // Live preview bar
        final TextView preview = new TextView(ctx);
        preview.setText(R.string.pref_custom_color_preview);
        preview.setGravity(android.view.Gravity.CENTER);
        preview.setPadding(pad, (int) (12 * d), pad, (int) (12 * d));
        preview.setTextSize(15);
        root.addView(preview);

        // Hex / RGB input
        final EditText input = new EditText(ctx);
        input.setSingleLine(true);
        input.setHint("#33B5E5 / rgb(51,181,229)");
        String existing = com.android.browser.ThemeHelper.getCustomColorString(ctx);
        if (existing != null && !existing.isEmpty()) {
            input.setText(existing);
            input.setSelection(existing.length());
        }
        android.widget.LinearLayout.LayoutParams inputLp =
                new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = (int) (10 * d);
        inputLp.bottomMargin = (int) (12 * d);
        root.addView(input, inputLp);

        final Runnable updatePreview = new Runnable() {
            @Override
            public void run() {
                Integer parsed = com.android.browser.ThemeHelper.parseColorString(
                        input.getText().toString());
                if (parsed != null) {
                    preview.setBackgroundColor(parsed);
                    preview.setTextColor(com.android.browser.ThemeHelper.isLightColor(parsed)
                            ? 0xFF1A1A1A : 0xFFFFFFFF);
                } else {
                    com.android.browser.ThemeHelper.Palette p =
                            com.android.browser.ThemeHelper.getPalette(ctx);
                    preview.setBackgroundColor(p.toolbarColor);
                    preview.setTextColor(p.textPrimary);
                }
            }
        };
        updatePreview.run();

        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                updatePreview.run();
            }
        });

        // Preset color swatches (3 rows x 4 columns)
        final int[] presets = new int[] {
                0xFF33B5E5, 0xFF1A3A5C, 0xFFB71C1C, 0xFF1B5E20,
                0xFF4A148C, 0xFF00695C, 0xFFF9A825, 0xFF37474F,
                0xFFF48FB1, 0xFFA5D6A7, 0xFF90CAF9, 0xFFFFE082
        };
        int cols = 4;
        for (int row = 0; row < presets.length; row += cols) {
            android.widget.LinearLayout rowLayout = new android.widget.LinearLayout(ctx);
            rowLayout.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            rowLayout.setGravity(android.view.Gravity.CENTER);
            for (int c = 0; c < cols && (row + c) < presets.length; c++) {
                final int swatchColor = presets[row + c];
                android.view.View swatch = new android.view.View(ctx);
                android.graphics.drawable.GradientDrawable gd =
                        new android.graphics.drawable.GradientDrawable();
                gd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                gd.setColor(swatchColor);
                gd.setStroke((int) (2 * d), 0x44888888);
                swatch.setBackground(gd);
                int size = (int) (42 * d);
                int margin = (int) (8 * d);
                android.widget.LinearLayout.LayoutParams lp =
                        new android.widget.LinearLayout.LayoutParams(size, size);
                lp.setMargins(margin, margin, margin, margin);
                swatch.setOnClickListener(new android.view.View.OnClickListener() {
                    @Override
                    public void onClick(android.view.View v) {
                        String hex = com.android.browser.ThemeHelper.toHexString(swatchColor);
                        input.setText(hex);
                        input.setSelection(hex.length());
                    }
                });
                rowLayout.addView(swatch, lp);
            }
            root.addView(rowLayout);
        }

        new AlertDialog.Builder(ctx)
                .setTitle(R.string.pref_custom_color_title)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, new OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String raw = input.getText().toString().trim();
                        if (raw.isEmpty()) {
                            com.android.browser.ThemeHelper.setCustomColorString(ctx, "");
                            updateCustomColorSummary(colorPref);
                            applyThemeRestart();
                            return;
                        }
                        Integer parsed = com.android.browser.ThemeHelper.parseColorString(raw);
                        if (parsed != null) {
                            com.android.browser.ThemeHelper.setCustomColorString(
                                    ctx, com.android.browser.ThemeHelper.toHexString(parsed));
                            updateCustomColorSummary(colorPref);
                            applyThemeRestart();
                        } else {
                            android.widget.Toast.makeText(ctx,
                                    R.string.pref_custom_color_invalid,
                                    android.widget.Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNeutralButton(R.string.pref_custom_color_reset, new OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        com.android.browser.ThemeHelper.setCustomColorString(ctx, "");
                        updateCustomColorSummary(colorPref);
                        applyThemeRestart();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
