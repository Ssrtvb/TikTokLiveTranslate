package com.ssrtvb.tiktoklivetranslate.settings;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Password-protected settings backups using PBKDF2 and AES-GCM authenticated encryption. */
public final class SecureSettingsBackup {
    // The encoded envelope needs room for Base64, its metadata and the authentication tag.
    public static final int MAX_FILE_BYTES = AiTranslationSettings.MAX_BACKUP_BYTES * 2;
    private static final String FORMAT = "tlt-secure-backup";
    private static final String KDF = "PBKDF2WithHmacSHA256";
    private static final int VERSION = 1;
    private static final int ITERATIONS = 120_000;
    private static final int KEY_BITS = 256;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int TAG_BYTES = 16;

    private SecureSettingsBackup() { }

    public static String encrypt(String settingsJson, char[] password) throws GeneralSecurityException, JSONException {
        validatePassword(password);
        if (settingsJson == null || settingsJson.length() > AiTranslationSettings.MAX_BACKUP_BYTES) {
            throw new GeneralSecurityException("Invalid backup size");
        }
        byte[] plaintext = settingsJson.getBytes(StandardCharsets.UTF_8);
        try {
            if (plaintext.length > AiTranslationSettings.MAX_BACKUP_BYTES) {
                throw new GeneralSecurityException("Backup is too large");
            }
            SecureRandom random = new SecureRandom();
            byte[] salt = new byte[SALT_BYTES];
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(salt);
            random.nextBytes(iv);
            byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, password, salt, iv).doFinal(plaintext);
            return new JSONObject().put("format", FORMAT).put("version", VERSION)
                    .put("kdf", KDF).put("iterations", ITERATIONS)
                    .put("salt", encode(salt)).put("iv", encode(iv)).put("ciphertext", encode(ciphertext)).toString();
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    public static boolean isEnvelope(String value) {
        try {
            envelope(value);
            return true;
        } catch (JSONException | GeneralSecurityException ignored) {
            return false;
        }
    }

    private static JSONObject envelope(String input) throws JSONException, GeneralSecurityException {
        JSONObject json = AiSettingsBackup.parseDocument(input, MAX_FILE_BYTES);
        if (!FORMAT.equals(json.opt("format")) || !KDF.equals(json.opt("kdf"))
                || AiSettingsBackup.backupInt(json, "version", 0) != VERSION
                || AiSettingsBackup.backupInt(json, "iterations", 0) != ITERATIONS
                || !(json.opt("salt") instanceof String) || !(json.opt("iv") instanceof String)
                || !(json.opt("ciphertext") instanceof String) || json.has("profiles")) {
            throw new GeneralSecurityException("Unsupported secure backup");
        }
        return json;
    }

    public static String decrypt(String encryptedJson, char[] password) throws GeneralSecurityException, JSONException {
        validatePassword(password);
        JSONObject envelope = envelope(encryptedJson);
        byte[] salt = decode(envelope.getString("salt"), SALT_BYTES);
        byte[] iv = decode(envelope.getString("iv"), IV_BYTES);
        byte[] ciphertext = decode(envelope.getString("ciphertext"), 0);
        if (ciphertext.length < TAG_BYTES || ciphertext.length > AiTranslationSettings.MAX_BACKUP_BYTES + TAG_BYTES) {
            throw new GeneralSecurityException("Invalid backup size");
        }
        byte[] plaintext = cipher(Cipher.DECRYPT_MODE, password, salt, iv).doFinal(ciphertext);
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(plaintext)).toString();
        } catch (CharacterCodingException error) {
            throw new GeneralSecurityException("Invalid backup text");
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private static Cipher cipher(int mode, char[] password, byte[] salt, byte[] iv) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, KEY_BITS);
        byte[] keyBytes = null;
        try {
            keyBytes = SecretKeyFactory.getInstance(KDF).generateSecret(spec).getEncoded();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(TAG_BYTES * 8, iv));
            return cipher;
        } finally {
            spec.clearPassword();
            if (keyBytes != null) Arrays.fill(keyBytes, (byte) 0);
        }
    }

    public static boolean validPasswordLength(int length) { return length >= 6 && length <= 256; }

    private static void validatePassword(char[] password) throws GeneralSecurityException {
        if (password == null || !validPasswordLength(password.length)) {
            throw new GeneralSecurityException("Password must contain 6 to 256 characters");
        }
    }

    private static String encode(byte[] data) { return Base64.getEncoder().encodeToString(data); }

    private static byte[] decode(String value, int exactLength) throws GeneralSecurityException {
        try {
            byte[] decoded = Base64.getDecoder().decode(value);
            if (exactLength > 0 && decoded.length != exactLength) throw new GeneralSecurityException("Invalid backup encoding");
            return decoded;
        } catch (IllegalArgumentException error) {
            throw new GeneralSecurityException("Invalid backup encoding");
        }
    }
}
