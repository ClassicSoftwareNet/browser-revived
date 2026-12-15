package com.android.browser.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 2-Layer Zero-Knowledge Encrypted Password Vault:
 * - Layer 1: Random 256-bit Data Encryption Key (DEK) encrypts all site passwords (AES-256-GCM).
 * - Layer 2: DEK is wrapped (encrypted) by the user's account password by default (1-tap auto-unlock
 *   across devices, no extra master key required), OR by an optional Custom Master Passphrase.
 *   A second copy of the DEK is wrapped with a zero-knowledge Recovery Key (BR-XXXX-XXXX-XXXX-XXXX).
 * - Cloudflare D1 NEVER sees the DEK, account password, master passphrase, recovery key, or plaintext passwords.
 */
public final class PasswordVaultStore {
    private static final String TAG = "PasswordVaultStore";
    private static final String PREFS_NAME = "br_password_vault_v1";
    private static final String KEY_ENTRIES = "entries_json";
    private static final String KEY_SALT = "vault_salt_b64";
    private static final String KEY_OWNER_UID = "vault_owner_uid";

    public static final String KEY_ENVELOPE_ID = "__vault_key__";
    public static final String LEGACY_VERIFIER_ID = "__vault_check__";
    private static final String ENVELOPE_ORIGIN = "https://vault.local";
    public static final String MODE_ACCOUNT = "account";
    public static final String MODE_CUSTOM = "custom";
    public static final int MAX_CREDENTIALS = 500;

    private static final String RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RNG = new SecureRandom();

    public static final class Credential {
        public final String id;
        public final String origin;
        public final String username;
        public final String password;
        public final long updatedAt;

        public Credential(String id, String origin, String username, String password, long updatedAt) {
            this.id = id;
            this.origin = origin;
            this.username = username;
            this.password = password;
            this.updatedAt = updatedAt;
        }
    }

    private static PasswordVaultStore sInstance;

    private final Context mContext;
    private final SharedPreferences mPrefs;
    private final SecureAuthStore mSecureStore;

    public static synchronized PasswordVaultStore getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new PasswordVaultStore(context.getApplicationContext());
        }
        return sInstance;
    }

    private PasswordVaultStore(Context context) {
        mContext = context;
        mPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        mSecureStore = new SecureAuthStore(context);
    }

    public static String normalizeOrigin(String urlStr) {
        if (urlStr == null) return null;
        try {
            URI uri = URI.create(urlStr.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) return null;
            scheme = scheme.toLowerCase();
            if (!"https".equals(scheme)) return null;
            host = host.toLowerCase();
            int port = uri.getPort();
            if (port > 0 && port != 443) {
                return scheme + "://" + host + ":" + port;
            }
            return scheme + "://" + host;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isInternalId(String id) {
        return KEY_ENVELOPE_ID.equals(id) || LEGACY_VERIFIER_ID.equals(id);
    }

    private static String buildAad(String id, String origin) {
        return "br_vault_v1|" + id + "|" + origin;
    }

    public synchronized boolean isVaultUnlocked() {
        String keyB64 = mSecureStore.getSecret(SecureAuthStore.KEY_VAULT_WRAPPED_KEY);
        return keyB64 != null && !keyB64.isEmpty();
    }

    public synchronized boolean hasEncryptedEntries() {
        JSONArray arr = loadRawEntries();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null && obj.optInt("deleted", 0) == 0 && !obj.optString("ciphertext", "").isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public synchronized boolean isCustomMasterMode() {
        JSONObject env = findEnvelopeRecord(loadRawEntries());
        if (env == null) return false;
        try {
            JSONObject payload = new JSONObject(env.optString("ciphertext", "{}"));
            return MODE_CUSTOM.equals(payload.optString("mode", MODE_ACCOUNT));
        } catch (Exception e) {
            return false;
        }
    }

    public synchronized String getRecoveryKey() {
        return mSecureStore.getSecret(SecureAuthStore.KEY_VAULT_RECOVERY_KEY);
    }

    /**
     * Clears all local vault entries, salt, and wrapped keys (called when user chooses to remove local passwords).
     */
    public synchronized void clearLocalVault() {
        mPrefs.edit().clear().apply();
        mSecureStore.putSecret(SecureAuthStore.KEY_VAULT_WRAPPED_KEY, null);
        mSecureStore.putSecret(SecureAuthStore.KEY_VAULT_RECOVERY_KEY, null);
    }

    /**
     * Detaches kept local passwords from a deleted cloud account so they remain unlocked
     * and usable locally on this device (and can be re-wrapped if a new account is created later).
     */
    public synchronized void detachFromAccount() {
        mPrefs.edit().remove(KEY_OWNER_UID).apply();
        try {
            JSONArray src = loadRawEntries();
            JSONArray out = new JSONArray();
            for (int i = 0; i < src.length(); i++) {
                JSONObject o = src.optJSONObject(i);
                if (o != null && !isInternalId(o.optString("id", ""))) {
                    out.put(o);
                }
            }
            saveRawEntries(out);
        } catch (Exception e) {
            Log.w(TAG, "detachFromAccount error", e);
        }
    }

    /**
     * Ensures a random 256-bit DEK exists locally for zero-prompt offline/default saving.
     * Does NOT overwrite a locked synced vault — returns false if a synced vault requires unlock.
     */
    public synchronized boolean ensureLocalUnlocked() {
        if (isVaultUnlocked()) return true;
        if (hasEncryptedEntries()) {
            // Synced encrypted entries already exist and need account password / master passphrase / recovery key
            return false;
        }
        byte[] dek = new byte[32];
        RNG.nextBytes(dek);
        try {
            mSecureStore.putSecret(SecureAuthStore.KEY_VAULT_WRAPPED_KEY,
                    PasswordVaultCrypto.encodeBase64(dek));
            return true;
        } finally {
            Arrays.fill(dek, (byte) 0);
        }
    }

    /**
     * Called right after sign-in / sign-up + initial sync pull:
     * - If a synced v2 envelope exists in "account" mode, unwraps the DEK automatically (0 extra prompts!).
     * - If a synced v2 envelope exists in "custom" mode, leaves locked until user enters custom master key.
     * - If no envelope exists yet, wraps the local (or new random) DEK with the account password + Recovery Key.
     */
    /**
     * Clears local vault if it belonged to a different account or is a stale locked vault from pre-v2.
     */
    public synchronized void prepareForAccount(String userId) {
        String prevOwner = mPrefs.getString(KEY_OWNER_UID, null);
        if (userId != null && prevOwner != null && !prevOwner.equals(userId)) {
            clearLocalVault();
        } else if (prevOwner == null && !isVaultUnlocked() && hasEncryptedEntries()) {
            clearLocalVault();
        }
        if (userId != null) {
            mPrefs.edit().putString(KEY_OWNER_UID, userId).apply();
        }
    }

    public synchronized boolean onAccountAuthenticated(String userId, char[] accountPassword) {
        if (accountPassword == null || accountPassword.length == 0) return false;
        try {
            // If switching from a different account, never inherit the previous account's vault rows
            String prevOwner = mPrefs.getString(KEY_OWNER_UID, null);
            if (userId != null && prevOwner != null && !prevOwner.equals(userId)) {
                clearLocalVault();
            }
            if (userId != null) {
                mPrefs.edit().putString(KEY_OWNER_UID, userId).apply();
            }

            JSONArray arr = loadRawEntries();
            JSONObject envRec = findEnvelopeRecord(arr);
            if (envRec != null) {
                JSONObject env = new JSONObject(envRec.optString("ciphertext", "{}"));
                String mode = env.optString("mode", MODE_ACCOUNT);
                if (MODE_ACCOUNT.equals(mode)) {
                    byte[] salt = PasswordVaultCrypto.decodeBase64(envRec.optString("salt", ""));
                    byte[] kek = PasswordVaultCrypto.deriveKey(accountPassword, salt);
                    try {
                        String dekB64 = PasswordVaultCrypto.decrypt(
                                kek, buildAad(KEY_ENVELOPE_ID, ENVELOPE_ORIGIN),
                                env.optString("wrappedDek", ""));
                        if (dekB64 != null && !dekB64.isEmpty()) {
                            mSecureStore.putSecret(SecureAuthStore.KEY_VAULT_WRAPPED_KEY, dekB64);
                            return true;
                        }
                    } finally {
                        Arrays.fill(kek, (byte) 0);
                    }
                }
                // Custom master passphrase mode (or password changed): user can unlock via Saved Passwords
                return false;
            }

            // No envelope yet: check if legacy verifier exists; if not, initialize v2 DEK envelope!
            if (!hasEncryptedEntries()) {
                ensureLocalUnlocked();
            }
            byte[] dek = getUnlockedKeyBytes();
            if (dek == null) {
                // Legacy v1 entries exist without envelope — try unlocking with accountPassword first
                return unlockOrInitialize(Arrays.copyOf(accountPassword, accountPassword.length));
            }
            try {
                writeEnvelope(dek, accountPassword, MODE_ACCOUNT);
                return true;
            } finally {
                Arrays.fill(dek, (byte) 0);
            }
        } catch (Exception e) {
            Log.e(TAG, "onAccountAuthenticated failed", e);
            return false;
        } finally {
            Arrays.fill(accountPassword, '\0');
        }
    }

    /**
     * Switches the vault to a user-chosen Custom Master Passphrase (re-wraps ONLY the 32-byte DEK!).
     */
    public synchronized boolean setCustomMasterPassphrase(char[] customPassphrase) {
        if (customPassphrase == null || customPassphrase.length < 4) return false;
        if (!isVaultUnlocked() && !ensureLocalUnlocked()) return false;
        byte[] dek = getUnlockedKeyBytes();
        if (dek == null) return false;
        try {
            writeEnvelope(dek, customPassphrase, MODE_CUSTOM);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "setCustomMasterPassphrase failed", e);
            return false;
        } finally {
            Arrays.fill(customPassphrase, '\0');
            Arrays.fill(dek, (byte) 0);
        }
    }

    /**
     * Unlocks a locked vault using either the Custom Master Passphrase, Account Password,
     * OR the Zero-Knowledge Recovery Key (BR-XXXX-XXXX-XXXX-XXXX).
     * Also supports initializing a fresh vault if none exists.
     */
    public synchronized boolean unlockOrInitialize(char[] input) {
        if (input == null || input.length < 4) return false;
        try {
            JSONArray arr = loadRawEntries();
            JSONObject envRec = findEnvelopeRecord(arr);
            if (envRec != null) {
                JSONObject env = new JSONObject(envRec.optString("ciphertext", "{}"));
                // 1. Try primary wrappedDek (custom master passphrase or account password)
                byte[] salt = PasswordVaultCrypto.decodeBase64(envRec.optString("salt", ""));
                byte[] kek = PasswordVaultCrypto.deriveKey(input, salt);
                try {
                    String dekB64 = PasswordVaultCrypto.decrypt(
                            kek, buildAad(KEY_ENVELOPE_ID, ENVELOPE_ORIGIN),
                            env.optString("wrappedDek", ""));
                    if (dekB64 != null && !dekB64.isEmpty()) {
                        mSecureStore.putSecret(SecureAuthStore.KEY_VAULT_WRAPPED_KEY, dekB64);
                        return true;
                    }
                } finally {
                    Arrays.fill(kek, (byte) 0);
                }

                // 2. Try Recovery Key (normalized uppercase trimmed)
                String recSaltB64 = env.optString("recoverySalt", "");
                String recWrapped = env.optString("recoveryWrappedDek", "");
                if (!recSaltB64.isEmpty() && !recWrapped.isEmpty()) {
                    char[] normalized = new String(input).trim().toUpperCase().toCharArray();
                    byte[] recKek = PasswordVaultCrypto.deriveKey(
                            normalized, PasswordVaultCrypto.decodeBase64(recSaltB64));
                    Arrays.fill(normalized, '\0');
                    try {
                        String dekB64 = PasswordVaultCrypto.decrypt(
                                recKek, buildAad(KEY_ENVELOPE_ID, ENVELOPE_ORIGIN), recWrapped);
                        if (dekB64 != null && !dekB64.isEmpty()) {
                            mSecureStore.putSecret(SecureAuthStore.KEY_VAULT_WRAPPED_KEY, dekB64);
                            return true;
                        }
                    } finally {
                        Arrays.fill(recKek, (byte) 0);
                    }
                }
                return false;
            }

            // Legacy v1 fallback (or brand-new vault with custom passphrase)
            if (hasEncryptedEntries()) {
                byte[] derived = null;
                try {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject obj = arr.optJSONObject(i);
                        if (obj != null && obj.optInt("deleted", 0) == 0 && !obj.optString("ciphertext", "").isEmpty()) {
                            String entrySalt = obj.optString("salt", "");
                            if (entrySalt.isEmpty()) continue;
                            derived = PasswordVaultCrypto.deriveKey(input, PasswordVaultCrypto.decodeBase64(entrySalt));
                            String plain = PasswordVaultCrypto.decrypt(
                                    derived, buildAad(obj.optString("id", ""), obj.optString("origin", "")),
                                    obj.optString("ciphertext", ""));
                            if (plain == null) return false;
                            mSecureStore.putSecret(SecureAuthStore.KEY_VAULT_WRAPPED_KEY,
                                    PasswordVaultCrypto.encodeBase64(derived));
                            // Upgrade silently to v2 DEK envelope
                            writeEnvelope(derived, input, MODE_CUSTOM);
                            return true;
                        }
                    }
                } finally {
                    if (derived != null) Arrays.fill(derived, (byte) 0);
                }
            }

            // Brand-new vault with custom master passphrase
            ensureLocalUnlocked();
            byte[] dek = getUnlockedKeyBytes();
            if (dek == null) return false;
            try {
                writeEnvelope(dek, input, MODE_CUSTOM);
                return true;
            } finally {
                Arrays.fill(dek, (byte) 0);
            }
        } catch (Exception e) {
            Log.e(TAG, "unlockOrInitialize failed", e);
            return false;
        } finally {
            Arrays.fill(input, '\0');
        }
    }

    private void writeEnvelope(byte[] dek, char[] wrapPassphrase, String mode) throws Exception {
        String dekB64 = PasswordVaultCrypto.encodeBase64(dek);
        byte[] primarySalt = PasswordVaultCrypto.generateSalt();
        String primarySaltB64 = PasswordVaultCrypto.encodeBase64(primarySalt);

        byte[] primaryKek = PasswordVaultCrypto.deriveKey(wrapPassphrase, primarySalt);
        String wrappedDek;
        try {
            wrappedDek = PasswordVaultCrypto.encrypt(
                    primaryKek, buildAad(KEY_ENVELOPE_ID, ENVELOPE_ORIGIN), dekB64);
        } finally {
            Arrays.fill(primaryKek, (byte) 0);
        }

        // Preserve existing Recovery Key if already generated, otherwise create a new one
        String recoveryKey = mSecureStore.getSecret(SecureAuthStore.KEY_VAULT_RECOVERY_KEY);
        if (recoveryKey == null || recoveryKey.isEmpty()) {
            recoveryKey = generateRecoveryKey();
            mSecureStore.putSecret(SecureAuthStore.KEY_VAULT_RECOVERY_KEY, recoveryKey);
        }
        byte[] recSalt = PasswordVaultCrypto.generateSalt();
        String recSaltB64 = PasswordVaultCrypto.encodeBase64(recSalt);
        char[] recChars = recoveryKey.toCharArray();
        byte[] recKek = PasswordVaultCrypto.deriveKey(recChars, recSalt);
        Arrays.fill(recChars, '\0');
        String recWrappedDek;
        try {
            recWrappedDek = PasswordVaultCrypto.encrypt(
                    recKek, buildAad(KEY_ENVELOPE_ID, ENVELOPE_ORIGIN), dekB64);
        } finally {
            Arrays.fill(recKek, (byte) 0);
        }

        JSONObject envPayload = new JSONObject();
        envPayload.put("v", 2);
        envPayload.put("mode", mode);
        envPayload.put("wrappedDek", wrappedDek);
        envPayload.put("recoverySalt", recSaltB64);
        envPayload.put("recoveryWrappedDek", recWrappedDek);

        JSONObject rec = new JSONObject();
        rec.put("id", KEY_ENVELOPE_ID);
        rec.put("origin", ENVELOPE_ORIGIN);
        rec.put("ciphertext", envPayload.toString());
        rec.put("salt", primarySaltB64);
        rec.put("deleted", 0);
        rec.put("updated_at", System.currentTimeMillis());

        JSONArray arr = loadRawEntries();
        int idx = -1;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && KEY_ENVELOPE_ID.equals(o.optString("id", ""))) {
                idx = i;
                break;
            }
        }
        if (idx >= 0) {
            arr.put(idx, rec);
        } else {
            arr.put(rec);
        }
        saveRawEntries(arr);
        CloudSyncManager.getInstance(mContext).markPasswordsDirty();
    }

    private static String generateRecoveryKey() {
        StringBuilder sb = new StringBuilder("BR");
        for (int g = 0; g < 4; g++) {
            sb.append('-');
            for (int c = 0; c < 4; c++) {
                sb.append(RECOVERY_ALPHABET.charAt(RNG.nextInt(RECOVERY_ALPHABET.length())));
            }
        }
        return sb.toString();
    }

    private static JSONObject findEnvelopeRecord(JSONArray arr) {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && KEY_ENVELOPE_ID.equals(o.optString("id", ""))
                    && o.optInt("deleted", 0) == 0 && !o.optString("ciphertext", "").isEmpty()) {
                return o;
            }
        }
        return null;
    }

    private byte[] getUnlockedKeyBytes() {
        String keyB64 = mSecureStore.getSecret(SecureAuthStore.KEY_VAULT_WRAPPED_KEY);
        if (keyB64 == null || keyB64.isEmpty()) return null;
        try {
            return PasswordVaultCrypto.decodeBase64(keyB64);
        } catch (Exception e) {
            return null;
        }
    }

    private String getOrCreateSaltB64() {
        String salt = mPrefs.getString(KEY_SALT, null);
        if (salt == null || salt.isEmpty()) {
            salt = PasswordVaultCrypto.encodeBase64(PasswordVaultCrypto.generateSalt());
            mPrefs.edit().putString(KEY_SALT, salt).apply();
        }
        return salt;
    }

    public synchronized boolean saveCredential(String origin, String username, String password) {
        String normOrigin = normalizeOrigin(origin);
        if (normOrigin == null || password == null || password.isEmpty()) return false;
        String safeUser = username != null ? username.trim() : "";

        if (!isVaultUnlocked() && !ensureLocalUnlocked()) return false;
        byte[] key = getUnlockedKeyBytes();
        if (key == null) return false;
        try {
            String saltB64 = getOrCreateSaltB64();
            JSONArray arr = loadRawEntries();
            long now = System.currentTimeMillis();

            String existingId = null;
            int existingIdx = -1;
            int activeCount = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || o.optInt("deleted", 0) != 0) continue;
                String id = o.optString("id", "");
                if (isInternalId(id)) continue;
                activeCount++;
                if (normOrigin.equals(o.optString("origin", ""))) {
                    String plain = PasswordVaultCrypto.decrypt(
                            key, buildAad(id, normOrigin), o.optString("ciphertext", ""));
                    if (plain != null) {
                        JSONObject pObj = new JSONObject(plain);
                        if (safeUser.equals(pObj.optString("u", ""))) {
                            existingId = id;
                            existingIdx = i;
                        }
                    }
                }
            }

            if (existingId == null && activeCount >= MAX_CREDENTIALS) {
                return false;
            }

            String id = existingId != null ? existingId : ("pw_" + UUID.randomUUID().toString());
            JSONObject secretJson = new JSONObject();
            secretJson.put("u", safeUser);
            secretJson.put("p", password);

            String ciphertext = PasswordVaultCrypto.encrypt(key, buildAad(id, normOrigin), secretJson.toString());

            JSONObject record = new JSONObject();
            record.put("id", id);
            record.put("origin", normOrigin);
            record.put("ciphertext", ciphertext);
            record.put("salt", saltB64);
            record.put("deleted", 0);
            record.put("updated_at", now);

            if (existingIdx >= 0) {
                arr.put(existingIdx, record);
            } else {
                arr.put(record);
            }
            saveRawEntries(arr);
            CloudSyncManager.getInstance(mContext).markPasswordsDirty();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "saveCredential failed", e);
            return false;
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public synchronized List<Credential> getCredentialsForOrigin(String urlOrOrigin) {
        String normOrigin = normalizeOrigin(urlOrOrigin);
        if (normOrigin == null) return Collections.emptyList();
        byte[] key = getUnlockedKeyBytes();
        if (key == null) return Collections.emptyList();

        List<Credential> out = new ArrayList<>();
        try {
            JSONArray arr = loadRawEntries();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || o.optInt("deleted", 0) != 0) continue;
                String id = o.optString("id", "");
                if (isInternalId(id)) continue;
                if (!normOrigin.equals(o.optString("origin", ""))) continue;
                String plain = PasswordVaultCrypto.decrypt(key, buildAad(id, normOrigin),
                        o.optString("ciphertext", ""));
                if (plain != null) {
                    JSONObject pObj = new JSONObject(plain);
                    out.add(new Credential(id, normOrigin,
                            pObj.optString("u", ""),
                            pObj.optString("p", ""),
                            o.optLong("updated_at", 0L)));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "getCredentialsForOrigin error", e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
        return out;
    }

    public synchronized List<Credential> getAllCredentials() {
        byte[] key = getUnlockedKeyBytes();
        if (key == null) return Collections.emptyList();

        List<Credential> out = new ArrayList<>();
        try {
            JSONArray arr = loadRawEntries();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || o.optInt("deleted", 0) != 0) continue;
                String id = o.optString("id", "");
                if (isInternalId(id)) continue;
                String origin = o.optString("origin", "");
                String plain = PasswordVaultCrypto.decrypt(key, buildAad(id, origin),
                        o.optString("ciphertext", ""));
                if (plain != null) {
                    JSONObject pObj = new JSONObject(plain);
                    out.add(new Credential(id, origin,
                            pObj.optString("u", ""),
                            pObj.optString("p", ""),
                            o.optLong("updated_at", 0L)));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "getAllCredentials error", e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
        return out;
    }

    public synchronized void deleteCredential(String id) {
        if (id == null || isInternalId(id)) return;
        try {
            JSONArray arr = loadRawEntries();
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && id.equals(o.optString("id", ""))) {
                    o.put("ciphertext", "");
                    o.put("deleted", 1);
                    o.put("updated_at", now);
                    arr.put(i, o);
                    saveRawEntries(arr);
                    CloudSyncManager.getInstance(mContext).markPasswordsDirty();
                    return;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "deleteCredential error", e);
        }
    }

    public synchronized JSONArray collectForSync() {
        JSONArray src = loadRawEntries();
        JSONArray out = new JSONArray();
        for (int i = 0; i < src.length() && out.length() < 100; i++) {
            JSONObject o = src.optJSONObject(i);
            if (o != null) out.put(o);
        }
        return out;
    }

    public synchronized void applyRemotePasswords(JSONArray remote) {
        if (remote == null || remote.length() == 0) return;
        try {
            JSONArray local = loadRawEntries();
            for (int i = 0; i < remote.length(); i++) {
                JSONObject r = remote.optJSONObject(i);
                if (r == null) continue;
                String id = r.optString("id", "");
                if (id.isEmpty()) continue;

                int idx = -1;
                for (int j = 0; j < local.length(); j++) {
                    JSONObject l = local.optJSONObject(j);
                    if (l != null && id.equals(l.optString("id", ""))) {
                        idx = j;
                        break;
                    }
                }
                if (idx >= 0) {
                    long localTs = local.optJSONObject(idx).optLong("updated_at", 0L);
                    long remoteTs = r.optLong("updated_at", 0L);
                    if (remoteTs >= localTs) {
                        local.put(idx, r);
                    }
                } else {
                    local.put(r);
                }
            }
            saveRawEntries(local);
        } catch (Exception e) {
            Log.w(TAG, "applyRemotePasswords error", e);
        }
    }

    private JSONArray loadRawEntries() {
        String s = mPrefs.getString(KEY_ENTRIES, "[]");
        try {
            return new JSONArray(s);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void saveRawEntries(JSONArray arr) {
        mPrefs.edit().putString(KEY_ENTRIES, arr.toString()).apply();
    }
}
