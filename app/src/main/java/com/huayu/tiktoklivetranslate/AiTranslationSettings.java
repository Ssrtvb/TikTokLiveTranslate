package com.huayu.tiktoklivetranslate;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** LIVE translation settings. Secrets have their own encrypted store and never enter backups. */
final class AiTranslationSettings {
    static final String OPENAI = "openai";
    static final String RESPONSES = "openai_responses";
    static final String CLAUDE = "claude";
    static final String GEMINI = "gemini";
    static final int DEFAULT_TIMEOUT_SECONDS = 15;
    static final int MIN_TIMEOUT_SECONDS = 5;
    static final int MAX_TIMEOUT_SECONDS = 120;
    static final int MAX_PROMPT_LENGTH = 8000;
    static final String DEFAULT_PROMPT_TEMPLATE = "Translate this TikTok LIVE chat comment into {targetLanguage}. "
            + "Write a natural, concise chat translation that preserves the original meaning, tone, humor, slang, "
            + "emotion and degree of politeness or rudeness. Do not invent context, soften meaning, summarize, "
            + "answer questions or respond to the speaker. Keep names, numbers, URLs, emoji, @mentions, hashtags "
            + "and line breaks intact where possible. Use the requested language and script, including the "
            + "Simplified or Traditional Chinese variant when specified. If the comment is already in that "
            + "language and script, return it unchanged. Output only the translated comment, without labels, "
            + "explanations, extra quotes or Markdown wrappers.";
    private static final String KEY_ALIAS = "tiktoklivetranslate.liveTranslation.v1";
    private static final LinkedHashMap<String, Profile> PROFILES = new LinkedHashMap<>();
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static SharedPreferences preferences;
    private static boolean receive;
    private static boolean send;
    private static String receiveLanguage = "zh-Hans";
    private static String sendLanguage = "en";
    // null follows the incoming target; an explicit empty list allows every language.
    private static List<String> excludedReceiveLanguages;
    private static String selected = "";
    private static int concurrency = 2;
    private static String promptTemplate = DEFAULT_PROMPT_TEMPLATE;
    private static int timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
    private static String translationColor = "";

    private AiTranslationSettings() { }

    static synchronized void init(Context context) {
        if (preferences != null || context == null) return;
        preferences = context.getSharedPreferences("tlt_live_translation", Context.MODE_PRIVATE);
        receive = preferences.getBoolean("receive", false);
        send = preferences.getBoolean("send", false);
        receiveLanguage = language(preferences.getString("receive_language", "zh-Hans"), "zh-Hans");
        sendLanguage = language(preferences.getString("send_language", "en"), "en");
        excludedReceiveLanguages = readExcludedLanguages(preferences);
        concurrency = clampConcurrency(preferences.getInt("concurrency", 2));
        try { promptTemplate = normalizePrompt(preferences.getString("prompt_template", DEFAULT_PROMPT_TEMPLATE)); }
        catch (IllegalArgumentException ignored) { promptTemplate = DEFAULT_PROMPT_TEMPLATE; }
        timeoutSeconds = clampTimeoutSeconds(preferences.getInt("timeout_seconds", DEFAULT_TIMEOUT_SECONDS));
        try { translationColor = TranslationAppearance.normalizeColor(preferences.getString("translation_color", "")); }
        catch (IllegalArgumentException ignored) { translationColor = ""; }
        selected = preferences.getString("selected", "");
        try {
            JSONArray values = new JSONArray(preferences.getString("profiles", "[]"));
            for (int index = 0; index < values.length(); index++) {
                JSONObject value = values.getJSONObject(index);
                Profile profile = publicProfile(value);
                String secret = preferences.getString(secretKey(profile.id), "");
                String apiKey = "";
                if (!secret.isEmpty()) {
                    try { apiKey = decrypt(secret, profile.id); }
                    catch (Exception ignored) {
                        // A restored app backup cannot decrypt the old installation's key.
                        // Keep the public profile; its key must be entered again.
                    }
                }
                PROFILES.put(profile.id, profile.withKey(apiKey));
            }
        } catch (JSONException | IllegalArgumentException ignored) {
            PROFILES.clear();
        }
    }

    static synchronized boolean receiveEnabled() { return receive; }
    static synchronized boolean sendEnabled() { return send; }
    static synchronized String receiveLanguage() { return receiveLanguage; }
    static synchronized String sendLanguage() { return sendLanguage; }
    static synchronized List<String> excludedReceiveLanguages() {
        return excludedReceiveLanguages == null
                ? LiveTranslationLanguagePolicy.defaultsForTarget(receiveLanguage) : excludedReceiveLanguages;
    }
    static synchronized boolean excludedReceiveLanguagesDefault() { return excludedReceiveLanguages == null; }
    static synchronized int concurrency() { return concurrency; }
    static int clampConcurrency(int value) { return Math.max(1, Math.min(10, value)); }
    static synchronized String promptTemplate() { return promptTemplate; }
    static synchronized int timeoutSeconds() { return timeoutSeconds; }
    static synchronized String translationColor() { return translationColor; }
    static int clampTimeoutSeconds(int value) { return Math.max(MIN_TIMEOUT_SECONDS, Math.min(MAX_TIMEOUT_SECONDS, value)); }
    static synchronized RequestOptions requestOptions() { return new RequestOptions(promptTemplate, timeoutSeconds); }

    static void setPromptTemplate(String value) {
        String normalized = normalizePrompt(value);
        synchronized (AiTranslationSettings.class) {
            if (promptTemplate.equals(normalized)) return;
            store().edit().putString("prompt_template", normalized).apply();
            promptTemplate = normalized;
        }
        changed();
    }

    static void setTimeoutSeconds(int value) {
        int seconds = clampTimeoutSeconds(value);
        synchronized (AiTranslationSettings.class) {
            if (timeoutSeconds == seconds) return;
            store().edit().putInt("timeout_seconds", seconds).apply();
            timeoutSeconds = seconds;
        }
        changed();
    }

    static void setTranslationColor(String value) {
        String normalized = TranslationAppearance.normalizeColor(value);
        synchronized (AiTranslationSettings.class) {
            if (translationColor.equals(normalized)) return;
            store().edit().putString("translation_color", normalized).apply();
            translationColor = normalized;
        }
        changed();
    }

    private static String normalizePrompt(String value) {
        String text = value == null ? "" : value.trim();
        if (text.length() > MAX_PROMPT_LENGTH) throw new IllegalArgumentException("Translation prompt is too long");
        return text.isEmpty() ? DEFAULT_PROMPT_TEMPLATE : text;
    }

    static void setReceiveEnabled(boolean value) {
        synchronized (AiTranslationSettings.class) {
            if (receive == value) return;
            store().edit().putBoolean("receive", value).apply();
            receive = value;
        }
        changed();
    }

    static void setSendEnabled(boolean value) {
        synchronized (AiTranslationSettings.class) {
            if (send == value) return;
            store().edit().putBoolean("send", value).apply();
            send = value;
        }
        changed();
    }

    static void setReceiveLanguage(String value) { setLanguage(value, true); }
    static void setSendLanguage(String value) { setLanguage(value, false); }

    /** null restores the target-language default; an empty list explicitly excludes nothing. */
    static void setExcludedReceiveLanguages(List<String> values) {
        final List<String> normalized;
        try { normalized = values == null ? null : excludedLanguages(new JSONArray(values)); }
        catch (JSONException error) { throw new IllegalArgumentException("Choose supported languages", error); }
        synchronized (AiTranslationSettings.class) {
            if (java.util.Objects.equals(excludedReceiveLanguages, normalized)) return;
            SharedPreferences.Editor editor = store().edit();
            if (normalized == null) editor.remove("excluded_receive_languages");
            else editor.putString("excluded_receive_languages", new JSONArray(normalized).toString());
            editor.apply();
            excludedReceiveLanguages = normalized;
        }
        changed();
    }

    private static void setLanguage(String value, boolean receiving) {
        String normalized = language(value, "");
        if (normalized.isEmpty()) throw new IllegalArgumentException("Use a language code such as en or zh-Hans");
        synchronized (AiTranslationSettings.class) {
            if (normalized.equals(receiving ? receiveLanguage : sendLanguage)) return;
            store().edit().putString(receiving ? "receive_language" : "send_language", normalized).apply();
            if (receiving) receiveLanguage = normalized;
            else sendLanguage = normalized;
        }
        changed();
    }

    static void setConcurrency(int value) {
        int count = clampConcurrency(value);
        synchronized (AiTranslationSettings.class) {
            if (concurrency == count) return;
            store().edit().putInt("concurrency", count).apply();
            concurrency = count;
        }
        changed();
    }

    /** Restoring all module defaults also removes saved models and their encrypted credentials. */
    static void reset() {
        synchronized (AiTranslationSettings.class) {
            if (preferences != null && !preferences.edit().clear().commit()) {
                throw new IllegalStateException("Could not reset AI settings");
            }
            PROFILES.clear();
            receive = false;
            send = false;
            receiveLanguage = "zh-Hans";
            sendLanguage = "en";
            excludedReceiveLanguages = null;
            concurrency = 2;
            promptTemplate = DEFAULT_PROMPT_TEMPLATE;
            timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
            translationColor = "";
            selected = "";
        }
        changed();
    }

    static void listen(Runnable listener) { LISTENERS.addIfAbsent(listener); }
    static void unlisten(Runnable listener) { LISTENERS.remove(listener); }

    private static void changed() {
        for (Runnable listener : LISTENERS) {
            try { listener.run(); }
            catch (RuntimeException ignored) { /* One screen must not prevent other listeners. */ }
        }
    }

    static synchronized List<Profile> profiles() {
        return Collections.unmodifiableList(new ArrayList<>(PROFILES.values()));
    }

    static synchronized Profile active() { return PROFILES.get(selected); }

    static void select(String id) {
        synchronized (AiTranslationSettings.class) {
            if (!PROFILES.containsKey(id)) throw new IllegalArgumentException("Unknown AI profile");
            if (id.equals(selected)) return;
            store().edit().putString("selected", id).apply();
            selected = id;
        }
        changed();
    }

    static void save(Profile profile) {
        validate(profile);
        synchronized (AiTranslationSettings.class) {
            Map<String, Profile> next = new LinkedHashMap<>(PROFILES);
            next.put(profile.id, profile);
            String nextSelected = selected.isEmpty() || !next.containsKey(selected) ? profile.id : selected;
            try {
                SharedPreferences.Editor editor = store().edit()
                        .putString("profiles", publicProfiles(next.values()).toString())
                        .putString("selected", nextSelected);
                if (profile.apiKey.isEmpty()) editor.remove(secretKey(profile.id));
                else editor.putString(secretKey(profile.id), encrypt(profile.apiKey, profile.id));
                if (!editor.commit()) throw new IllegalStateException("Could not save AI settings");
            } catch (Exception error) {
                throw new IllegalStateException("Could not securely save AI settings", error);
            }
            PROFILES.clear();
            PROFILES.putAll(next);
            selected = nextSelected;
        }
        changed();
    }

    static void delete(String id) {
        synchronized (AiTranslationSettings.class) {
            if (!PROFILES.containsKey(id)) return;
            Map<String, Profile> next = new LinkedHashMap<>(PROFILES);
            next.remove(id);
            String nextSelected = id.equals(selected) ? (next.isEmpty() ? "" : next.keySet().iterator().next()) : selected;
            try {
                if (!store().edit().putString("profiles", publicProfiles(next.values()).toString())
                        .putString("selected", nextSelected).remove(secretKey(id)).commit()) {
                    throw new IllegalStateException("Could not save AI settings");
                }
            } catch (JSONException error) { throw new IllegalStateException("Could not save AI settings", error); }
            PROFILES.clear();
            PROFILES.putAll(next);
            selected = nextSelected;
        }
        changed();
    }

    /** A JSON string with public fields only, suitable for the module's settings backup. */
    static synchronized String exportPublic() {
        try {
            return new JSONObject().put("version", 1).put("receive", receive).put("send", send)
                    .put("receive_language", receiveLanguage).put("send_language", sendLanguage)
                    .put("excluded_receive_languages", excludedReceiveLanguages == null
                            ? JSONObject.NULL : new JSONArray(excludedReceiveLanguages))
                    .put("concurrency", concurrency).put("selected", selected)
                    .put("prompt_template", promptTemplate).put("timeout_seconds", timeoutSeconds)
                    .put("translation_color", translationColor)
                    .put("profiles", publicProfiles(PROFILES.values())).toString();
        } catch (JSONException error) { throw new IllegalStateException("Could not export AI settings", error); }
    }

    /** Restoring a different endpoint never borrows the previous profile's credential. */
    static boolean importPublic(String input) {
        try {
            JSONObject json = new JSONObject(input);
            if (json.optInt("version", 0) != 1) return false;
            JSONArray profiles = json.getJSONArray("profiles");
            LinkedHashMap<String, Profile> next = new LinkedHashMap<>();
            String toReceive = language(json.optString("receive_language", "zh-Hans"), "");
            String toSend = language(json.optString("send_language", "en"), "");
            if (toReceive.isEmpty() || toSend.isEmpty()) return false;
            List<String> excluded = json.isNull("excluded_receive_languages") ? null
                    : excludedLanguages(json.getJSONArray("excluded_receive_languages"));
            String prompt = normalizePrompt(json.isNull("prompt_template") ? DEFAULT_PROMPT_TEMPLATE : json.getString("prompt_template"));
            int seconds = clampTimeoutSeconds(json.optInt("timeout_seconds", DEFAULT_TIMEOUT_SECONDS));
            String color = TranslationAppearance.normalizeColor(json.isNull("translation_color") ? "" : json.getString("translation_color"));
            synchronized (AiTranslationSettings.class) {
                for (int index = 0; index < profiles.length(); index++) {
                    Profile profile = publicProfile(profiles.getJSONObject(index));
                    Profile previous = PROFILES.get(profile.id);
                    if (previous != null && previous.protocol.equals(profile.protocol)
                            && previous.baseUrl.equals(profile.baseUrl)) profile = profile.withKey(previous.apiKey);
                    if (next.put(profile.id, profile) != null) return false;
                }
                String nextSelected = json.optString("selected", "");
                if (!next.containsKey(nextSelected)) nextSelected = next.isEmpty() ? "" : next.keySet().iterator().next();
                int count = clampConcurrency(json.optInt("concurrency", 2));
                SharedPreferences.Editor editor = store().edit().clear()
                        .putString("profiles", publicProfiles(next.values()).toString()).putString("selected", nextSelected)
                        .putBoolean("receive", json.optBoolean("receive", false)).putBoolean("send", json.optBoolean("send", false))
                        .putString("receive_language", toReceive).putString("send_language", toSend).putInt("concurrency", count)
                        .putString("prompt_template", prompt).putInt("timeout_seconds", seconds).putString("translation_color", color);
                if (excluded != null) editor.putString("excluded_receive_languages", new JSONArray(excluded).toString());
                for (Profile profile : next.values()) if (!profile.apiKey.isEmpty()) {
                    editor.putString(secretKey(profile.id), encrypt(profile.apiKey, profile.id));
                }
                if (!editor.commit()) return false;
                PROFILES.clear();
                PROFILES.putAll(next);
                selected = nextSelected;
                receive = json.optBoolean("receive", false);
                send = json.optBoolean("send", false);
                receiveLanguage = toReceive;
                sendLanguage = toSend;
                excludedReceiveLanguages = excluded;
                concurrency = count;
                promptTemplate = prompt;
                timeoutSeconds = seconds;
                translationColor = color;
            }
            changed();
            return true;
        } catch (Exception error) { return false; }
    }

    private static SharedPreferences store() {
        if (preferences == null) throw new IllegalStateException("AI settings are not initialized");
        return preferences;
    }

    private static String language(String value, String fallback) {
        String tag = value == null ? "" : value.trim();
        return tag.matches("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*") ? tag : fallback;
    }

    /** Normalize legacy selections in memory; reading settings never rewrites saved preferences. */
    private static List<String> readExcludedLanguages(SharedPreferences values) {
        if (!values.contains("excluded_receive_languages")) return null;
        try {
            return excludedLanguages(new JSONArray(values.getString("excluded_receive_languages", "[]")));
        } catch (JSONException | IllegalArgumentException ignored) {
            return null; // Use the target-language default for malformed saved selections.
        }
    }

    private static List<String> excludedLanguages(JSONArray values) throws JSONException {
        if (values.length() > LiveTranslationLanguagePolicy.supportedCodes().size()) {
            throw new IllegalArgumentException("Choose supported languages");
        }
        List<String> selected = new ArrayList<>();
        for (int index = 0; index < values.length(); index++) {
            Object value = values.get(index);
            String code = value instanceof String
                    ? LiveTranslationLanguagePolicy.canonical((String) value) : "";
            if (code.isEmpty()) throw new IllegalArgumentException("Choose supported languages");
            if ("zh".equals(code)) {
                // The old generic Chinese option covered both scripts. Keep that coverage.
                if (!selected.contains("zh-Hans")) selected.add("zh-Hans");
                if (!selected.contains("zh-Hant")) selected.add("zh-Hant");
            } else if (!selected.contains(code)) selected.add(code);
        }
        List<String> normalized = new ArrayList<>();
        for (String code : LiveTranslationLanguagePolicy.supportedCodes()) {
            if (selected.contains(code)) normalized.add(code);
        }
        return Collections.unmodifiableList(normalized);
    }

    private static void validate(Profile profile) {
        if (profile == null || !profile.id.matches("[A-Za-z0-9_-]{1,128}") || profile.name.isEmpty()
                || profile.name.length() > 128 || profile.baseUrl.length() > 2048 || profile.model.isEmpty()
                || profile.model.length() > 256 || profile.apiKey.length() > 8192 || profile.userAgent.length() > 256
                || profile.apiKey.indexOf('\n') >= 0 || profile.apiKey.indexOf('\r') >= 0
                || profile.userAgent.chars().anyMatch(Character::isISOControl)
                || !Profile.validThinking(profile.thinking)
                || !profile.validThinkingOptions()
                || !(OPENAI.equals(profile.protocol) || RESPONSES.equals(profile.protocol)
                || CLAUDE.equals(profile.protocol) || GEMINI.equals(profile.protocol))) {
            throw new IllegalArgumentException("Invalid AI profile");
        }
        AiTranslationClient.endpoint(profile);
    }

    private static Profile publicProfile(JSONObject value) throws JSONException {
        Profile profile = new Profile(value.getString("id"), value.getString("name"), value.getString("protocol"),
                value.getString("base_url"), value.getString("model"), "",
                value.optString("thinking", "auto"), value.optString("user_agent", ""),
                value.optBoolean("thinking_enabled", true), value.optString("custom_thinking", ""),
                value.optString("thinking_format", "auto"), value.optString("thinking_enabled_json", "{}"),
                value.optString("thinking_disabled_json", "{}"));
        validate(profile);
        return profile;
    }

    private static JSONArray publicProfiles(Iterable<Profile> profiles) throws JSONException {
        JSONArray values = new JSONArray();
        for (Profile profile : profiles) values.put(new JSONObject().put("id", profile.id).put("name", profile.name)
                .put("protocol", profile.protocol).put("base_url", profile.baseUrl).put("model", profile.model)
                .put("thinking", profile.thinking).put("user_agent", profile.userAgent)
                .put("thinking_enabled", profile.thinkingEnabled).put("custom_thinking", profile.customThinking)
                .put("thinking_format", profile.thinkingFormat).put("thinking_enabled_json", profile.thinkingEnabledJson)
                .put("thinking_disabled_json", profile.thinkingDisabledJson));
        return values;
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

    /** Immutable settings captured before a request enters the queue. Appearance is deliberately excluded. */
    static final class RequestOptions {
        final String promptTemplate;
        final int timeoutSeconds;

        RequestOptions(String promptTemplate, int timeoutSeconds) {
            this.promptTemplate = normalizePrompt(promptTemplate);
            this.timeoutSeconds = clampTimeoutSeconds(timeoutSeconds);
        }

        long timeoutMillis() { return timeoutSeconds * 1000L; }

        String fingerprint() {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                digest.update((Integer.toString(timeoutSeconds) + ':').getBytes(StandardCharsets.US_ASCII));
                byte[] hash = digest.digest(promptTemplate.getBytes(StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder();
                for (byte value : hash) hex.append(Character.forDigit((value >>> 4) & 15, 16)).append(Character.forDigit(value & 15, 16));
                return hex.toString();
            } catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
        }
    }

    static final class Profile {
        static final String THINKING_AUTO = "auto";
        static final String THINKING_LOW = "low";
        static final String THINKING_MEDIUM = "medium";
        static final String THINKING_HIGH = "high";
        static final String THINKING_XHIGH = "xhigh";
        static final String THINKING_MAX = "max";
        static final String THINKING_CUSTOM = "custom";
        final String id, name, protocol, baseUrl, model, apiKey, thinking, userAgent;
        final boolean thinkingEnabled;
        final String customThinking, thinkingFormat, thinkingEnabledJson, thinkingDisabledJson;

        Profile(String id, String name, String protocol, String baseUrl, String model, String apiKey) {
            this(id, name, protocol, baseUrl, model, apiKey, THINKING_AUTO, "");
        }

        Profile(String id, String name, String protocol, String baseUrl, String model, String apiKey,
                String thinking, String userAgent) {
            this(id, name, protocol, baseUrl, model, apiKey, thinking, userAgent, true, "", "auto", "{}", "{}");
        }

        Profile(String id, String name, String protocol, String baseUrl, String model, String apiKey,
                String thinking, String userAgent, boolean thinkingEnabled, String customThinking,
                String thinkingFormat, String thinkingEnabledJson, String thinkingDisabledJson) {
            this.id = clean(id);
            this.name = clean(name);
            this.protocol = clean(protocol);
            this.baseUrl = clean(baseUrl);
            this.model = clean(model);
            this.apiKey = clean(apiKey);
            this.thinking = clean(thinking).toLowerCase(java.util.Locale.ROOT);
            this.userAgent = clean(userAgent);
            this.thinkingEnabled = thinkingEnabled;
            this.customThinking = clean(customThinking);
            this.thinkingFormat = clean(thinkingFormat);
            this.thinkingEnabledJson = clean(thinkingEnabledJson);
            this.thinkingDisabledJson = clean(thinkingDisabledJson);
        }

        private Profile withKey(String value) {
            return new Profile(id, name, protocol, baseUrl, model, value, thinking, userAgent,
                    thinkingEnabled, customThinking, thinkingFormat, thinkingEnabledJson, thinkingDisabledJson);
        }

        private static boolean validThinking(String value) {
            return THINKING_AUTO.equals(value) || THINKING_LOW.equals(value)
                    || THINKING_MEDIUM.equals(value) || THINKING_HIGH.equals(value)
                    || THINKING_XHIGH.equals(value) || THINKING_MAX.equals(value) || THINKING_CUSTOM.equals(value);
        }

        private boolean validThinkingOptions() {
            if (!customThinking.isEmpty() && !customThinking.matches("[A-Za-z0-9._-]{1,64}")) return false;
            if (THINKING_CUSTOM.equals(thinking) && customThinking.isEmpty()) return false;
            if (!("auto".equals(thinkingFormat) || "openai_chat_completions".equals(thinkingFormat)
                    || "openai_responses".equals(thinkingFormat) || "deepseek".equals(thinkingFormat)
                    || "anthropic".equals(thinkingFormat) || "dashscope".equals(thinkingFormat)
                    || "custom_json".equals(thinkingFormat))) return false;
            return validJson(thinkingEnabledJson) && validJson(thinkingDisabledJson);
        }

        private static boolean validJson(String raw) {
            if (raw.length() > 8192) return false;
            try {
                JSONObject fields = new JSONObject(raw);
                java.util.Iterator<String> keys = fields.keys();
                while (keys.hasNext()) if (AiTranslationClient.protectedField(keys.next())) return false;
                return true;
            }
            catch (JSONException invalid) { return false; }
        }

        /** Credential changes invalidate caches without making the credential a cache key. */
        String fingerprint() {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                for (String value : new String[]{id, protocol, baseUrl, model, apiKey, thinking, userAgent,
                        Boolean.toString(thinkingEnabled), customThinking, thinkingFormat,
                        thinkingEnabledJson, thinkingDisabledJson}) {
                    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                    digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
                    digest.update((byte) ':');
                    digest.update(bytes);
                }
                StringBuilder hex = new StringBuilder();
                for (byte value : digest.digest()) hex.append(Character.forDigit((value >>> 4) & 15, 16)).append(Character.forDigit(value & 15, 16));
                return hex.toString();
            } catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
        }

        boolean ready() {
            return !model.isEmpty() && (OPENAI.equals(protocol) || RESPONSES.equals(protocol) || !apiKey.isEmpty());
        }

        private static String clean(String value) { return value == null ? "" : value.trim(); }
    }
}
