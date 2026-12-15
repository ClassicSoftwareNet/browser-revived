package com.android.browser;

import android.app.ActionBar;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.preference.PreferenceManager;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

public class ThemeHelper {
    public static final String PREF_APP_THEME = "app_theme";
    public static final String PREF_CUSTOM_COLOR = "app_custom_color";
    public static final String THEME_DARK = "dark";
    public static final String THEME_LIGHT = "light";
    public static final String THEME_SYSTEM = "system";

    public static final int LIGHT_ICON_TINT = 0xFF444444;
    public static final int LIGHT_TEXT_PRIMARY = 0xFF212121;
    public static final int LIGHT_TEXT_SECONDARY = 0xFF666666;

    public static class Palette {
        public final boolean isCustom;
        public final boolean isLight;
        public final int toolbarColor;
        public final int tabStripColor;
        public final int inactiveTabColor;
        public final int borderColor;
        public final int urlInputBgColor;
        public final int textPrimary;
        public final int textSecondary;
        public final int iconTint;
        public final int lockTint;
        public final int starActiveTint;
        public final int dropdownBgColor;
        public final int navScreenBgColor;

        Palette(boolean isCustom, boolean isLight, int baseColor) {
            this.isCustom = isCustom;
            this.isLight = isLight;
            this.toolbarColor = baseColor;
            if (isLight) {
                this.tabStripColor = darken(baseColor, 0.88f);
                this.inactiveTabColor = blend(this.tabStripColor, baseColor, 0.40f);
                this.borderColor = darken(baseColor, 0.78f);
                this.urlInputBgColor = blend(baseColor, Color.WHITE, 0.78f);
                this.textPrimary = 0xFF1A1A1A;
                this.textSecondary = 0xFF555555;
                this.iconTint = 0xFF333333;
                this.lockTint = 0xFF2E7D32;
                this.starActiveTint = 0xFF1976D2;
                this.dropdownBgColor = 0xF8FFFFFF;
                this.navScreenBgColor = blend(baseColor, 0xFFEAEAEA, 0.65f);
            } else {
                this.tabStripColor = darken(baseColor, 0.74f);
                this.inactiveTabColor = blend(this.tabStripColor, baseColor, 0.45f);
                this.borderColor = lighten(baseColor, 0.16f);
                this.urlInputBgColor = darken(baseColor, 0.76f);
                this.textPrimary = 0xFFFFFFFF;
                this.textSecondary = 0xCCFFFFFF;
                this.iconTint = 0xFFF2F2F2;
                this.lockTint = 0xFF81C784;
                this.starActiveTint = 0xFF4FC3F7;
                this.dropdownBgColor = 0xF2222222;
                this.navScreenBgColor = darken(baseColor, 0.65f);
            }
        }
    }

    public static String getThemePref(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getString(PREF_APP_THEME, THEME_DARK);
    }

    public static String getCustomColorString(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getString(PREF_CUSTOM_COLOR, "");
    }

    public static void setCustomColorString(Context context, String hex) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putString(PREF_CUSTOM_COLOR, hex != null ? hex.trim() : "").apply();
    }

    public static boolean hasCustomColor(Context context) {
        return parseColorString(getCustomColorString(context)) != null;
    }

    public static Integer parseColorString(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        try {
            // Support rgb(r, g, b) or r, g, b
            String lower = s.toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("rgb(") && lower.endsWith(")")) {
                s = s.substring(4, s.length() - 1).trim();
            }
            if (s.contains(",")) {
                String[] parts = s.split(",");
                if (parts.length == 3) {
                    int r = clamp(Integer.parseInt(parts[0].trim()));
                    int g = clamp(Integer.parseInt(parts[1].trim()));
                    int b = clamp(Integer.parseInt(parts[2].trim()));
                    return Color.rgb(r, g, b);
                }
                return null;
            }
            if (s.startsWith("#")) {
                s = s.substring(1);
            }
            if (s.length() == 3) {
                char r = s.charAt(0), g = s.charAt(1), b = s.charAt(2);
                s = "" + r + r + g + g + b + b;
            }
            if (s.length() == 6 || s.length() == 8) {
                int parsed = Color.parseColor("#" + s);
                return 0xFF000000 | (parsed & 0x00FFFFFF);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static String toHexString(int color) {
        return String.format(java.util.Locale.ROOT, "#%06X", (0xFFFFFF & color));
    }

    public static boolean isLightColor(int color) {
        int r = Color.red(color);
        int g = Color.green(color);
        int b = Color.blue(color);
        double lum = 0.299 * r + 0.587 * g + 0.114 * b;
        return lum >= 150.0;
    }

    public static boolean isLightMode(Context context) {
        Integer custom = parseColorString(getCustomColorString(context));
        if (custom != null) {
            return isLightColor(custom);
        }
        String mode = getThemePref(context);
        if (THEME_LIGHT.equals(mode)) {
            return true;
        }
        if (THEME_SYSTEM.equals(mode)) {
            int nightMode = context.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            return nightMode != Configuration.UI_MODE_NIGHT_YES;
        }
        return false;
    }

    public static boolean shouldStyleChrome(Context context) {
        return hasCustomColor(context) || isLightMode(context);
    }

    public static Palette getPalette(Context context) {
        Integer custom = parseColorString(getCustomColorString(context));
        if (custom != null) {
            return new Palette(true, isLightColor(custom), custom);
        }
        boolean light = isLightMode(context);
        return new Palette(false, light, light ? 0xFFF2F2F2 : 0xFF2B2B2B);
    }

    public static void applyBrowserTheme(Activity activity) {
        Palette p = getPalette(activity);
        activity.setTheme(p.isLight ? R.style.BrowserThemeLight : R.style.BrowserTheme);
        applyStatusBar(activity, p);
    }

    public static void applyHoloActivityTheme(Activity activity) {
        Palette p = getPalette(activity);
        activity.setTheme(p.isLight ? android.R.style.Theme_Holo_Light : android.R.style.Theme_Holo);
        applyStatusBar(activity, p);
    }

    public static void applyActionBarColor(Activity activity) {
        if (!shouldStyleChrome(activity)) return;
        ActionBar bar = activity.getActionBar();
        if (bar != null) {
            Palette p = getPalette(activity);
            bar.setBackgroundDrawable(new ColorDrawable(p.tabStripColor));
        }
    }

    public static void applyDialogTheme(Activity activity) {
        boolean light = isLightMode(activity);
        activity.setTheme(light ? R.style.DialogWhenLargeLight : R.style.DialogWhenLarge);
    }

    public static void applyStatusBar(Activity activity, Palette p) {
        if (!p.isCustom && !p.isLight) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            Window window = activity.getWindow();
            if (window == null) return;
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(p.isCustom ? p.tabStripColor : (p.isLight ? 0xFFDADADA : 0xFF1A1A1A));
            View decor = window.getDecorView();
            if (decor != null) {
                int flags = decor.getSystemUiVisibility();
                if (p.isLight) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        }
    }

    public static Drawable createToolbarDrawable(Context ctx, Palette p) {
        int dp1 = Math.max(1, (int) ctx.getResources().getDisplayMetrics().density);
        ColorDrawable border = new ColorDrawable(p.borderColor);
        ColorDrawable fill = new ColorDrawable(p.toolbarColor);
        LayerDrawable ld = new LayerDrawable(new Drawable[] { border, fill });
        ld.setLayerInset(1, 0, 0, 0, dp1);
        return ld;
    }

    public static Drawable createUrlInputDrawable(Context ctx, Palette p) {
        float d = ctx.getResources().getDisplayMetrics().density;
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(p.urlInputBgColor);
        gd.setStroke(Math.max(1, (int) d), p.borderColor);
        gd.setCornerRadius(3f * d);
        int vInset = (int) (5f * d);
        return new InsetDrawable(gd, 0, vInset, 0, vInset);
    }

    public static Drawable createTabDrawable(Context ctx, Palette p, boolean active) {
        int dp1 = Math.max(1, (int) ctx.getResources().getDisplayMetrics().density);
        ColorDrawable border = new ColorDrawable(p.borderColor);
        ColorDrawable fill = new ColorDrawable(active ? p.toolbarColor : p.inactiveTabColor);
        LayerDrawable ld = new LayerDrawable(new Drawable[] { border, fill });
        ld.setLayerInset(1, dp1, dp1, dp1, active ? 0 : dp1);
        return ld;
    }

    public static void tintIcon(View root, int id, int color) {
        if (root == null) return;
        View v = root.findViewById(id);
        if (v instanceof ImageView) {
            ((ImageView) v).setColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
    }

    public static void applyNavBarLightTheme(View navBar) {
        if (navBar == null || !shouldStyleChrome(navBar.getContext())) return;
        Palette p = getPalette(navBar.getContext());
        navBar.setBackground(createToolbarDrawable(navBar.getContext(), p));

        View urlFocused = navBar.findViewById(R.id.urlbar_focused);
        if (urlFocused != null) {
            urlFocused.setBackground(createUrlInputDrawable(navBar.getContext(), p));
        }
        View titleBg = navBar.findViewById(R.id.title_bg);
        if (titleBg != null) {
            titleBg.setBackground(createUrlInputDrawable(navBar.getContext(), p));
        }

        View urlView = navBar.findViewById(R.id.url);
        if (urlView instanceof UrlInputView) {
            UrlInputView input = (UrlInputView) urlView;
            input.setTextColor(p.textPrimary);
            input.setHintTextColor(p.textSecondary);
            input.setDropDownBackgroundDrawable(new ColorDrawable(p.dropdownBgColor));
        }

        int[] iconIds = new int[] {
                R.id.back, R.id.forward, R.id.stop, R.id.clear,
                R.id.voice, R.id.search, R.id.all_btn, R.id.more,
                R.id.tab_switcher, R.id.magnify, R.id.incognito_icon
        };
        for (int id : iconIds) {
            tintIcon(navBar, id, p.iconTint);
        }
        View lock = navBar.findViewById(R.id.lock);
        if (lock instanceof ImageView) {
            ((ImageView) lock).setColorFilter(p.lockTint, PorterDuff.Mode.SRC_IN);
        }
        View star = navBar.findViewById(R.id.star);
        if (star instanceof ImageView) {
            ((ImageView) star).setColorFilter(
                    star.isActivated() ? p.starActiveTint : p.textSecondary, PorterDuff.Mode.SRC_IN);
        }
    }

    public static void applyNavScreenLightTheme(View navScreen) {
        if (navScreen == null || !shouldStyleChrome(navScreen.getContext())) return;
        Palette p = getPalette(navScreen.getContext());
        navScreen.setBackgroundColor(p.navScreenBgColor);
        View innerRoot = navScreen.findViewById(R.id.nav_screen);
        if (innerRoot != null) {
            innerRoot.setBackgroundColor(p.navScreenBgColor);
        }
        View tabBar = navScreen.findViewById(R.id.tabbar);
        if (tabBar != null) {
            int barColor = (0xE8 << 24) | (p.toolbarColor & 0x00FFFFFF);
            tabBar.setBackgroundColor(barColor);
        }
        tintIcon(navScreen, R.id.bookmarks, p.iconTint);
        tintIcon(navScreen, R.id.newtab, p.iconTint);
        tintIcon(navScreen, R.id.more, p.iconTint);
    }

    public static void applyNavTabViewLightTheme(View navTabView) {
        if (navTabView == null || !shouldStyleChrome(navTabView.getContext())) return;
        Palette p = getPalette(navTabView.getContext());
        View main = navTabView.findViewById(R.id.main);
        if (main != null) {
            float d = navTabView.getContext().getResources().getDisplayMetrics().density;
            GradientDrawable gd = new GradientDrawable();
            gd.setColor(p.toolbarColor);
            gd.setStroke(Math.max(1, (int) d), p.borderColor);
            gd.setCornerRadius(3f * d);
            main.setBackground(gd);
        }
        View title = navTabView.findViewById(R.id.title);
        if (title instanceof TextView) {
            ((TextView) title).setTextColor(p.textPrimary);
        }
        tintIcon(navTabView, R.id.closetab, p.iconTint);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private static int darken(int color, float factor) {
        return Color.rgb(
                clamp((int) (Color.red(color) * factor)),
                clamp((int) (Color.green(color) * factor)),
                clamp((int) (Color.blue(color) * factor)));
    }

    private static int lighten(int color, float amount) {
        int r = clamp((int) (Color.red(color) + (255 - Color.red(color)) * amount));
        int g = clamp((int) (Color.green(color) + (255 - Color.green(color)) * amount));
        int b = clamp((int) (Color.blue(color) + (255 - Color.blue(color)) * amount));
        return Color.rgb(r, g, b);
    }

    private static int blend(int c1, int c2, float ratio) {
        float inv = 1f - ratio;
        int r = clamp((int) (Color.red(c1) * inv + Color.red(c2) * ratio));
        int g = clamp((int) (Color.green(c1) * inv + Color.green(c2) * ratio));
        int b = clamp((int) (Color.blue(c1) * inv + Color.blue(c2) * ratio));
        return Color.rgb(r, g, b);
    }
}
