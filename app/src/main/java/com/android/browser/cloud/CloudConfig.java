package com.android.browser.cloud;

/**
 * Public client-side endpoints for Browser Revived cloud accounts & sync.
 * NEVER place SUPABASE_SERVICE_ROLE_KEY in this file or anywhere in the APK.
 */
public final class CloudConfig {
    // Replace these 3 values once your Supabase project and Cloudflare Sync Worker are live:
    public static final String SUPABASE_URL = "https://zxgjzyafvagbshctjlhv.supabase.co";
    public static final String SUPABASE_ANON_KEY = "sb_publishable_wWJNGtzncpp6g9Aa-e5uVA_JXkdIqTv";
    public static final String SYNC_WORKER_URL = "https://browser-revived-sync.classicsoftwarenet.workers.dev";

    private CloudConfig() {}

    public static boolean isSupabaseConfigured() {
        return SUPABASE_URL != null
                && !SUPABASE_URL.contains("YOUR_PROJECT_REF")
                && SUPABASE_URL.startsWith("https://")
                && SUPABASE_ANON_KEY != null
                && !SUPABASE_ANON_KEY.contains("YOUR_SUPABASE_ANON_KEY")
                && SUPABASE_ANON_KEY.length() > 20;
    }

    public static boolean isSyncWorkerConfigured() {
        return SYNC_WORKER_URL != null
                && !SYNC_WORKER_URL.contains("YOUR_SYNC_WORKER")
                && SYNC_WORKER_URL.startsWith("https://");
    }
}
