package com.ssrtvb.tiktoklivetranslate.settings;

import android.content.SharedPreferences;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.Profile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;

import static com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.OPENAI;
import static com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.RESPONSES;
import static com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.normalizeSpeechBaseUrl;
import static com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.validate;
import static com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.validateSpeech;

/** Persists profile metadata separately from the credentials bound to each profile ID. */
final class AiProfileStore {
    private AiProfileStore() { }

    static void load(SharedPreferences preferences, Map<String, Profile> profiles, boolean speech) {
        try {
            JSONArray values = new JSONArray(preferences.getString(speech ? "speech_profiles" : "profiles", "[]"));
            for (int index = 0; index < values.length(); index++) {
                Profile profile = publicProfile(values.getJSONObject(index));
                if (speech) validateSpeech(profile);
                String apiKey = AiProfileCredentials.read(preferences, profile.id, speech);
                profiles.put(profile.id, profile.withKey(apiKey));
            }
            if (speech && !preferences.contains("speech_profiles") && preferences.contains("speech_api_base_url")) {
                Profile legacy = legacySpeech(preferences.getString("speech_api_base_url", ""),
                        preferences.getString("speech_model", ""), "");
                legacy = legacy.withKey(AiProfileCredentials.readLegacySpeech(preferences));
                profiles.put(legacy.id, legacy);
            }
        } catch (JSONException | IllegalArgumentException | ClassCastException ignored) {
            profiles.clear();
        }
    }

    static Profile legacySpeech(String base, String model, String key) {
        Profile profile = new Profile("legacy", model.substring(0, Math.min(model.length(), 128)), OPENAI,
                normalizeSpeechBaseUrl(base), model, key);
        validateSpeech(profile);
        return profile;
    }

    static void save(SharedPreferences preferences, Map<String, Profile> next, String id, Profile replacement,
                     boolean speech, String primary, String outgoing, String caption) {
        try {
            SharedPreferences.Editor editor = preferences.edit()
                    .putString(speech ? "speech_profiles" : "profiles", publicProfiles(next.values()).toString())
                    .putString(speech ? "selected_speech" : "selected", primary);
            if (speech) {
                // Preserve the old single endpoint when the first edit adds a second service.
                if (!preferences.contains("speech_profiles") && next.containsKey("legacy") && !id.equals("legacy")) {
                    AiProfileCredentials.write(editor, "legacy", true, next.get("legacy").apiKey);
                }
                editor.remove("speech_api_base_url").remove("speech_model").remove("speech_api_key_encrypted");
            } else {
                editor.putString("selected_send", outgoing).putString("selected_caption", caption);
            }
            String fallback = speech ? "fallback_speech" : "fallback_translation";
            if (!next.containsKey(preferences.getString(fallback, ""))) editor.remove(fallback);
            AiProfileCredentials.write(editor, id, speech, replacement == null ? "" : replacement.apiKey);
            if (!editor.commit()) throw new IllegalStateException("Could not save AI settings");
        } catch (Exception error) {
            throw new IllegalStateException("Could not securely save AI settings", error);
        }
    }

    static Profile publicProfile(JSONObject value) throws JSONException {
        Profile profile = new Profile(value.getString("id"), value.getString("name"), value.getString("protocol"),
                value.getString("base_url"), value.getString("model"), "",
                value.optString("thinking", "auto"), value.optString("user_agent", ""),
                value.optBoolean("thinking_enabled", true), value.optString("custom_thinking", ""),
                value.optString("thinking_format", "auto"), value.optString("thinking_enabled_json", "{}"),
                value.optString("thinking_disabled_json", "{}"),
                value.optBoolean("streaming_enabled", RESPONSES.equals(value.getString("protocol"))));
        validate(profile);
        return profile;
    }

    static JSONArray publicProfiles(Iterable<Profile> profiles) throws JSONException {
        JSONArray values = new JSONArray();
        for (Profile profile : profiles) values.put(new JSONObject().put("id", profile.id).put("name", profile.name)
                .put("protocol", profile.protocol).put("base_url", profile.baseUrl).put("model", profile.model)
                .put("thinking", profile.thinking).put("user_agent", profile.userAgent)
                .put("thinking_enabled", profile.thinkingEnabled).put("custom_thinking", profile.customThinking)
                .put("thinking_format", profile.thinkingFormat).put("thinking_enabled_json", profile.thinkingEnabledJson)
                .put("thinking_disabled_json", profile.thinkingDisabledJson).put("streaming_enabled", profile.streamingEnabled));
        return values;
    }

    static JSONArray exportProfiles(Map<String, Profile> profiles, boolean includeCredentials) throws JSONException {
        JSONArray values = publicProfiles(profiles.values());
        if (includeCredentials) {
            for (int index = 0; index < values.length(); index++) {
                JSONObject profile = values.getJSONObject(index);
                profile.put("api_key", profiles.get(profile.getString("id")).apiKey);
            }
        }
        return values;
    }
}
