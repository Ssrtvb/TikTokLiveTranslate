package com.ssrtvb.tiktoklivetranslate.settings;

import android.content.SharedPreferences;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.Profile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.ssrtvb.tiktoklivetranslate.settings.AiProfileStore.legacySpeech;
import static com.ssrtvb.tiktoklivetranslate.settings.AiProfileStore.publicProfile;
import static com.ssrtvb.tiktoklivetranslate.settings.AiProfileStore.publicProfiles;
import static com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.*;

/** Parse and validate the entire backup before replacing any settings on disk or in memory. */
final class AiSettingsBackup {
    final String selected;
    final String selectedSend;
    final boolean receive;
    final boolean send;
    final boolean replySuggestion;
    final boolean backTranslation;
    final boolean quickTone;
    final boolean composerLanguageShortcut;
    final String commentScope;
    final boolean manualTranslation;
    final boolean manualRetry;
    final boolean retranslation;
    final boolean copyTranslation;
    final boolean audioCaptions;
    final CaptionOptions captions;
    final String selectedSpeech;
    final String selectedCaption;
    final boolean animatedTranslation;
    final boolean revealAfterComplete;
    final int revealDurationMillis;
    final boolean revealByCharacter;
    final int displayRecordLimit;
    final String displayRetentionMode;
    final boolean translateOwnComments;
    final String receiveLanguage;
    final String sendLanguage;
    final List<String> excludedReceiveLanguages;
    final int concurrency;
    final String promptTemplate;
    final int timeoutSeconds;
    final String translationColor;
    final int translationTextSizePercent;
    final boolean autoRetryEnabled;
    final int autoRetryCount;
    final Map<String, Profile> profiles;
    final Map<String, Profile> speechProfiles;

    AiSettingsBackup(String input, boolean fullBackup) throws JSONException {
        if (input == null || input.isEmpty() || input.length() > MAX_BACKUP_BYTES
                || input.getBytes(StandardCharsets.UTF_8).length > MAX_BACKUP_BYTES) throw new JSONException("Invalid settings backup");
        JSONTokener source = new JSONTokener(input);
        Object value = source.nextValue();
        if (!(value instanceof JSONObject) || source.nextClean() != 0) throw new JSONException("Invalid settings backup");
        JSONObject json = (JSONObject) value;
        int version = backupInt(json, "version", 0);
        if (version != (fullBackup ? 2 : 1)) throw new JSONException("Invalid settings backup");
        profiles = importProfiles(json.getJSONArray("profiles"), fullBackup, false);
        speechProfiles = importProfiles(json.has("speech_profiles") ? json.getJSONArray("speech_profiles")
                : new JSONArray(), fullBackup, true);
        String legacyKey = backupString(json, "speech_api_key", "");
        if (legacyKey.length() > 8192 || legacyKey.chars().anyMatch(Character::isISOControl)) throw new JSONException("Invalid settings backup");
        if (!json.has("speech_profiles") && json.has("speech_api_base_url")) {
            Profile legacy = legacySpeech(backupString(json, "speech_api_base_url", ""),
                    backupString(json, "speech_model", ""), fullBackup ? legacyKey : "");
            speechProfiles.put(legacy.id, legacy);
        }
        selectedSpeech = selectedOrFirst(speechProfiles, backupString(json, "selected_speech", ""));
        String captionId = backupString(json, "selected_caption", "");
        selectedCaption = profiles.containsKey(captionId) ? captionId : "";
        receiveLanguage = language(backupString(json, "receive_language", "zh-Hans"), "");
        sendLanguage = language(backupString(json, "send_language", "en"), "");
        if (receiveLanguage.isEmpty() || sendLanguage.isEmpty()) throw new JSONException("Invalid settings backup");
        excludedReceiveLanguages = json.isNull("excluded_receive_languages") ? null
                : excludedLanguages(json.getJSONArray("excluded_receive_languages"));
        promptTemplate = normalizeStoredPrompt(json.isNull("prompt_template") ? DEFAULT_PROMPT_TEMPLATE
                : backupString(json, "prompt_template", DEFAULT_PROMPT_TEMPLATE));
        timeoutSeconds = clampTimeoutSeconds(backupInt(json, "timeout_seconds", DEFAULT_TIMEOUT_SECONDS));
        translationColor = TranslationAppearance.normalizeColor(json.isNull("translation_color") ? ""
                : backupString(json, "translation_color", ""));
        translationTextSizePercent = backupInt(json, "translation_text_size_percent", DEFAULT_TRANSLATION_TEXT_SIZE_PERCENT);
        validateTranslationTextSizePercent(translationTextSizePercent);
        autoRetryEnabled = backupBoolean(json, "auto_retry_enabled", true);
        autoRetryCount = backupInt(json, "auto_retry_count", DEFAULT_AUTO_RETRY_COUNT);
        validateAutoRetryCount(autoRetryCount);
        receive = backupBoolean(json, "receive", false);
        send = backupBoolean(json, "send", false);
        replySuggestion = backupBoolean(json, "reply_suggestion", true);
        backTranslation = backupBoolean(json, "back_translation", true);
        quickTone = backupBoolean(json, "quick_tone", true);
        composerLanguageShortcut = backupBoolean(json, "composer_language_shortcut_enabled", true);
        commentScope = backupString(json, "comment_scope", "all");
        if (!validScope(commentScope)) throw new JSONException("Invalid comment scope");
        manualTranslation = backupBoolean(json, "manual_translation_enabled", true) || "manual".equals(commentScope);
        manualRetry = backupBoolean(json, "manual_retry_enabled", true);
        retranslation = backupBoolean(json, "retranslation_enabled", true);
        copyTranslation = backupBoolean(json, "copy_translation_enabled", true);
        captions = new CaptionOptions(json.has("caption_options")
                ? json.getJSONObject("caption_options") : new JSONObject(), backupBoolean(json, "translate_captions", true));
        audioCaptions = backupBoolean(json, "audio_captions_enabled", false);
        animatedTranslation = backupBoolean(json, "animated_translation", true);
        revealAfterComplete = backupBoolean(json, "reveal_after_complete", false);
        revealByCharacter = backupBoolean(json, "reveal_by_character", false);
        translateOwnComments = backupBoolean(json, "translate_own_comments", false);
        revealDurationMillis = backupInt(json, "reveal_duration_ms", DEFAULT_REVEAL_DURATION_MILLIS);
        validateRevealDuration(revealDurationMillis);
        displayRecordLimit = backupInt(json, "display_record_limit", DEFAULT_DISPLAY_RECORD_LIMIT);
        validateDisplayRecordLimit(displayRecordLimit);
        displayRetentionMode = backupString(json, "display_retention_mode", DISPLAY_RETENTION_CLEAR_ON_EXIT);
        validateDisplayRetentionMode(displayRetentionMode);
        concurrency = clampConcurrency(backupInt(json, "concurrency", 2));
        String selectedProfile = backupString(json, "selected", "");
        String selectedSendProfile = backupString(json, "selected_send", "");
        selected = selectedOrFirst(profiles, selectedProfile);
        selectedSend = profiles.containsKey(selectedSendProfile) ? selectedSendProfile : "";
    }

    // Credential-free snapshots retain keys only when the endpoint and protocol still match.
    void preserveKeys(Map<String, Profile> local, Map<String, Profile> localSpeech) {
        restoreLocalKeys(profiles, local);
        restoreLocalKeys(speechProfiles, localSpeech);
    }

    boolean commit(SharedPreferences preferences) throws Exception {
        SharedPreferences.Editor editor = preferences.edit().clear()
                .putString("profiles", publicProfiles(profiles.values()).toString()).putString("selected", selected)
                .putString("selected_send", selectedSend)
                .putBoolean("receive", receive).putBoolean("send", send)
                .putBoolean("reply_suggestion", replySuggestion)
                .putBoolean("back_translation", backTranslation)
                .putBoolean("quick_tone", quickTone)
                .putBoolean("composer_language_shortcut_enabled", composerLanguageShortcut)
                .putString("comment_scope", commentScope)
                .putBoolean("manual_translation_enabled", manualTranslation)
                .putBoolean("manual_retry_enabled", manualRetry)
                .putBoolean("retranslation_enabled", retranslation).putBoolean("copy_translation_enabled", copyTranslation)
                .putBoolean("audio_captions_enabled", audioCaptions).putString("caption_options", captions.json().toString())
                .putString("speech_profiles", publicProfiles(speechProfiles.values()).toString())
                .putString("selected_speech", selectedSpeech).putString("selected_caption", selectedCaption)
                .putBoolean("animated_translation", animatedTranslation)
                .putBoolean("reveal_after_complete", revealAfterComplete).putInt("reveal_duration_ms", revealDurationMillis)
                .putBoolean("reveal_by_character", revealByCharacter).putInt("display_record_limit", displayRecordLimit)
                .putString("display_retention_mode", displayRetentionMode)
                .putBoolean("translate_own_comments", translateOwnComments)
                .putString("receive_language", receiveLanguage).putString("send_language", sendLanguage).putInt("concurrency", concurrency)
                .putString("prompt_template", promptTemplate).putInt("timeout_seconds", timeoutSeconds).putString("translation_color", translationColor)
                .putInt("translation_text_size_percent", translationTextSizePercent)
                .putBoolean("auto_retry_enabled", autoRetryEnabled).putInt("auto_retry_count", autoRetryCount);
        if (excludedReceiveLanguages != null) editor.putString("excluded_receive_languages", new JSONArray(excludedReceiveLanguages).toString());
        for (Profile profile : profiles.values()) AiProfileCredentials.write(editor, profile.id, false, profile.apiKey);
        for (Profile profile : speechProfiles.values()) AiProfileCredentials.write(editor, profile.id, true, profile.apiKey);
        return editor.commit();
    }

    // Imported files must contain the expected types; org.json's opt methods would
    // silently replace malformed fields with defaults and overwrite valid settings.
    static String backupString(JSONObject json, String name, String fallback) throws JSONException {
        if (!json.has(name)) return fallback;
        Object value = json.get(name);
        if (!(value instanceof String)) throw new JSONException("Expected text: " + name);
        return (String) value;
    }

    static boolean backupBoolean(JSONObject json, String name, boolean fallback) throws JSONException {
        if (!json.has(name)) return fallback;
        Object value = json.get(name);
        if (!(value instanceof Boolean)) throw new JSONException("Expected boolean: " + name);
        return (Boolean) value;
    }

    static int backupInt(JSONObject json, String name, int fallback) throws JSONException {
        if (!json.has(name)) return fallback;
        Object value = json.get(name);
        if (!(value instanceof Number) || ((Number) value).doubleValue() != ((Number) value).intValue()) {
            throw new JSONException("Expected integer: " + name);
        }
        return ((Number) value).intValue();
    }

    private static Map<String, Profile> importProfiles(JSONArray entries, boolean full, boolean speech) throws JSONException {
        Map<String, Profile> profiles = new LinkedHashMap<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject fields = entries.getJSONObject(i);
            Profile profile = backupProfile(fields);
            if (full) {
                String key = backupString(fields, "api_key", "");
                if (!fields.has("api_key") || key.length() > 8192 || key.chars().anyMatch(Character::isISOControl)) {
                    throw new IllegalArgumentException("Invalid backup key");
                }
                profile = profile.withKey(key);
                validate(profile);
            }
            if (speech) validateSpeech(profile);
            if (profiles.put(profile.id, profile) != null) throw new IllegalArgumentException("Duplicate profile");
        }
        return profiles;
    }

    private static void restoreLocalKeys(Map<String, Profile> profiles, Map<String, Profile> local) {
        for (Map.Entry<String, Profile> entry : profiles.entrySet()) {
            Profile profile = entry.getValue();
            Profile previous = local.get(profile.id);
            if (previous != null && previous.protocol.equals(profile.protocol)
                    && previous.baseUrl.equals(profile.baseUrl)) entry.setValue(profile.withKey(previous.apiKey));
        }
    }

    private static Profile backupProfile(JSONObject json) throws JSONException {
        for (String name : new String[]{"id", "name", "protocol", "base_url", "model", "thinking", "user_agent",
                "custom_thinking", "thinking_format", "thinking_enabled_json", "thinking_disabled_json"}) {
            backupString(json, name, "");
        }
        backupBoolean(json, "thinking_enabled", true);
        backupBoolean(json, "streaming_enabled", false);
        return publicProfile(json);
    }
}
