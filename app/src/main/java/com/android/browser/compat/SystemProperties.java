package com.android.browser.compat;

public class SystemProperties {
    public static String get(String key) {
        return "";
    }
    public static String get(String key, String def) {
        return def;
    }
    public static int getInt(String key, int def) {
        return def;
    }
    public static boolean getBoolean(String key, boolean def) {
        return def;
    }
}
