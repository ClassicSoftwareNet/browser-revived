package com.android.browser.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Native secure storage backed by AndroidKeyStore AES-256-GCM (minSdk 23+).
 * Tokens and vault keys are NEVER exposed to WebView, cookies, localStorage, or JS bridges.
 */
public final class SecureAuthStore {
    private static final String TAG = "SecureAuthStore";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEY_ALIAS = "br_cloud_auth_aes256_gcm";
    private static final String PREFS_NAME = "br_secure_auth_v1";
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    public static final String KEY_ACCESS_TOKEN = "access_token";
    public static final String KEY_REFRESH_TOKEN = "refresh_token";
    public static final String KEY_EXPIRES_AT = "expires_at";
    public static final String KEY_USER_ID = "user_id";
    public static final String KEY_EMAIL = "email";
    public static final String KEY_DISPLAY_NAME = "display_name";
    public static final String KEY_BIRTH_YEAR = "birth_year";
    public static final String KEY_BIRTH_MONTH = "birth_month";
    public static final String KEY_AVATAR_URL = "avatar_url";
    public static final String KEY_AVATAR_PRESET = "avatar_preset";
    public static final String KEY_DEVICE_ID = "device_id";
    public static final String KEY_LAST_SYNCED_AT = "last_synced_at";
    // Wrapped 256-bit DEK and optional user recovery key (protected by AndroidKeyStore):
    public static final String KEY_VAULT_WRAPPED_KEY = "vault_wrapped_key";
    public static final String KEY_VAULT_RECOVERY_KEY = "vault_recovery_key";

    private final SharedPreferences mPrefs;

    public SecureAuthStore(Context context) {
        mPrefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    public synchronized void putSecret(String key, String value) {
        if (value == null) {
            mPrefs.edit().remove(key).apply();
            return;
        }
        try {
            SecretKey secretKey = getOrCreateKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey);
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ct, 0, combined, iv.length, ct.length);
            mPrefs.edit().putString(key, Base64.encodeToString(combined, Base64.NO_WRAP)).apply();
        } catch (Exception e) {
            Log.e(TAG, "Failed to encrypt key=" + key, e);
        }
    }

    public synchronized String getSecret(String key) {
        String encoded = mPrefs.getString(key, null);
        if (encoded == null) return null;
        try {
            byte[] combined = Base64.decode(encoded, Base64.NO_WRAP);
            if (combined.length <= GCM_IV_BYTES) return null;
            byte[] iv = new byte[GCM_IV_BYTES];
            byte[] ct = new byte[combined.length - GCM_IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, GCM_IV_BYTES);
            System.arraycopy(combined, GCM_IV_BYTES, ct, 0, ct.length);

            SecretKey secretKey = getOrCreateKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(ct);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.w(TAG, "Failed to decrypt key=" + key + ", clearing corrupted entry", e);
            mPrefs.edit().remove(key).apply();
            return null;
        }
    }

    public boolean isSignedIn() {
        String uid = getSecret(KEY_USER_ID);
        String refresh = getSecret(KEY_REFRESH_TOKEN);
        return uid != null && !uid.isEmpty() && refresh != null && !refresh.isEmpty();
    }

    public String getUserId() {
        return getSecret(KEY_USER_ID);
    }

    public String getEmail() {
        return getSecret(KEY_EMAIL);
    }

    public String getDisplayName() {
        return getSecret(KEY_DISPLAY_NAME);
    }

    public String getAvatarUrl() {
        return getSecret(KEY_AVATAR_URL);
    }

    public String getAvatarPreset() {
        String p = getSecret(KEY_AVATAR_PRESET);
        return p != null ? p : "initials";
    }

    public long getExpiresAtSec() {
        String s = getSecret(KEY_EXPIRES_AT);
        if (s == null) return 0L;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    public long getLastSyncedAt() {
        return mPrefs.getLong(KEY_LAST_SYNCED_AT, 0L);
    }

    public void setLastSyncedAt(long epochMs) {
        mPrefs.edit().putLong(KEY_LAST_SYNCED_AT, epochMs).apply();
    }

    public synchronized String getOrCreateDeviceId() {
        String id = mPrefs.getString(KEY_DEVICE_ID, null);
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
            mPrefs.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }

    public synchronized void saveSession(
            String accessToken,
            String refreshToken,
            long expiresAtSec,
            String userId,
            String email,
            String displayName,
            int birthYear,
            int birthMonth,
            String avatarUrl,
            String avatarPreset) {
        putSecret(KEY_ACCESS_TOKEN, accessToken);
        putSecret(KEY_REFRESH_TOKEN, refreshToken);
        putSecret(KEY_EXPIRES_AT, String.valueOf(expiresAtSec));
        putSecret(KEY_USER_ID, userId);
        putSecret(KEY_EMAIL, email);
        putSecret(KEY_DISPLAY_NAME, displayName);
        if (birthYear > 0) putSecret(KEY_BIRTH_YEAR, String.valueOf(birthYear));
        if (birthMonth > 0) putSecret(KEY_BIRTH_MONTH, String.valueOf(birthMonth));
        putSecret(KEY_AVATAR_URL, avatarUrl);
        putSecret(KEY_AVATAR_PRESET, avatarPreset != null ? avatarPreset : "initials");
    }

    public synchronized void clearSession() {
        clearSession(false);
    }

    public synchronized void clearSession(boolean preserveVaultKeys) {
        String deviceId = mPrefs.getString(KEY_DEVICE_ID, null);
        String wrappedKey = preserveVaultKeys ? mPrefs.getString(KEY_VAULT_WRAPPED_KEY, null) : null;
        String recoveryKey = preserveVaultKeys ? mPrefs.getString(KEY_VAULT_RECOVERY_KEY, null) : null;
        mPrefs.edit().clear().apply();
        SharedPreferences.Editor ed = mPrefs.edit();
        if (deviceId != null) ed.putString(KEY_DEVICE_ID, deviceId);
        if (wrappedKey != null) ed.putString(KEY_VAULT_WRAPPED_KEY, wrappedKey);
        if (recoveryKey != null) ed.putString(KEY_VAULT_RECOVERY_KEY, recoveryKey);
        ed.apply();
    }
}
