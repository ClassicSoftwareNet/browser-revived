package com.android.browser.cloud;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Pure-Java Supabase Auth REST client + Cloudflare Worker account deletion client.
 * Runs exclusively in native UI / background threads — never exposed to WebView.
 */
public final class SupabaseAuthClient {
    private static final String TAG = "SupabaseAuthClient";
    private static final int CONNECT_TIMEOUT_MS = 12000;
    private static final int READ_TIMEOUT_MS = 15000;

    public static final class AuthResult {
        public final boolean ok;
        public final String errorMessage;

        public AuthResult(boolean ok, String errorMessage) {
            this.ok = ok;
            this.errorMessage = errorMessage;
        }
    }

    private final Context mContext;
    private final SecureAuthStore mStore;

    public SupabaseAuthClient(Context context) {
        mContext = context.getApplicationContext();
        mStore = new SecureAuthStore(mContext);
    }

    public SecureAuthStore getStore() {
        return mStore;
    }

    public AuthResult signUp(String email, String password, String rawDisplayName,
            int birthYear, int birthMonth) {
        return signUp(email, password, rawDisplayName, birthYear, birthMonth, 1);
    }

    public AuthResult signUp(String email, String password, String rawDisplayName,
            int birthYear, int birthMonth, int birthDay) {
        // Enforce 13+ age gate strictly BEFORE any network transmission
        if (!AccountValidation.isAtLeast13(birthYear, birthMonth, birthDay)) {
            return new AuthResult(false, "UNDERAGE");
        }
        String displayName = AccountValidation.validateDisplayName(rawDisplayName);
        if (displayName == null) {
            return new AuthResult(false, "INVALID_DISPLAY_NAME");
        }
        if (!AccountValidation.isValidEmail(email) || password == null || password.length() < 8) {
            return new AuthResult(false, "INVALID_CREDENTIALS");
        }
        if (!CloudConfig.isSupabaseConfigured()) {
            return new AuthResult(false, "NOT_CONFIGURED");
        }

        try {
            JSONObject meta = new JSONObject();
            meta.put("display_name", displayName);
            meta.put("birth_year", birthYear);
            meta.put("birth_month", birthMonth);
            meta.put("birth_day", birthDay);
            meta.put("avatar_preset", "initials");

            JSONObject body = new JSONObject();
            body.put("email", email.trim());
            body.put("password", password);
            body.put("data", meta);

            HttpResult resp = requestJson("POST",
                    CloudConfig.SUPABASE_URL + "/auth/v1/signup",
                    null, body.toString(), true);
            if (resp.code >= 200 && resp.code < 300) {
                parseAndStoreSession(resp.body, email.trim(), displayName, birthYear, birthMonth);
                return new AuthResult(true, null);
            }
            return new AuthResult(false, extractErrorMessage(resp.body, "Sign-up failed (" + resp.code + ")"));
        } catch (Exception e) {
            Log.e(TAG, "signUp error", e);
            return new AuthResult(false, e.getMessage());
        }
    }

    public AuthResult signIn(String email, String password) {
        if (!AccountValidation.isValidEmail(email) || password == null || password.isEmpty()) {
            return new AuthResult(false, "INVALID_CREDENTIALS");
        }
        if (!CloudConfig.isSupabaseConfigured()) {
            return new AuthResult(false, "NOT_CONFIGURED");
        }
        try {
            JSONObject body = new JSONObject();
            body.put("email", email.trim());
            body.put("password", password);

            HttpResult resp = requestJson("POST",
                    CloudConfig.SUPABASE_URL + "/auth/v1/token?grant_type=password",
                    null, body.toString(), true);
            if (resp.code >= 200 && resp.code < 300) {
                parseAndStoreSession(resp.body, email.trim(), null, 0, 0);
                return new AuthResult(true, null);
            }
            return new AuthResult(false, extractErrorMessage(resp.body, "Sign-in failed (" + resp.code + ")"));
        } catch (Exception e) {
            Log.e(TAG, "signIn error", e);
            return new AuthResult(false, e.getMessage());
        }
    }

    public synchronized String getValidAccessToken() {
        if (!mStore.isSignedIn() || !CloudConfig.isSupabaseConfigured()) return null;
        long nowSec = System.currentTimeMillis() / 1000L;
        String current = mStore.getSecret(SecureAuthStore.KEY_ACCESS_TOKEN);
        if (current != null && mStore.getExpiresAtSec() > nowSec + 60L) {
            return current;
        }
        return refreshSession() ? mStore.getSecret(SecureAuthStore.KEY_ACCESS_TOKEN) : null;
    }

    public synchronized boolean refreshSession() {
        String refreshToken = mStore.getSecret(SecureAuthStore.KEY_REFRESH_TOKEN);
        if (refreshToken == null || !CloudConfig.isSupabaseConfigured()) return false;
        try {
            JSONObject body = new JSONObject();
            body.put("refresh_token", refreshToken);
            HttpResult resp = requestJson("POST",
                    CloudConfig.SUPABASE_URL + "/auth/v1/token?grant_type=refresh_token",
                    null, body.toString(), true);
            if (resp.code >= 200 && resp.code < 300) {
                parseAndStoreSession(resp.body, mStore.getEmail(), null, 0, 0);
                return true;
            }
        } catch (Exception e) {
            Log.w(TAG, "refreshSession failed", e);
        }
        return false;
    }

    public AuthResult updateProfile(String rawDisplayName, String avatarUrl, String avatarPreset) {
        String displayName = AccountValidation.validateDisplayName(rawDisplayName);
        if (displayName == null) {
            return new AuthResult(false, "INVALID_DISPLAY_NAME");
        }
        String token = getValidAccessToken();
        if (token == null) return new AuthResult(false, "NOT_SIGNED_IN");

        try {
            JSONObject meta = new JSONObject();
            meta.put("display_name", displayName);
            if (avatarUrl != null) {
                meta.put("avatar_url", avatarUrl);
            } else {
                meta.put("avatar_url", JSONObject.NULL);
            }
            meta.put("avatar_preset", avatarPreset != null ? avatarPreset : "initials");

            JSONObject body = new JSONObject();
            body.put("data", meta);

            HttpResult resp = requestJson("PUT",
                    CloudConfig.SUPABASE_URL + "/auth/v1/user",
                    token, body.toString(), true);
            if (resp.code >= 200 && resp.code < 300) {
                mStore.putSecret(SecureAuthStore.KEY_DISPLAY_NAME, displayName);
                mStore.putSecret(SecureAuthStore.KEY_AVATAR_URL, avatarUrl);
                mStore.putSecret(SecureAuthStore.KEY_AVATAR_PRESET,
                        avatarPreset != null ? avatarPreset : "initials");
                // Refresh JWT so updated user_metadata is reflected in token claims
                refreshSession();
                return new AuthResult(true, null);
            }
            return new AuthResult(false, extractErrorMessage(resp.body, "Profile update failed"));
        } catch (Exception e) {
            Log.e(TAG, "updateProfile error", e);
            return new AuthResult(false, e.getMessage());
        }
    }

    public AuthResult sendPasswordReset(String email) {
        if (!AccountValidation.isValidEmail(email)) {
            return new AuthResult(false, "INVALID_CREDENTIALS");
        }
        if (!CloudConfig.isSupabaseConfigured()) {
            return new AuthResult(false, "NOT_CONFIGURED");
        }
        try {
            JSONObject body = new JSONObject();
            body.put("email", email.trim());
            HttpResult resp = requestJson("POST",
                    CloudConfig.SUPABASE_URL + "/auth/v1/recover",
                    null, body.toString(), true);
            if (resp.code >= 200 && resp.code < 300) {
                return new AuthResult(true, null);
            }
            return new AuthResult(false, extractErrorMessage(resp.body, "Reset failed"));
        } catch (Exception e) {
            return new AuthResult(false, e.getMessage());
        }
    }

    public void signOut() {
        signOut(false);
    }

    public void signOut(boolean clearLocalPasswords) {
        try {
            String token = mStore.getSecret(SecureAuthStore.KEY_ACCESS_TOKEN);
            if (token != null && CloudConfig.isSupabaseConfigured()) {
                requestJson("POST", CloudConfig.SUPABASE_URL + "/auth/v1/logout",
                        token, "{}", true);
            }
        } catch (Exception ignored) {
        } finally {
            CloudSyncManager.getInstance(mContext).clearPendingSyncState();
            mStore.clearSession(!clearLocalPasswords);
            AvatarManager.clearLocalCache(mContext);
            if (clearLocalPasswords) {
                PasswordVaultStore.getInstance(mContext).clearLocalVault();
            }
        }
    }

    public AuthResult deleteAccount() {
        return deleteAccount(false);
    }

    public AuthResult deleteAccount(boolean clearLocalPasswords) {
        if (!CloudConfig.isSyncWorkerConfigured()) {
            return new AuthResult(false, "NOT_CONFIGURED");
        }
        String token = getValidAccessToken();
        if (token == null) return new AuthResult(false, "NOT_SIGNED_IN");
        try {
            HttpResult resp = requestJson("DELETE",
                    CloudConfig.SYNC_WORKER_URL + "/account",
                    token, null, false);
            if (resp.code >= 200 && resp.code < 300) {
                CloudSyncManager.getInstance(mContext).clearPendingSyncState();
                mStore.clearSession(!clearLocalPasswords);
                AvatarManager.clearLocalCache(mContext);
                if (clearLocalPasswords) {
                    PasswordVaultStore.getInstance(mContext).clearLocalVault();
                } else {
                    PasswordVaultStore.getInstance(mContext).detachFromAccount();
                }
                return new AuthResult(true, null);
            }
            return new AuthResult(false, extractErrorMessage(resp.body, "Account deletion failed (" + resp.code + ")"));
        } catch (Exception e) {
            Log.e(TAG, "deleteAccount error", e);
            return new AuthResult(false, e.getMessage());
        }
    }

    private void parseAndStoreSession(String jsonStr, String fallbackEmail,
            String fallbackName, int fallbackYear, int fallbackMonth) throws Exception {
        JSONObject root = new JSONObject(jsonStr);
        String accessToken = root.optString("access_token", null);
        String refreshToken = root.optString("refresh_token", null);
        long expiresAt = root.optLong("expires_at", 0L);
        if (expiresAt == 0L) {
            long expiresIn = root.optLong("expires_in", 3600L);
            expiresAt = (System.currentTimeMillis() / 1000L) + expiresIn;
        }
        JSONObject user = root.optJSONObject("user");
        String userId = user != null ? user.optString("id", null) : null;
        String email = user != null ? user.optString("email", fallbackEmail) : fallbackEmail;
        JSONObject meta = user != null ? user.optJSONObject("user_metadata") : null;
        String displayName = meta != null ? meta.optString("display_name", fallbackName) : fallbackName;
        int birthYear = meta != null ? meta.optInt("birth_year", fallbackYear) : fallbackYear;
        int birthMonth = meta != null ? meta.optInt("birth_month", fallbackMonth) : fallbackMonth;
        String avatarUrl = (meta != null && !meta.isNull("avatar_url"))
                ? meta.optString("avatar_url", null) : null;
        String avatarPreset = meta != null ? meta.optString("avatar_preset", "initials") : "initials";

        if (accessToken != null && refreshToken != null && userId != null) {
            mStore.saveSession(accessToken, refreshToken, expiresAt, userId, email,
                    displayName, birthYear, birthMonth, avatarUrl, avatarPreset);
        }
    }

    private static String extractErrorMessage(String body, String fallback) {
        if (body == null || body.isEmpty()) return fallback;
        try {
            JSONObject obj = new JSONObject(body);
            if (obj.has("msg")) return obj.optString("msg", fallback);
            if (obj.has("error_description")) return obj.optString("error_description", fallback);
            if (obj.has("message")) return obj.optString("message", fallback);
            if (obj.has("error")) return obj.optString("error", fallback);
        } catch (Exception ignored) {
        }
        return fallback;
    }

    static final class HttpResult {
        final int code;
        final String body;
        HttpResult(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    static HttpResult requestJson(String method, String urlStr, String bearerToken,
            String jsonBody, boolean includeSupabaseApiKey) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");
            if (includeSupabaseApiKey) {
                conn.setRequestProperty("apikey", CloudConfig.SUPABASE_ANON_KEY);
            }
            if (bearerToken != null) {
                conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
            }
            if (jsonBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                }
            }
            return new HttpResult(code, sb.toString());
        } finally {
            conn.disconnect();
        }
    }
}
