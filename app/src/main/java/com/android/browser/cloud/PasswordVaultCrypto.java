package com.android.browser.cloud;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure-Java zero-knowledge cryptography for the Browser Revived password vault.
 * - PBKDF2-HMAC-SHA256 implemented via HmacSHA256 (identical across Android API 23..34+).
 * - AES-256-GCM with fresh 12-byte random IV per encryption and AAD binding.
 */
public final class PasswordVaultCrypto {
    public static final int PBKDF2_ITERATIONS = 150_000;
    private static final int KEY_BYTES = 32; // AES-256
    private static final int SALT_BYTES = 16;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private static final SecureRandom RNG = new SecureRandom();

    private PasswordVaultCrypto() {}

    public static byte[] generateSalt() {
        byte[] salt = new byte[SALT_BYTES];
        RNG.nextBytes(salt);
        return salt;
    }

    public static String encodeBase64(byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    public static byte[] decodeBase64(String b64) {
        return Base64.decode(b64, Base64.NO_WRAP);
    }

    /**
     * Derives a 256-bit AES key from passphrase + salt using PBKDF2-HMAC-SHA256 (RFC 2898).
     * Works identically on Android 6.0 (API 23) through Android 14+ (API 34).
     */
    public static byte[] deriveKey(char[] passphrase, byte[] salt) throws Exception {
        byte[] passBytes = new String(passphrase).getBytes(StandardCharsets.UTF_8);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(passBytes, "HmacSHA256"));

            // Only 1 block (32 bytes = SHA-256 output size) needed for AES-256
            byte[] saltAndIndex = new byte[salt.length + 4];
            System.arraycopy(salt, 0, saltAndIndex, 0, salt.length);
            saltAndIndex[salt.length] = 0;
            saltAndIndex[salt.length + 1] = 0;
            saltAndIndex[salt.length + 2] = 0;
            saltAndIndex[salt.length + 3] = 1;

            byte[] u = mac.doFinal(saltAndIndex);
            byte[] out = Arrays.copyOf(u, KEY_BYTES);
            for (int i = 1; i < PBKDF2_ITERATIONS; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < KEY_BYTES; j++) {
                    out[j] ^= u[j];
                }
            }
            Arrays.fill(u, (byte) 0);
            Arrays.fill(saltAndIndex, (byte) 0);
            return out;
        } finally {
            Arrays.fill(passBytes, (byte) 0);
        }
    }

    /**
     * Encrypts plaintext with AES-256-GCM, a fresh 12-byte IV, and AAD binding.
     * Output: Base64(IV[12] || ciphertext || tag[16]).
     */
    public static String encrypt(byte[] key, String aad, String plaintext) throws Exception {
        byte[] iv = new byte[GCM_IV_BYTES];
        RNG.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(GCM_TAG_BITS, iv));
        if (aad != null && !aad.isEmpty()) {
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        }
        byte[] plainBytes = plaintext.getBytes(StandardCharsets.UTF_8);
        try {
            byte[] ct = cipher.doFinal(plainBytes);
            byte[] combined = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ct, 0, combined, iv.length, ct.length);
            return encodeBase64(combined);
        } finally {
            Arrays.fill(plainBytes, (byte) 0);
        }
    }

    /**
     * Decrypts Base64(IV[12] || ciphertext || tag[16]) with AES-256-GCM and verifies AAD.
     * Returns null if decryption or authentication fails (wrong passphrase or tampered).
     */
    public static String decrypt(byte[] key, String aad, String b64) {
        if (key == null || b64 == null || b64.isEmpty()) return null;
        try {
            byte[] combined = decodeBase64(b64);
            if (combined.length <= GCM_IV_BYTES + 16) return null;
            byte[] iv = new byte[GCM_IV_BYTES];
            byte[] ct = new byte[combined.length - GCM_IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, GCM_IV_BYTES);
            System.arraycopy(combined, GCM_IV_BYTES, ct, 0, ct.length);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, iv));
            if (aad != null && !aad.isEmpty()) {
                cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            }
            byte[] plain = cipher.doFinal(ct);
            try {
                return new String(plain, StandardCharsets.UTF_8);
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
        } catch (Exception e) {
            return null;
        }
    }
}
