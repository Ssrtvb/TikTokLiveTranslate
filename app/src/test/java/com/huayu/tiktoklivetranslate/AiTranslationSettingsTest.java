package com.huayu.tiktoklivetranslate;

import android.content.SharedPreferences;

import org.json.JSONObject;
import org.json.JSONArray;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class AiTranslationSettingsTest {
    private final Map<String, Object> original = new HashMap<>();
    private Map<String, AiTranslationSettings.Profile> profiles;
    private FakePreferences store;

    @Before @SuppressWarnings("unchecked") public void setup() throws Exception {
        for (String name : new String[]{"preferences", "receive", "send", "receiveLanguage", "sendLanguage", "excludedReceiveLanguages", "selected", "concurrency", "promptTemplate", "timeoutSeconds", "translationColor"}) {
            Field field = field(name);
            original.put(name, field.get(null));
        }
        profiles = (Map<String, AiTranslationSettings.Profile>) field("PROFILES").get(null);
        assertTrue("Other test must not leave global profiles", profiles.isEmpty());
        store = new FakePreferences();
        field("preferences").set(null, store);
        field("receive").set(null, false);
        field("send").set(null, false);
        field("receiveLanguage").set(null, "zh-Hans");
        field("sendLanguage").set(null, "en");
        field("excludedReceiveLanguages").set(null, null);
        field("selected").set(null, "");
        field("concurrency").set(null, 2);
        field("promptTemplate").set(null, AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE);
        field("timeoutSeconds").set(null, AiTranslationSettings.DEFAULT_TIMEOUT_SECONDS);
        field("translationColor").set(null, "");
    }

    @After public void restore() throws Exception {
        profiles.clear();
        for (Map.Entry<String, Object> entry : original.entrySet()) field(entry.getKey()).set(null, entry.getValue());
    }

    @Test public void concurrencyChangesArePersistedClampedAndImmediatelyPublished() {
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.setConcurrency(8);
            assertEquals(8, AiTranslationSettings.concurrency());
            assertEquals(8, store.getInt("concurrency", 0));
            AiTranslationSettings.setConcurrency(8);
            assertEquals(1, notifications.get());
            AiTranslationSettings.setConcurrency(100);
            assertEquals(10, AiTranslationSettings.concurrency());
            AiTranslationSettings.setConcurrency(-1);
            assertEquals(1, AiTranslationSettings.concurrency());
            assertEquals(3, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void promptAndTimeoutSettingsPersistNotifyOnceAndCreateImmutableSnapshots() {
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.RequestOptions before = AiTranslationSettings.requestOptions();
            AiTranslationSettings.setPromptTemplate("  Natural chat in {targetLanguage}.\nKeep slang.  ");
            AiTranslationSettings.setTimeoutSeconds(45);
            AiTranslationSettings.setPromptTemplate("Natural chat in {targetLanguage}.\nKeep slang.");
            AiTranslationSettings.setTimeoutSeconds(45);
            assertEquals(2, notifications.get());
            assertEquals("Natural chat in {targetLanguage}.\nKeep slang.", store.getString("prompt_template", ""));
            assertEquals(45, store.getInt("timeout_seconds", 0));
            assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, before.promptTemplate);
            assertEquals(15_000L, before.timeoutMillis());
            assertNotEquals(before.fingerprint(), AiTranslationSettings.requestOptions().fingerprint());
            AiTranslationSettings.setPromptTemplate(" ");
            assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate());
            AiTranslationSettings.setTimeoutSeconds(-1);
            assertEquals(5, AiTranslationSettings.timeoutSeconds());
            AiTranslationSettings.setTimeoutSeconds(Integer.MAX_VALUE);
            assertEquals(120, AiTranslationSettings.timeoutSeconds());
            assertThrows(IllegalArgumentException.class,
                    () -> AiTranslationSettings.setPromptTemplate(String.join("", Collections.nCopies(8001, "x"))));
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void promptTimeoutAndColorRoundTripAndLegacyBackupsRestoreDefaults() throws Exception {
        AiTranslationSettings.setPromptTemplate("Use casual {targetLanguage}");
        AiTranslationSettings.setTimeoutSeconds(60);
        String fingerprint = AiTranslationSettings.requestOptions().fingerprint();
        AiTranslationSettings.setTranslationColor(" #a1b2c3 ");
        assertEquals(fingerprint, AiTranslationSettings.requestOptions().fingerprint());
        assertEquals("#A1B2C3", store.getString("translation_color", ""));
        JSONObject backup = new JSONObject(AiTranslationSettings.exportPublic());
        assertEquals("Use casual {targetLanguage}", backup.getString("prompt_template"));
        assertEquals(60, backup.getInt("timeout_seconds"));
        assertEquals("#A1B2C3", backup.getString("translation_color"));
        AiTranslationSettings.reset();
        assertEquals("", AiTranslationSettings.translationColor());
        assertEquals(15, AiTranslationSettings.timeoutSeconds());
        assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate());
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertEquals(fingerprint, AiTranslationSettings.requestOptions().fingerprint());
        assertEquals("#A1B2C3", AiTranslationSettings.translationColor());
        backup.remove("prompt_template");
        backup.remove("timeout_seconds");
        backup.remove("translation_color");
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate());
        assertEquals(15, AiTranslationSettings.timeoutSeconds());
        assertEquals("", AiTranslationSettings.translationColor());
    }

    @Test public void malformedPromptOrColorBackupCannotPartiallyOverwriteSettings() throws Exception {
        AiTranslationSettings.setPromptTemplate("Current translation instruction");
        AiTranslationSettings.setTranslationColor("#123456");
        String before = AiTranslationSettings.exportPublic();
        for (String key : new String[]{"prompt_template", "translation_color"}) {
            JSONObject invalid = new JSONObject(before).put("receive_language", "ko")
                    .put(key, "prompt_template".equals(key) ? String.join("", Collections.nCopies(8001, "x")) : "#f00");
            assertFalse(AiTranslationSettings.importPublic(invalid.toString()));
            assertEquals(before, AiTranslationSettings.exportPublic());
        }
        assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.setTranslationColor("#abcdef00"));
        assertEquals("#123456", AiTranslationSettings.translationColor());
    }

    @Test public void excludedLanguageDefaultFollowsIncomingTargetAndNeverOutgoingTarget() {
        assertTrue(AiTranslationSettings.excludedReceiveLanguagesDefault());
        assertEquals(Collections.singletonList("zh-Hans"), AiTranslationSettings.excludedReceiveLanguages());
        AiTranslationSettings.setSendLanguage("ko");
        assertEquals(Collections.singletonList("zh-Hans"), AiTranslationSettings.excludedReceiveLanguages());
        AiTranslationSettings.setReceiveLanguage("ja");
        assertEquals(Collections.singletonList("ja"), AiTranslationSettings.excludedReceiveLanguages());
        AiTranslationSettings.setReceiveLanguage("zh-Hant");
        assertEquals(Collections.singletonList("zh-Hant"), AiTranslationSettings.excludedReceiveLanguages());
        AiTranslationSettings.setReceiveLanguage("zh-Hans");
        assertEquals(Collections.singletonList("zh-Hans"), AiTranslationSettings.excludedReceiveLanguages());
        AiTranslationSettings.setReceiveLanguage("zh");
        assertEquals(Arrays.asList("zh-Hans", "zh-Hant"), AiTranslationSettings.excludedReceiveLanguages());
        assertFalse(store.contains("excluded_receive_languages"));
    }

    @Test public void excludedLanguagesAreCanonicalImmutableAndPersistedOncePerChange() throws Exception {
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            ArrayList<String> selected = new ArrayList<>(Arrays.asList("ko-KR", "ZH-Hant", "zh-Hans"));
            AiTranslationSettings.setExcludedReceiveLanguages(selected);
            selected.clear();
            assertEquals(Arrays.asList("zh-Hans", "zh-Hant", "ko"), AiTranslationSettings.excludedReceiveLanguages());
            assertFalse(AiTranslationSettings.excludedReceiveLanguagesDefault());
            assertEquals("[\"zh-Hans\",\"zh-Hant\",\"ko\"]", store.getString("excluded_receive_languages", ""));
            assertThrows(UnsupportedOperationException.class,
                    () -> AiTranslationSettings.excludedReceiveLanguages().add("ja"));
            AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("zh", "ko"));
            assertEquals(1, notifications.get());
            AiTranslationSettings.setReceiveLanguage("en");
            assertEquals(Arrays.asList("zh-Hans", "zh-Hant", "ko"), AiTranslationSettings.excludedReceiveLanguages());
            AiTranslationSettings.setExcludedReceiveLanguages(null);
            assertTrue(AiTranslationSettings.excludedReceiveLanguagesDefault());
            assertEquals(Collections.singletonList("en"), AiTranslationSettings.excludedReceiveLanguages());
            assertFalse(store.contains("excluded_receive_languages"));
            assertEquals(3, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void excludedLanguageSelectionsAndExplicitEmptyRoundTripInPublicBackups() throws Exception {
        AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("zh", "ja", "ko"));
        String selection = AiTranslationSettings.exportPublic();
        assertEquals(4, new JSONObject(selection).getJSONArray("excluded_receive_languages").length());
        AiTranslationSettings.setExcludedReceiveLanguages(Collections.emptyList());
        String empty = AiTranslationSettings.exportPublic();
        assertEquals(0, new JSONObject(empty).getJSONArray("excluded_receive_languages").length());
        assertTrue(AiTranslationSettings.importPublic(selection));
        assertEquals(Arrays.asList("zh-Hans", "zh-Hant", "ja", "ko"), AiTranslationSettings.excludedReceiveLanguages());
        assertTrue(AiTranslationSettings.importPublic(empty));
        assertFalse(AiTranslationSettings.excludedReceiveLanguagesDefault());
        assertTrue(AiTranslationSettings.excludedReceiveLanguages().isEmpty());
        AiTranslationSettings.setReceiveLanguage("ja");
        assertTrue(AiTranslationSettings.excludedReceiveLanguages().isEmpty());
    }

    @Test public void simplifiedAndTraditionalSelectionsPersistAndRoundTripIndependently() throws Exception {
        for (String code : new String[]{"zh-Hans", "zh-Hant"}) {
            AiTranslationSettings.setExcludedReceiveLanguages(Collections.singletonList(code));
            assertEquals(Collections.singletonList(code), AiTranslationSettings.excludedReceiveLanguages());
            assertEquals("[\"" + code + "\"]", store.getString("excluded_receive_languages", ""));
            assertEquals(Collections.singletonList(code), readExcludedLanguages());
            String backup = AiTranslationSettings.exportPublic();
            assertEquals("[\"" + code + "\"]", new JSONObject(backup).getJSONArray("excluded_receive_languages").toString());
            AiTranslationSettings.setExcludedReceiveLanguages(Collections.emptyList());
            assertTrue(AiTranslationSettings.importPublic(backup));
            assertFalse(AiTranslationSettings.excludedReceiveLanguagesDefault());
            assertEquals(Collections.singletonList(code), AiTranslationSettings.excludedReceiveLanguages());
            AiTranslationSettings.setReceiveLanguage(code.equals("zh-Hans") ? "zh-Hant" : "zh-Hans");
            AiTranslationSettings.setSendLanguage("ja");
            assertEquals(Collections.singletonList(code), AiTranslationSettings.excludedReceiveLanguages());
        }
    }

    @Test public void storedLegacyChineseExclusionsExpandOnReadWithoutWritingPreferences() throws Exception {
        for (String stored : new String[]{"[\"zh\",\"ja\"]", "[\"zh\",\"zh-Hans\",\"zh-Hant\",\"ja\"]"}) {
            store.edit().putString("excluded_receive_languages", stored).commit();
            Map<String, ?> before = store.getAll();
            int writes = store.writes;
            assertEquals(Arrays.asList("zh-Hans", "zh-Hant", "ja"), readExcludedLanguages());
            assertEquals(before, store.getAll());
            assertEquals(writes, store.writes);
        }
        for (String stored : new String[]{"not json", "[\"zh\",\"invalid/language\"]"}) {
            store.edit().putString("excluded_receive_languages", stored).commit();
            int writes = store.writes;
            assertNull(readExcludedLanguages());
            assertEquals(stored, store.getString("excluded_receive_languages", ""));
            assertEquals(writes, store.writes);
        }
        store.edit().remove("excluded_receive_languages").commit();
        assertNull(readExcludedLanguages());
    }

    @Test public void oldChineseBackupExpandsBothVariantsAndNewBackupHasExplicitCodes() throws Exception {
        JSONObject backup = new JSONObject(AiTranslationSettings.exportPublic())
                .put("excluded_receive_languages", new JSONArray().put("zh").put("zh-Hant").put("ko"));
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertEquals(Arrays.asList("zh-Hans", "zh-Hant", "ko"), AiTranslationSettings.excludedReceiveLanguages());
        assertEquals("[\"zh-Hans\",\"zh-Hant\",\"ko\"]", store.getString("excluded_receive_languages", ""));
        assertEquals("[\"zh-Hans\",\"zh-Hant\",\"ko\"]",
                new JSONObject(AiTranslationSettings.exportPublic()).getJSONArray("excluded_receive_languages").toString());
    }

    @Test public void legacyAndDefaultBackupsKeepFollowingIncomingLanguage() throws Exception {
        JSONObject backup = new JSONObject(AiTranslationSettings.exportPublic());
        assertTrue(backup.isNull("excluded_receive_languages"));
        AiTranslationSettings.setExcludedReceiveLanguages(Collections.emptyList());
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertTrue(AiTranslationSettings.excludedReceiveLanguagesDefault());
        AiTranslationSettings.setReceiveLanguage("zh-Hant");
        assertEquals(Collections.singletonList("zh-Hant"), AiTranslationSettings.excludedReceiveLanguages());
        assertFalse(store.contains("excluded_receive_languages"));
        backup.remove("excluded_receive_languages");
        backup.put("receive_language", "zh-Hans");
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertEquals(Collections.singletonList("zh-Hans"), AiTranslationSettings.excludedReceiveLanguages());
        AiTranslationSettings.setReceiveLanguage("ja");
        assertEquals(Collections.singletonList("ja"), AiTranslationSettings.excludedReceiveLanguages());
        assertFalse(store.contains("excluded_receive_languages"));
    }

    @Test public void invalidExcludedLanguagesNeverPartiallyMutateSettingsOrBackupState() throws Exception {
        AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("zh", "ja"));
        String before = AiTranslationSettings.exportPublic();
        assertThrows(IllegalArgumentException.class,
                () -> AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("zh", "invalid/language")));
        assertThrows(IllegalArgumentException.class,
                () -> AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("zh", null)));
        for (Object invalid : new Object[]{"zh", new JSONArray().put("zz"), new JSONArray().put("zh").put("invalid/language"), new JSONArray().put(7),
                new JSONArray().put(JSONObject.NULL)}) {
            JSONObject backup = new JSONObject(before).put("receive_language", "ko")
                    .put("excluded_receive_languages", invalid);
            assertFalse(AiTranslationSettings.importPublic(backup.toString()));
            assertEquals(before, AiTranslationSettings.exportPublic());
        }
    }

    @Test public void modelSelectionAndLocalProfilesRoundTripWithoutAnApiKey() {
        AiTranslationSettings.save(profile("a", "http://127.0.0.1:1234/v1", ""));
        AiTranslationSettings.save(profile("b", "https://other.test/v1", ""));
        assertEquals("a", AiTranslationSettings.active().id);
        AiTranslationSettings.select("b");
        assertEquals("b", AiTranslationSettings.active().id);
        String backup = AiTranslationSettings.exportPublic();
        AiTranslationSettings.delete("b");
        assertEquals("a", AiTranslationSettings.active().id);
        assertTrue(AiTranslationSettings.importPublic(backup));
        assertEquals(2, AiTranslationSettings.profiles().size());
        assertEquals("b", AiTranslationSettings.active().id);
        AiTranslationSettings.delete("a");
        AiTranslationSettings.delete("b");
        assertNull(AiTranslationSettings.active());
    }

    @Test public void publicBackupsExcludeCredentialsEntirely() throws Exception {
        profiles.put("a", profile("a", "https://example.test/v1", "sensitive-api-key"));
        field("selected").set(null, "a");
        String backup = AiTranslationSettings.exportPublic();
        JSONObject json = new JSONObject(backup);
        assertEquals(1, json.getJSONArray("profiles").length());
        assertFalse(backup.contains("sensitive-api-key"));
        assertFalse(backup.contains("apiKey"));
        assertFalse(backup.contains("secret"));
    }

    @Test public void modelThinkingAndUserAgentRoundTripInPublicBackup() throws Exception {
        AiTranslationSettings.Profile configured = new AiTranslationSettings.Profile("configured", "Configured", "openai",
                "https://example.test/v1", "custom-model", "", "high", "ExampleApp/2");
        AiTranslationSettings.save(configured);
        JSONObject exported = new JSONObject(AiTranslationSettings.exportPublic());
        JSONObject publicProfile = exported.getJSONArray("profiles").getJSONObject(0);
        assertEquals("high", publicProfile.getString("thinking"));
        assertEquals("ExampleApp/2", publicProfile.getString("user_agent"));
        assertFalse(AiTranslationSettings.exportPublic().contains("apiKey"));
        assertTrue(AiTranslationSettings.importPublic(exported.toString()));
        assertEquals("high", AiTranslationSettings.active().thinking);
        assertEquals("ExampleApp/2", AiTranslationSettings.active().userAgent);
        assertEquals("", AiTranslationSettings.active().apiKey);
    }

    @Test public void responsesAndAllThinkingControlsRoundTripAndSeparateCaches() throws Exception {
        AiTranslationSettings.Profile configured = new AiTranslationSettings.Profile("configured", "Configured", "openai_responses",
                "https://example.test/v1", "custom-model", "", "custom", "Example/2", false,
                "ultra-provider", "custom_json", "{\"reasoning\":{\"effort\":\"{effort}\"}}", "{\"enable_thinking\":false}");
        AiTranslationSettings.save(configured);
        String backup = AiTranslationSettings.exportPublic();
        assertTrue(AiTranslationSettings.importPublic(backup));
        AiTranslationSettings.Profile restored = AiTranslationSettings.active();
        assertTrue(restored.ready());
        assertEquals("openai_responses", restored.protocol);
        assertFalse(restored.thinkingEnabled);
        assertEquals("custom", restored.thinking);
        assertEquals("ultra-provider", restored.customThinking);
        assertEquals("custom_json", restored.thinkingFormat);
        assertEquals(configured.thinkingEnabledJson, restored.thinkingEnabledJson);
        assertEquals(configured.thinkingDisabledJson, restored.thinkingDisabledJson);
        assertEquals(configured.fingerprint(), restored.fingerprint());
        assertNotEquals(restored.fingerprint(), new AiTranslationSettings.Profile("configured", "Configured", "openai_responses",
                "https://example.test/v1", "custom-model", "", "custom", "Example/2", true,
                "ultra-provider", "custom_json", configured.thinkingEnabledJson, configured.thinkingDisabledJson).fingerprint());
        assertNotEquals(restored.fingerprint(), new AiTranslationSettings.Profile("configured", "Configured", "openai_responses",
                "https://example.test/v1", "custom-model", "", "custom", "Example/2", false,
                "different", "custom_json", configured.thinkingEnabledJson, configured.thinkingDisabledJson).fingerprint());
        assertNotEquals(restored.fingerprint(), new AiTranslationSettings.Profile("configured", "Configured", "openai_responses",
                "https://example.test/v1", "custom-model", "", "custom", "Example/2", false,
                "ultra-provider", "auto", configured.thinkingEnabledJson, configured.thinkingDisabledJson).fingerprint());
    }

    @Test public void customThinkingValidationRejectsMalformedAndProtectedPayloadFields() {
        for (String json : new String[]{"[]", "invalid", "{\"input\":\"replacement\"}", "{\"store\":true}"}) {
            AiTranslationSettings.Profile invalid = new AiTranslationSettings.Profile("bad", "Bad", "openai",
                    "https://example.test/v1", "model", "", "high", "", true, "", "custom_json", json, "{}");
            assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.save(invalid));
        }
        AiTranslationSettings.Profile invalidEffort = new AiTranslationSettings.Profile("bad", "Bad", "openai",
                "https://example.test/v1", "model", "", "custom", "", true, "bad value", "auto", "{}", "{}");
        assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.save(invalidEffort));
    }

    @Test public void oldPublicProfilesDefaultThinkingAndUserAgentAndInvalidValuesAreRejected() throws Exception {
        JSONObject legacy = new JSONObject(AiTranslationSettings.exportPublic());
        legacy.getJSONArray("profiles").put(new JSONObject().put("id", "legacy").put("name", "Legacy")
                .put("protocol", "openai").put("base_url", "https://legacy.test/v1").put("model", "legacy-model"));
        assertTrue(AiTranslationSettings.importPublic(legacy.toString()));
        assertEquals("auto", AiTranslationSettings.active().thinking);
        assertTrue(AiTranslationSettings.active().thinkingEnabled);
        assertEquals("auto", AiTranslationSettings.active().thinkingFormat);
        assertEquals("{}", AiTranslationSettings.active().thinkingEnabledJson);
        assertEquals("", AiTranslationSettings.active().userAgent);
        AiTranslationSettings.Profile invalidThinking = new AiTranslationSettings.Profile("bad", "Bad", "openai",
                "https://example.test/v1", "model", "", "very-high", "");
        assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.save(invalidThinking));
        AiTranslationSettings.Profile invalid = new AiTranslationSettings.Profile("bad", "Bad", "openai", "https://example.test/v1", "model", "", "auto", "bad\nheader");
        assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.save(invalid));
    }

    @Test public void restoringChangedEndpointNeverReusesTheOldCredential() throws Exception {
        profiles.put("a", profile("a", "https://old.test/v1", "old-api-key"));
        field("selected").set(null, "a");
        store.edit().putString("secret.a", "old-encrypted-value").commit();
        JSONObject backup = new JSONObject(AiTranslationSettings.exportPublic());
        backup.getJSONArray("profiles").getJSONObject(0).put("base_url", "https://different.test/v1");
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertEquals("", AiTranslationSettings.active().apiKey);
        assertEquals("https://different.test/v1", AiTranslationSettings.active().baseUrl);
        assertFalse(store.contains("secret.a"));
    }

    @Test public void invalidBackupsDoNotPartiallyChangeSettings() throws Exception {
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        AiTranslationSettings.setConcurrency(6);
        String before = AiTranslationSettings.exportPublic();
        assertFalse(AiTranslationSettings.importPublic("{}"));
        assertFalse(AiTranslationSettings.importPublic("not json"));
        JSONObject backup = new JSONObject(before).put("concurrency", 1).put("receive_language", "invalid/language");
        assertFalse(AiTranslationSettings.importPublic(backup.toString()));
        assertEquals(before, AiTranslationSettings.exportPublic());
    }

    @Test public void languageAndCredentialHeaderValidationRejectsInvalidInput() {
        assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.setSendLanguage("en/injected"));
        assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.save(profile("a", "https://example.test", "key\nheader")));
        AiTranslationSettings.setReceiveLanguage("zh-Hant");
        assertEquals("zh-Hant", AiTranslationSettings.receiveLanguage());
    }

    @Test public void resetClearsCredentialsAndPublishesAllDefaultsTogether() throws Exception {
        configureNonDefaults();
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = () -> {
            assertDefaults();
            notifications.incrementAndGet();
        };
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.reset();
            assertDefaults();
            assertTrue(store.getAll().isEmpty());
            assertEquals(1, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    private void configureNonDefaults() throws Exception {
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        profiles.put("a", profile("a", "https://example.test/v1", "sensitive-api-key"));
        store.edit().putString("secret.a", "encrypted-api-key").putString("secret.orphan", "old-encrypted-key").commit();
        AiTranslationSettings.setReceiveEnabled(true);
        AiTranslationSettings.setSendEnabled(true);
        AiTranslationSettings.setReceiveLanguage("de");
        AiTranslationSettings.setSendLanguage("fr");
        AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("ja", "ko"));
        AiTranslationSettings.setConcurrency(9);
    }

    private static void assertDefaults() {
        assertFalse(AiTranslationSettings.receiveEnabled());
        assertFalse(AiTranslationSettings.sendEnabled());
        assertEquals("zh-Hans", AiTranslationSettings.receiveLanguage());
        assertEquals("en", AiTranslationSettings.sendLanguage());
        assertTrue(AiTranslationSettings.excludedReceiveLanguagesDefault());
        assertEquals(Collections.singletonList("zh-Hans"), AiTranslationSettings.excludedReceiveLanguages());
        assertEquals(2, AiTranslationSettings.concurrency());
        assertTrue(AiTranslationSettings.profiles().isEmpty());
        assertNull(AiTranslationSettings.active());
        assertFalse(AiTranslationSettings.exportPublic().contains("sensitive-api-key"));
    }

    private static AiTranslationSettings.Profile profile(String id, String url, String key) {
        return new AiTranslationSettings.Profile(id, "Example " + id, "openai", url, "test-model", key);
    }

    private static Field field(String name) throws Exception {
        return field(AiTranslationSettings.class, name);
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @SuppressWarnings("unchecked") private java.util.List<String> readExcludedLanguages() throws Exception {
        java.lang.reflect.Method method = AiTranslationSettings.class.getDeclaredMethod("readExcludedLanguages", SharedPreferences.class);
        method.setAccessible(true);
        return (java.util.List<String>) method.invoke(null, store);
    }

    /** Exercises settings logic through the real SharedPreferences contract without Android stubs. */
    private static final class FakePreferences implements SharedPreferences {
        private final Map<String, Object> values = new LinkedHashMap<>();
        private int writes;
        @Override public Map<String, ?> getAll() { return new HashMap<>(values); }
        @Override public String getString(String key, String fallback) { return (String) values.getOrDefault(key, fallback); }
        @Override @SuppressWarnings("unchecked") public Set<String> getStringSet(String key, Set<String> fallback) { return (Set<String>) values.getOrDefault(key, fallback); }
        @Override public int getInt(String key, int fallback) { return (Integer) values.getOrDefault(key, fallback); }
        @Override public long getLong(String key, long fallback) { return (Long) values.getOrDefault(key, fallback); }
        @Override public float getFloat(String key, float fallback) { return (Float) values.getOrDefault(key, fallback); }
        @Override public boolean getBoolean(String key, boolean fallback) { return (Boolean) values.getOrDefault(key, fallback); }
        @Override public boolean contains(String key) { return values.containsKey(key); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { }
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { }
        @Override public Editor edit() {
            return new Editor() {
                private final Map<String, Object> changes = new HashMap<>();
                private final Set<String> removed = new HashSet<>();
                private boolean clear;
                @Override public Editor putString(String key, String value) { changes.put(key, value); return this; }
                @Override public Editor putStringSet(String key, Set<String> value) { changes.put(key, value); return this; }
                @Override public Editor putInt(String key, int value) { changes.put(key, value); return this; }
                @Override public Editor putLong(String key, long value) { changes.put(key, value); return this; }
                @Override public Editor putFloat(String key, float value) { changes.put(key, value); return this; }
                @Override public Editor putBoolean(String key, boolean value) { changes.put(key, value); return this; }
                @Override public Editor remove(String key) { removed.add(key); return this; }
                @Override public Editor clear() { clear = true; return this; }
                @Override public boolean commit() { apply(); return true; }
                @Override public void apply() { writes++; if (clear) values.clear(); for (String key : removed) values.remove(key); values.putAll(changes); }
            };
        }
    }
}
