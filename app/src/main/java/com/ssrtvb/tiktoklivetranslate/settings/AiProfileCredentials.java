package com.ssrtvb.tiktoklivetranslate.settings;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The profile ID scopes each key to its existing preferences entry and Keystore data. */
final class AiProfileCredentials {
    private static final String KEY_ALIAS = "tiktoklivetranslate.liveTranslation.v1";

    private AiProfileCredentials() { }

    private static String credentialId(String id, boolean speech) {
        return speech ? "speech." + id : id;
    }

    static String read(SharedPreferences preferences, String profileId, boolean speech) {
        String id = credentialId(profileId, speech);
        return readEncrypted(preferences.getString(secretKey(id), ""), id);
    }

    static String readLegacySpeech(SharedPreferences preferences) {
        return readEncrypted(preferences.getString("speech_api_key_encrypted", ""), "speech_api");
    }

    private static String readEncrypted(String encrypted, String id) {
        if (encrypted.isEmpty()) return "";
        try { return decrypt(encrypted, id); }
        catch (Exception ignored) { return ""; } // A restored device may lack the original Keystore key.
    }

    static void write(SharedPreferences.Editor editor, String profileId, boolean speech, String key) throws Exception {
        String id = credentialId(profileId, speech);
        if (key.isEmpty()) editor.remove(secretKey(id));
        else editor.putString(secretKey(id), encrypt(key, id));
    }

    private static String secretKey(String id) { return "secret." + id; }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY_ALIAS)) return (SecretKey) store.getKey(KEY_ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    private static String encrypt(String plaintext, String id) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + "." + Base64.encodeToString(encrypted, Base64.NO_WRAP);
    }

    private static String decrypt(String encrypted, String id) throws Exception {
        String[] parts = encrypted.split("\\.", -1);
        if (parts.length != 2) throw new IllegalArgumentException("Invalid encrypted key");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
}
