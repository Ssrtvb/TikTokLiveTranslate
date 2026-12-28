package com.ssrtvb.tiktoklivetranslate;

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
        for (String name : new String[]{"preferences", "receive", "send", "composerLanguageShortcut", "manualTranslation", "manualRetry", "retranslation", "copyTranslation", "audioCaptions", "selectedCaption", "selectedSpeech", "captions", "animatedTranslation", "revealAfterComplete", "revealDurationMillis", "revealByCharacter", "displayRecordLimit", "displayRetentionMode", "translateOwnComments", "receiveLanguage", "sendLanguage", "excludedReceiveLanguages", "selected", "selectedSend", "concurrency", "promptTemplate", "timeoutSeconds", "translationColor", "translationTextSizePercent", "autoRetryEnabled", "autoRetryCount"}) {
            Field field = field(name);
            original.put(name, field.get(null));
        }
        profiles = (Map<String, AiTranslationSettings.Profile>) field("PROFILES").get(null);
        assertTrue("Other test must not leave global profiles", profiles.isEmpty());
        store = new FakePreferences();
        field("preferences").set(null, store);
        field("receive").set(null, false);
        field("send").set(null, false);
        field("composerLanguageShortcut").set(null, true);
        field("manualTranslation").set(null, true);
        field("manualRetry").set(null, true);
        field("retranslation").set(null, true);
        field("copyTranslation").set(null, true);
        field("audioCaptions").set(null, false);
        field("selectedCaption").set(null, "");
        field("selectedSpeech").set(null, "");
        field("captions").set(null, new AiTranslationSettings.CaptionOptions());
        field("animatedTranslation").set(null, true);
        field("revealAfterComplete").set(null, false);
        field("revealDurationMillis").set(null, AiTranslationSettings.DEFAULT_REVEAL_DURATION_MILLIS);
        field("revealByCharacter").set(null, false);
        field("displayRecordLimit").set(null, AiTranslationSettings.DEFAULT_DISPLAY_RECORD_LIMIT);
        field("displayRetentionMode").set(null, AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT);
        field("translateOwnComments").set(null, false);
        field("receiveLanguage").set(null, "zh-Hans");
        field("sendLanguage").set(null, "en");
        field("excludedReceiveLanguages").set(null, null);
        field("selected").set(null, "");
        field("selectedSend").set(null, "");
        field("concurrency").set(null, 2);
        field("promptTemplate").set(null, AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE);
        field("timeoutSeconds").set(null, AiTranslationSettings.DEFAULT_TIMEOUT_SECONDS);
        field("translationColor").set(null, "");
        field("translationTextSizePercent").set(null, AiTranslationSettings.DEFAULT_TRANSLATION_TEXT_SIZE_PERCENT);
        field("autoRetryEnabled").set(null, true);
        field("autoRetryCount").set(null, AiTranslationSettings.DEFAULT_AUTO_RETRY_COUNT);
    }

    @After public void restore() throws Exception {
        profiles.clear();
        ((Map<?, ?>) field("SPEECH_PROFILES").get(null)).clear();
        for (Map.Entry<String, Object> entry : original.entrySet()) field(entry.getKey()).set(null, entry.getValue());
    }

    @Test public void actionSwitchesPersistIndependentlyWithoutChangingRequestIdentity() {
        assertTrue(AiTranslationSettings.composerLanguageShortcutEnabled());
        assertTrue(AiTranslationSettings.manualTranslationEnabled());
        assertTrue(AiTranslationSettings.manualRetryEnabled());
        assertTrue(AiTranslationSettings.retranslationEnabled());
        assertTrue(AiTranslationSettings.copyTranslationEnabled());
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        String profileFingerprint = AiTranslationSettings.active().fingerprint();
        String requestFingerprint = AiTranslationSettings.requestOptions().fingerprint();
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.setComposerLanguageShortcutEnabled(false);
            AiTranslationSettings.setComposerLanguageShortcutEnabled(false);
            AiTranslationSettings.setManualTranslationEnabled(false);
            AiTranslationSettings.setManualTranslationEnabled(false);
            AiTranslationSettings.setManualRetryEnabled(false);
            AiTranslationSettings.setManualRetryEnabled(false);
            AiTranslationSettings.setRetranslationEnabled(false);
            AiTranslationSettings.setRetranslationEnabled(false);
            AiTranslationSettings.setCopyTranslationEnabled(false);
            AiTranslationSettings.setCopyTranslationEnabled(false);
            assertEquals(5, notifications.get());
            assertFalse(AiTranslationSettings.composerLanguageShortcutEnabled());
            assertFalse(AiTranslationSettings.manualTranslationEnabled());
            assertFalse(AiTranslationSettings.manualRetryEnabled());
            assertFalse(AiTranslationSettings.retranslationEnabled());
            assertFalse(AiTranslationSettings.copyTranslationEnabled());
            for (String key : actionSettingKeys()) assertFalse(store.getBoolean(key, true));
            AiTranslationSettings.setManualTranslationEnabled(true);
            AiTranslationSettings.setCopyTranslationEnabled(true);
            assertTrue(AiTranslationSettings.manualTranslationEnabled());
            assertFalse(AiTranslationSettings.manualRetryEnabled());
            assertTrue(AiTranslationSettings.copyTranslationEnabled());
            assertFalse(AiTranslationSettings.composerLanguageShortcutEnabled());
            assertFalse(AiTranslationSettings.retranslationEnabled());
            assertEquals(7, notifications.get());
            AiTranslationSettings.setManualTranslationEnabled(false);
            AiTranslationSettings.setManualRetryEnabled(true);
            assertFalse(AiTranslationSettings.manualTranslationEnabled());
            assertTrue(AiTranslationSettings.manualRetryEnabled());
            assertFalse(store.getBoolean("manual_translation_enabled", true));
            assertTrue(store.getBoolean("manual_retry_enabled", false));
            assertEquals(9, notifications.get());
            assertFalse(AiTranslationSettings.receiveEnabled());
            assertFalse(AiTranslationSettings.sendEnabled());
            assertEquals(profileFingerprint, AiTranslationSettings.active().fingerprint());
            assertEquals(requestFingerprint, AiTranslationSettings.requestOptions().fingerprint());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void independentSpeechAndCaptionChoicesRoundTripAndFallBackOnDelete() throws Exception {
        AiTranslationSettings.saveSpeech(profile("one", "https://speech.example/v1", ""));
        assertNull(AiTranslationSettings.active());
        AiTranslationSettings.setCaptionOption("mode", "original");
        assertNotNull(AiTranslationSettings.activeSpeech());
        assertNull(AiTranslationSettings.activeCaption());
        AiTranslationSettings.save(profile("one", "https://text.example/v1", ""));
        AiTranslationSettings.save(profile("two", "https://other.example/v1", ""));
        AiTranslationSettings.saveSpeech(profile("two", "https://speech2.example/v1", ""));
        AiTranslationSettings.selectSpeech("two");
        AiTranslationSettings.selectCaption("two");
        String saved = AiTranslationSettings.exportBackup();
        AiTranslationSettings.reset();
        assertTrue(AiTranslationSettings.translateCaptions());
        assertTrue(AiTranslationSettings.importBackup(saved));
        assertFalse(AiTranslationSettings.translateCaptions());
        assertEquals("https://speech2.example/v1", AiTranslationSettings.activeSpeech().baseUrl);
        assertEquals("https://other.example/v1", AiTranslationSettings.activeCaption().baseUrl);
        assertEquals("https://text.example/v1", AiTranslationSettings.active().baseUrl);
        assertEquals(AiTranslationSettings.active(), AiTranslationSettings.active(true));
        AiTranslationSettings.delete("two");
        assertEquals(AiTranslationSettings.active(), AiTranslationSettings.activeCaption());
        assertEquals("two", AiTranslationSettings.activeSpeech().id);
        AiTranslationSettings.deleteSpeech("two");
        assertEquals("one", AiTranslationSettings.activeSpeech().id);
        assertEquals("", store.getString("selected_caption", "missing"));
        assertEquals(1, AiTranslationSettings.profiles().size());
        assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.selectCaption("unknown"));
        assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.saveSpeech(
                profile("bad", "https://speech.example/v1?key=not-allowed", "")));
    }

    @Test public void captionModesAndAppearanceSurviveBackupAndRejectInvalidImports() throws Exception {
        JSONObject legacy = new JSONObject(AiTranslationSettings.exportBackup());
        legacy.remove("caption_options");
        legacy.put("translate_captions", false);
        assertTrue(AiTranslationSettings.importBackup(legacy.toString()));
        assertEquals("original", AiTranslationSettings.captions().mode);
        AiTranslationSettings.setCaptionOption("mode", "translated");
        assertEquals(55, AiTranslationSettings.captions().live.opacity);
        assertEquals(78, AiTranslationSettings.captions().history.opacity);
        assertTrue(AiTranslationSettings.captions().live.medium);
        AiTranslationSettings.setCaptionOption("history_opacity", 91);
        AiTranslationSettings.setCaptionOption("medium", false);
        AiTranslationSettings.setCaptionOption("seconds", 12);
        AiTranslationSettings.setCaptionOption("source_size", 14);
        AiTranslationSettings.setCaptionOption("target_size", 21);
        AiTranslationSettings.setCaptionOption("opacity", 0);
        AiTranslationSettings.setCaptionOption("limit", 1000);
        AiTranslationSettings.setCaptionOption("source_color", "#abcdef");
        String backup = AiTranslationSettings.exportBackup();
        AiTranslationSettings.reset();
        assertTrue(AiTranslationSettings.importBackup(backup));
        assertTrue(AiTranslationSettings.translateCaptions());
        assertEquals("translated", AiTranslationSettings.captions().mode);
        assertEquals("#ABCDEF", AiTranslationSettings.captions().live.sourceColor);
        assertEquals(0, AiTranslationSettings.captions().live.opacity);
        assertEquals(91, AiTranslationSettings.captions().history.opacity);
        assertFalse(AiTranslationSettings.captions().live.medium);
        assertEquals(1000, AiTranslationSettings.captions().limit);
        JSONObject invalid = new JSONObject(backup);
        invalid.getJSONObject("caption_options").put("limit", 1001);
        assertFalse(AiTranslationSettings.importBackup(invalid.toString()));
        assertEquals(backup, AiTranslationSettings.exportBackup());
        invalid = new JSONObject(backup);
        invalid.getJSONObject("caption_options").put("history_opacity", 101);
        assertFalse(AiTranslationSettings.importBackup(invalid.toString()));
        invalid.getJSONObject("caption_options").remove("history_opacity");
        invalid.getJSONObject("caption_options").put("medium", "true");
        assertFalse(AiTranslationSettings.importBackup(invalid.toString()));
        assertEquals(backup, AiTranslationSettings.exportBackup());
        invalid.getJSONObject("caption_options").remove("medium");
        assertTrue(AiTranslationSettings.importBackup(invalid.toString()));
        assertEquals(14, AiTranslationSettings.captions().live.sourceSize);
        assertEquals(21, AiTranslationSettings.captions().live.targetSize);
        assertEquals("#ABCDEF", AiTranslationSettings.captions().live.sourceColor);
        assertEquals(78, AiTranslationSettings.captions().history.opacity);
        assertTrue(AiTranslationSettings.captions().live.medium);
        AiTranslationSettings.resetCaptionStyle();
        assertEquals(13, AiTranslationSettings.captions().live.sourceSize);
        assertEquals(15, AiTranslationSettings.captions().live.targetSize);
        assertEquals("#C5C8CE", AiTranslationSettings.captions().live.sourceColor);
        assertEquals(55, AiTranslationSettings.captions().live.opacity);
        assertEquals(12, AiTranslationSettings.captions().seconds);
        assertEquals(1000, AiTranslationSettings.captions().limit);
        assertEquals("translated", AiTranslationSettings.captions().mode);
    }

    @Test public void sharedCaptionBackupMigratesToIndependentStyles() throws Exception {
        JSONObject backup = new JSONObject(AiTranslationSettings.exportBackup());
        backup.put("caption_options", new JSONObject().put("source_color", "#aabbcc").put("target_color", "#123456")
                .put("source_size", 14).put("target_size", 20).put("medium", false).put("shadow", false)
                .put("opacity", 25).put("history_opacity", 80).put("seconds", 12).put("limit", 200));
        assertTrue(AiTranslationSettings.importBackup(backup.toString()));
        AiTranslationSettings.setCaptionOption("target_size", 18);
        AiTranslationSettings.CaptionStyle migrated = AiTranslationSettings.captions().history;
        assertEquals("#AABBCC", migrated.sourceColor);
        assertEquals("#123456", migrated.targetColor);
        assertEquals(14, migrated.sourceSize);
        assertEquals(20, migrated.targetSize);
        assertFalse(migrated.medium);
        assertFalse(migrated.shadow);
        assertEquals(80, migrated.opacity);

        AiTranslationSettings.setCaptionOption("history_source_size", 16);
        AiTranslationSettings.setCaptionOption("history_target_color", "#112233");
        AiTranslationSettings.setCaptionOption("history_shadow", true);
        String saved = AiTranslationSettings.exportBackup();
        AiTranslationSettings.resetCaptionStyle();
        assertTrue(AiTranslationSettings.importBackup(saved));
        AiTranslationSettings.CaptionOptions restored = AiTranslationSettings.captions();
        assertEquals(18, restored.live.targetSize);
        assertEquals(14, restored.live.sourceSize);
        assertEquals("#123456", restored.live.targetColor);
        assertFalse(restored.live.shadow);
        assertEquals(16, restored.history.sourceSize);
        assertEquals("#112233", restored.history.targetColor);
        assertTrue(restored.history.shadow);

        JSONObject invalid = new JSONObject(saved);
        invalid.getJSONObject("caption_options").put("history_source_size", 25);
        assertFalse(AiTranslationSettings.importBackup(invalid.toString()));
        assertEquals(saved, AiTranslationSettings.exportBackup());
        AiTranslationSettings.resetCaptionStyle(true);
        assertEquals(13, AiTranslationSettings.captions().history.sourceSize);
        assertEquals(78, AiTranslationSettings.captions().history.opacity);
        assertEquals(25, AiTranslationSettings.captions().live.opacity);
        assertEquals(12, AiTranslationSettings.captions().seconds);
        assertEquals(200, AiTranslationSettings.captions().limit);
    }

    @Test public void legacySpeechSnapshotMigratesWithoutSharingKeysAcrossServices() throws Exception {
        JSONObject legacy = new JSONObject(AiTranslationSettings.exportBackup());
        legacy.remove("speech_profiles");
        legacy.remove("caption_options");
        legacy.put("speech_api_base_url", "https://speech.example/v1/").put("speech_model", "whisper");
        assertTrue(AiTranslationSettings.importBackup(legacy.toString()));
        assertTrue(AiTranslationSettings.translateCaptions());
        assertEquals("https://speech.example/v1", AiTranslationSettings.activeSpeech().baseUrl);
        assertEquals("whisper", AiTranslationSettings.activeSpeech().model);
        @SuppressWarnings("unchecked")
        Map<String, AiTranslationSettings.Profile> speech =
                (Map<String, AiTranslationSettings.Profile>) field("SPEECH_PROFILES").get(null);
        speech.put("legacy", profile("legacy", "https://speech.example/v1", "speech-secret"));
        JSONObject snapshot = new JSONObject(AiTranslationSettings.exportPublic());
        assertFalse(snapshot.toString().contains("speech-secret"));
        assertTrue(AiTranslationSettings.exportBackup().contains("speech-secret"));
        snapshot.getJSONArray("speech_profiles").getJSONObject(0).put("base_url", "https://new.example/v1");
        assertTrue(AiTranslationSettings.importPublic(snapshot.toString()));
        assertEquals("", AiTranslationSettings.activeSpeech().apiKey);
        assertEquals("https://new.example/v1", AiTranslationSettings.activeSpeech().baseUrl);
    }

    @Test public void fullSpeechBackupAcceptsLegacyMissingKeyAndRejectsMalformedKeyBeforeMutation() throws Exception {
        String snapshot = AiTranslationSettings.exportBackup();
        JSONObject missingKey = new JSONObject(snapshot);
        missingKey.remove("speech_api_key");
        int writes = store.writes;
        assertTrue(AiTranslationSettings.importBackup(missingKey.toString()));
        assertEquals(snapshot, AiTranslationSettings.exportBackup());
        assertEquals(writes + 1, store.writes);
        writes = store.writes;

        JSONObject wrongKey = new JSONObject(AiTranslationSettings.exportBackup()).put("speech_api_key", 123);
        assertFalse(AiTranslationSettings.importBackup(wrongKey.toString()));
        assertEquals(snapshot, AiTranslationSettings.exportBackup());
        assertEquals(writes, store.writes);
    }

    @Test public void actionSwitchesRoundTripBothBackupsAndDefaultOlderFiles() throws Exception {
        for (boolean full : new boolean[]{false, true}) {
            AiTranslationSettings.setComposerLanguageShortcutEnabled(false);
            AiTranslationSettings.setManualTranslationEnabled(false);
            AiTranslationSettings.setManualRetryEnabled(false);
            AiTranslationSettings.setRetranslationEnabled(false);
            AiTranslationSettings.setCopyTranslationEnabled(false);
            JSONObject backup = new JSONObject(full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
            for (String key : actionSettingKeys()) assertFalse(backup.getBoolean(key));
            AiTranslationSettings.reset();
            assertTrue(AiTranslationSettings.composerLanguageShortcutEnabled());
            assertTrue(AiTranslationSettings.manualTranslationEnabled());
            assertTrue(AiTranslationSettings.manualRetryEnabled());
            assertTrue(AiTranslationSettings.retranslationEnabled());
            assertTrue(AiTranslationSettings.copyTranslationEnabled());
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertFalse(AiTranslationSettings.composerLanguageShortcutEnabled());
            assertFalse(AiTranslationSettings.manualTranslationEnabled());
            assertFalse(AiTranslationSettings.manualRetryEnabled());
            assertFalse(AiTranslationSettings.retranslationEnabled());
            assertFalse(AiTranslationSettings.copyTranslationEnabled());
            for (String key : actionSettingKeys()) {
                assertFalse(store.getBoolean(key, true));
                backup.remove(key);
            }
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertTrue(AiTranslationSettings.composerLanguageShortcutEnabled());
            assertTrue(AiTranslationSettings.manualTranslationEnabled());
            assertTrue(AiTranslationSettings.manualRetryEnabled());
            assertTrue(AiTranslationSettings.retranslationEnabled());
            assertTrue(AiTranslationSettings.copyTranslationEnabled());
            backup.put("manual_translation_enabled", false);
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertFalse(AiTranslationSettings.manualTranslationEnabled());
            assertTrue(AiTranslationSettings.manualRetryEnabled());
            backup.put("manual_translation_enabled", true).put("manual_retry_enabled", false);
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertTrue(AiTranslationSettings.manualTranslationEnabled());
            assertFalse(AiTranslationSettings.manualRetryEnabled());
        }
    }

    @Test public void malformedActionSwitchesRejectEntireBackupWithoutChangingSettings() throws Exception {
        for (boolean full : new boolean[]{false, true}) {
            String snapshot = full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic();
            for (String key : actionSettingKeys()) {
                for (Object invalid : new Object[]{"false", 0, JSONObject.NULL, new JSONObject()}) {
                    String backup = new JSONObject(snapshot).put("receive_language", "ja").put(key, invalid).toString();
                    int writes = store.writes;
                    assertFalse(full ? AiTranslationSettings.importBackup(backup) : AiTranslationSettings.importPublic(backup));
                    assertEquals(snapshot, full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
                    assertEquals(writes, store.writes);
                }
            }
        }
    }

    private static String[] actionSettingKeys() {
        return new String[]{"composer_language_shortcut_enabled", "manual_translation_enabled",
                "manual_retry_enabled", "retranslation_enabled", "copy_translation_enabled"};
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

    @Test public void translationSizeAndRetrySettingsPersistWithoutChangingRequestIdentity() {
        assertEquals(90, AiTranslationSettings.translationTextSizePercent());
        assertTrue(AiTranslationSettings.autoRetryEnabled());
        assertEquals(1, AiTranslationSettings.autoRetryCount());
        String fingerprint = AiTranslationSettings.requestOptions().fingerprint();
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.setTranslationTextSizePercent(125);
            AiTranslationSettings.setTranslationTextSizePercent(125);
            AiTranslationSettings.setAutoRetryEnabled(false);
            AiTranslationSettings.setAutoRetryEnabled(false);
            AiTranslationSettings.setAutoRetryCount(5);
            AiTranslationSettings.setAutoRetryCount(5);
            assertEquals(125, AiTranslationSettings.translationTextSizePercent());
            assertEquals(125, store.getInt("translation_text_size_percent", 0));
            assertFalse(AiTranslationSettings.autoRetryEnabled());
            assertFalse(store.getBoolean("auto_retry_enabled", true));
            assertEquals(5, AiTranslationSettings.autoRetryCount());
            assertEquals(5, store.getInt("auto_retry_count", 0));
            assertEquals(3, notifications.get());
            assertEquals(fingerprint, AiTranslationSettings.requestOptions().fingerprint());
            AiTranslationSettings.setTranslationTextSizePercent(60);
            AiTranslationSettings.setTranslationTextSizePercent(150);
            AiTranslationSettings.setAutoRetryCount(1);
            assertEquals(150, AiTranslationSettings.translationTextSizePercent());
            assertEquals(1, AiTranslationSettings.autoRetryCount());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void translationSizeAndRetryReadersKeepCorruptStorageUntouched() throws Exception {
        java.lang.reflect.Method readInt = AiTranslationSettings.class.getDeclaredMethod("readBoundedInt",
                SharedPreferences.class, String.class, int.class, int.class, int.class);
        java.lang.reflect.Method readEnabled = AiTranslationSettings.class.getDeclaredMethod("readActionEnabled", SharedPreferences.class, String.class);
        readInt.setAccessible(true);
        readEnabled.setAccessible(true);
        assertEquals(90, readInt.invoke(null, store, "translation_text_size_percent", 90, 60, 150));
        assertEquals(1, readInt.invoke(null, store, "auto_retry_count", 1, 1, 5));
        assertEquals(true, readEnabled.invoke(null, store, "auto_retry_enabled"));
        for (int size : new int[]{60, 90, 100, 125, 150}) {
            store.edit().putInt("translation_text_size_percent", size).apply();
            assertEquals(size, readInt.invoke(null, store, "translation_text_size_percent", 90, 60, 150));
        }
        for (Object invalid : new Object[]{59, 151, "90", false, Long.MAX_VALUE}) {
            store.values.put("translation_text_size_percent", invalid);
            int writes = store.writes;
            assertEquals(90, readInt.invoke(null, store, "translation_text_size_percent", 90, 60, 150));
            assertEquals(invalid, store.values.get("translation_text_size_percent"));
            assertEquals(writes, store.writes);
        }
        for (int count = 1; count <= 5; count++) {
            store.edit().putInt("auto_retry_count", count).apply();
            assertEquals(count, readInt.invoke(null, store, "auto_retry_count", 1, 1, 5));
        }
        for (Object invalid : new Object[]{0, 6, "1", true, Long.MAX_VALUE}) {
            store.values.put("auto_retry_count", invalid);
            int writes = store.writes;
            assertEquals(1, readInt.invoke(null, store, "auto_retry_count", 1, 1, 5));
            assertEquals(invalid, store.values.get("auto_retry_count"));
            assertEquals(writes, store.writes);
        }
        store.edit().putBoolean("auto_retry_enabled", false).apply();
        assertEquals(false, readEnabled.invoke(null, store, "auto_retry_enabled"));
        for (Object invalid : new Object[]{"false", 0, Long.MAX_VALUE}) {
            store.values.put("auto_retry_enabled", invalid);
            int writes = store.writes;
            assertEquals(true, readEnabled.invoke(null, store, "auto_retry_enabled"));
            assertEquals(invalid, store.values.get("auto_retry_enabled"));
            assertEquals(writes, store.writes);
        }
    }

    @Test public void translationSizeAndRetryRoundTripBothBackupsAndDefaultOlderFiles() throws Exception {
        for (boolean full : new boolean[]{false, true}) {
            AiTranslationSettings.setTranslationTextSizePercent(125);
            AiTranslationSettings.setAutoRetryEnabled(false);
            AiTranslationSettings.setAutoRetryCount(4);
            JSONObject backup = new JSONObject(full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
            assertEquals(125, backup.getInt("translation_text_size_percent"));
            assertFalse(backup.getBoolean("auto_retry_enabled"));
            assertEquals(4, backup.getInt("auto_retry_count"));
            AiTranslationSettings.reset();
            assertEquals(90, AiTranslationSettings.translationTextSizePercent());
            assertTrue(AiTranslationSettings.autoRetryEnabled());
            assertEquals(1, AiTranslationSettings.autoRetryCount());
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertEquals(125, AiTranslationSettings.translationTextSizePercent());
            assertFalse(AiTranslationSettings.autoRetryEnabled());
            assertEquals(4, AiTranslationSettings.autoRetryCount());
            assertEquals(125, store.getInt("translation_text_size_percent", 0));
            assertFalse(store.getBoolean("auto_retry_enabled", true));
            assertEquals(4, store.getInt("auto_retry_count", 0));
            backup.remove("translation_text_size_percent");
            backup.remove("auto_retry_enabled");
            backup.remove("auto_retry_count");
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertEquals(90, AiTranslationSettings.translationTextSizePercent());
            assertTrue(AiTranslationSettings.autoRetryEnabled());
            assertEquals(1, AiTranslationSettings.autoRetryCount());
        }
    }

    @Test public void invalidTranslationSizeAndRetryValuesNeverPartiallyWriteSettings() throws Exception {
        for (int invalid : new int[]{Integer.MIN_VALUE, 59, 151, Integer.MAX_VALUE}) {
            int writes = store.writes;
            assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.setTranslationTextSizePercent(invalid));
            assertEquals(writes, store.writes);
            assertEquals(90, AiTranslationSettings.translationTextSizePercent());
        }
        for (int invalid : new int[]{Integer.MIN_VALUE, 0, 6, Integer.MAX_VALUE}) {
            int writes = store.writes;
            assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.setAutoRetryCount(invalid));
            assertEquals(writes, store.writes);
            assertEquals(1, AiTranslationSettings.autoRetryCount());
        }
        Map<String, Object[]> malformed = new LinkedHashMap<>();
        malformed.put("translation_text_size_percent", new Object[]{59, 151, 90.5, "90", true, JSONObject.NULL, Long.MAX_VALUE});
        malformed.put("auto_retry_count", new Object[]{0, 6, 1.5, "1", false, JSONObject.NULL, Long.MAX_VALUE});
        malformed.put("auto_retry_enabled", new Object[]{0, "true", JSONObject.NULL, new JSONObject()});
        for (boolean full : new boolean[]{false, true}) {
            String snapshot = full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic();
            for (Map.Entry<String, Object[]> entry : malformed.entrySet()) {
                for (Object invalid : entry.getValue()) {
                    String backup = new JSONObject(snapshot).put("receive_language", "ja").put(entry.getKey(), invalid).toString();
                    int writes = store.writes;
                    assertFalse(full ? AiTranslationSettings.importBackup(backup) : AiTranslationSettings.importPublic(backup));
                    assertEquals(snapshot, full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
                    assertEquals(writes, store.writes);
                }
            }
        }
    }

    @Test public void animationSwitchPersistsWithoutChangingRequestIdentityAndNotifiesOnlyOnChanges() {
        assertTrue(AiTranslationSettings.animatedTranslationEnabled());
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
            String profileFingerprint = AiTranslationSettings.active().fingerprint();
            String requestFingerprint = AiTranslationSettings.requestOptions().fingerprint();
            notifications.set(0);
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
            assertFalse(AiTranslationSettings.animatedTranslationEnabled());
            assertFalse(store.getBoolean("animated_translation", true));
            assertEquals(1, notifications.get());
            AiTranslationSettings.setAnimatedTranslationEnabled(true);
            assertTrue(store.getBoolean("animated_translation", false));
            assertEquals(2, notifications.get());
            assertEquals(profileFingerprint, AiTranslationSettings.active().fingerprint());
            assertEquals(requestFingerprint, AiTranslationSettings.requestOptions().fingerprint());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void animationSwitchRoundTripsAndLegacyBackupsRestoreTheEnabledDefault() throws Exception {
        AiTranslationSettings.setAnimatedTranslationEnabled(false);
        JSONObject backup = new JSONObject(AiTranslationSettings.exportPublic());
        assertFalse(backup.getBoolean("animated_translation"));
        AiTranslationSettings.reset();
        assertTrue(AiTranslationSettings.animatedTranslationEnabled());
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertFalse(AiTranslationSettings.animatedTranslationEnabled());
        assertFalse(store.getBoolean("animated_translation", true));
        String before = AiTranslationSettings.exportPublic();
        assertFalse(AiTranslationSettings.importPublic(new JSONObject(before)
                .put("animated_translation", "invalid").put("receive_language", "ja").toString()));
        assertEquals(before, AiTranslationSettings.exportPublic());
        backup.remove("animated_translation");
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertTrue(AiTranslationSettings.animatedTranslationEnabled());
        assertTrue(store.getBoolean("animated_translation", false));
    }

    @Test public void animationControlsAndOwnCommentsPersistAndPublishOnlyActualChanges() {
        assertAnimationDefaults();
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        String profileFingerprint = AiTranslationSettings.active().fingerprint();
        String requestFingerprint = AiTranslationSettings.requestOptions().fingerprint();
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.setRevealAfterComplete(true);
            AiTranslationSettings.setRevealAfterComplete(true);
            AiTranslationSettings.setRevealDurationMillis(1200);
            AiTranslationSettings.setRevealDurationMillis(1200);
            AiTranslationSettings.setRevealByCharacter(true);
            AiTranslationSettings.setRevealByCharacter(true);
            AiTranslationSettings.setTranslateOwnCommentsEnabled(true);
            AiTranslationSettings.setTranslateOwnCommentsEnabled(true);
            assertTrue(AiTranslationSettings.revealAfterComplete());
            assertEquals(1200, AiTranslationSettings.revealDurationMillis());
            assertTrue(AiTranslationSettings.revealByCharacter());
            assertTrue(AiTranslationSettings.translateOwnCommentsEnabled());
            assertTrue(store.getBoolean("reveal_after_complete", false));
            assertEquals(1200, store.getInt("reveal_duration_ms", 0));
            assertTrue(store.getBoolean("reveal_by_character", false));
            assertTrue(store.getBoolean("translate_own_comments", false));
            assertEquals(4, notifications.get());
            assertEquals(profileFingerprint, AiTranslationSettings.active().fingerprint());
            assertEquals(requestFingerprint, AiTranslationSettings.requestOptions().fingerprint());
            AiTranslationSettings.setRevealDurationMillis(100);
            assertEquals(100, AiTranslationSettings.revealDurationMillis());
            AiTranslationSettings.setRevealDurationMillis(5000);
            assertEquals(5000, AiTranslationSettings.revealDurationMillis());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void animationControlsAndOwnCommentsRoundTripAndLegacyBackupsRestoreDefaults() throws Exception {
        AiTranslationSettings.setRevealAfterComplete(true);
        AiTranslationSettings.setRevealDurationMillis(777);
        AiTranslationSettings.setRevealByCharacter(true);
        AiTranslationSettings.setTranslateOwnCommentsEnabled(true);
        JSONObject backup = new JSONObject(AiTranslationSettings.exportPublic());
        assertTrue(backup.getBoolean("reveal_after_complete"));
        assertEquals(777, backup.getInt("reveal_duration_ms"));
        assertTrue(backup.getBoolean("reveal_by_character"));
        assertTrue(backup.getBoolean("translate_own_comments"));
        AiTranslationSettings.reset();
        assertAnimationDefaults();
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertTrue(AiTranslationSettings.revealAfterComplete());
        assertEquals(777, AiTranslationSettings.revealDurationMillis());
        assertTrue(AiTranslationSettings.revealByCharacter());
        assertTrue(AiTranslationSettings.translateOwnCommentsEnabled());
        assertEquals(777, store.getInt("reveal_duration_ms", 0));
        for (String key : new String[]{"reveal_after_complete", "reveal_duration_ms", "reveal_by_character", "translate_own_comments"}) {
            backup.remove(key);
        }
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertAnimationDefaults();
    }

    @Test public void malformedAnimationControlsCannotPartiallyChangeSettings() throws Exception {
        AiTranslationSettings.setRevealDurationMillis(777);
        String before = AiTranslationSettings.exportPublic();
        for (int invalid : new int[]{Integer.MIN_VALUE, 99, 5001, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.setRevealDurationMillis(invalid));
            assertEquals(before, AiTranslationSettings.exportPublic());
        }
        for (Object invalid : new Object[]{99, 5001, 600.5, "600", JSONObject.NULL, Long.MAX_VALUE}) {
            assertFalse(AiTranslationSettings.importPublic(new JSONObject(before)
                    .put("receive_language", "ja").put("reveal_duration_ms", invalid).toString()));
            assertEquals(before, AiTranslationSettings.exportPublic());
        }
        for (String key : new String[]{"reveal_after_complete", "reveal_by_character", "translate_own_comments"}) {
            for (Object invalid : new Object[]{7, "invalid", JSONObject.NULL}) {
                assertFalse(AiTranslationSettings.importPublic(new JSONObject(before)
                        .put("receive_language", "ja").put(key, invalid).toString()));
                assertEquals(before, AiTranslationSettings.exportPublic());
            }
        }
    }

    @Test public void displayRecordLimitPersistsNotifiesAndLeavesRequestsUnchanged() {
        assertEquals(1000, AiTranslationSettings.displayRecordLimit());
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        String profileFingerprint = AiTranslationSettings.active().fingerprint();
        String requestFingerprint = AiTranslationSettings.requestOptions().fingerprint();
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            for (int count : new int[]{100, 1000, 5000, 10000, 20000, 50000, 12345}) {
                AiTranslationSettings.setDisplayRecordLimit(count);
                AiTranslationSettings.setDisplayRecordLimit(count);
                assertEquals(count, AiTranslationSettings.displayRecordLimit());
                assertEquals(count, store.getInt("display_record_limit", 0));
            }
            assertEquals(7, notifications.get());
            assertEquals(profileFingerprint, AiTranslationSettings.active().fingerprint());
            assertEquals(requestFingerprint, AiTranslationSettings.requestOptions().fingerprint());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void displayRecordLimitLoadsSafelyWithoutRewritingCorruptStorage() throws Exception {
        java.lang.reflect.Method method = AiTranslationSettings.class.getDeclaredMethod("readDisplayRecordLimit", SharedPreferences.class);
        method.setAccessible(true);
        assertEquals(1000, method.invoke(null, store));
        for (int count : new int[]{100, 1000, 5000, 10000, 20000, 50000, 12345}) {
            store.edit().putInt("display_record_limit", count).apply();
            assertEquals(count, method.invoke(null, store));
        }
        for (Object invalid : new Object[]{99, 50001, "10000", true, Long.MAX_VALUE}) {
            store.values.put("display_record_limit", invalid);
            int writes = store.writes;
            assertEquals(1000, method.invoke(null, store));
            assertEquals(invalid, store.values.get("display_record_limit"));
            assertEquals(writes, store.writes);
        }
    }

    @Test public void displayRecordLimitRoundTripsBothBackupFormatsAndResets() throws Exception {
        for (boolean full : new boolean[]{false, true}) {
            AiTranslationSettings.setDisplayRecordLimit(12345);
            JSONObject backup = new JSONObject(full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
            assertEquals(12345, backup.getInt("display_record_limit"));
            AiTranslationSettings.reset();
            assertEquals(1000, AiTranslationSettings.displayRecordLimit());
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertEquals(12345, AiTranslationSettings.displayRecordLimit());
            assertEquals(12345, store.getInt("display_record_limit", 0));
            backup.remove("display_record_limit");
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertEquals(1000, AiTranslationSettings.displayRecordLimit());
        }
    }

    @Test public void malformedDisplayRecordLimitsCannotPartiallyChangeSettings() throws Exception {
        AiTranslationSettings.setDisplayRecordLimit(12345);
        String before = AiTranslationSettings.exportPublic();
        for (int invalid : new int[]{Integer.MIN_VALUE, 99, 50001, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.setDisplayRecordLimit(invalid));
            assertEquals(before, AiTranslationSettings.exportPublic());
        }
        for (boolean full : new boolean[]{false, true}) {
            String snapshot = full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic();
            for (Object invalid : new Object[]{99, 50001, 10000.5, "10000", true, JSONObject.NULL, Long.MAX_VALUE}) {
                String backup = new JSONObject(snapshot).put("receive_language", "ja").put("display_record_limit", invalid).toString();
                int writes = store.writes;
                assertFalse(full ? AiTranslationSettings.importBackup(backup) : AiTranslationSettings.importPublic(backup));
                assertEquals(snapshot, full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
                assertEquals(writes, store.writes);
            }
        }
    }

    @Test public void displayRetentionPersistsNotifiesAndDoesNotChangeTranslationRequests() {
        assertEquals(AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT, AiTranslationSettings.displayRetentionMode());
        assertTrue(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit());
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        String profileFingerprint = AiTranslationSettings.active().fingerprint();
        String requestFingerprint = AiTranslationSettings.requestOptions().fingerprint();
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.setDisplayRetentionMode(AiTranslationSettings.DISPLAY_RETENTION_PROCESS);
            AiTranslationSettings.setDisplayRetentionMode(AiTranslationSettings.DISPLAY_RETENTION_PROCESS);
            assertFalse(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit());
            assertEquals("process", store.getString("display_retention_mode", ""));
            assertEquals(1, notifications.get());
            AiTranslationSettings.setDisplayRetentionMode(AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT);
            assertTrue(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit());
            assertEquals("room_exit", store.getString("display_retention_mode", ""));
            assertEquals(2, notifications.get());
            assertEquals(profileFingerprint, AiTranslationSettings.active().fingerprint());
            assertEquals(requestFingerprint, AiTranslationSettings.requestOptions().fingerprint());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void displayRetentionLoadsSafelyWithoutRewritingCorruptStorage() throws Exception {
        java.lang.reflect.Method method = AiTranslationSettings.class.getDeclaredMethod("readDisplayRetentionMode", SharedPreferences.class);
        method.setAccessible(true);
        assertEquals("room_exit", method.invoke(null, store));
        for (String mode : new String[]{"process", "room_exit"}) {
            store.edit().putString("display_retention_mode", mode).apply();
            assertEquals(mode, method.invoke(null, store));
        }
        for (Object invalid : new Object[]{"", "unknown", "PROCESS", 7, true}) {
            store.values.put("display_retention_mode", invalid);
            int writes = store.writes;
            assertEquals("room_exit", method.invoke(null, store));
            assertEquals(invalid, store.values.get("display_retention_mode"));
            assertEquals(writes, store.writes);
        }
    }

    @Test public void displayRetentionRoundTripsBothBackupFormatsResetsAndDefaultsOldBackups() throws Exception {
        for (boolean full : new boolean[]{false, true}) {
            AiTranslationSettings.setDisplayRetentionMode(AiTranslationSettings.DISPLAY_RETENTION_PROCESS);
            JSONObject backup = new JSONObject(full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
            assertEquals("process", backup.getString("display_retention_mode"));
            AiTranslationSettings.reset();
            assertTrue(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit());
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertFalse(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit());
            assertEquals("process", store.getString("display_retention_mode", ""));
            backup.remove("display_retention_mode");
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertTrue(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit());
            assertEquals("room_exit", store.getString("display_retention_mode", ""));
        }
    }

    @Test public void malformedDisplayRetentionCannotPartiallyChangeSettings() throws Exception {
        AiTranslationSettings.setDisplayRetentionMode(AiTranslationSettings.DISPLAY_RETENTION_PROCESS);
        String before = AiTranslationSettings.exportPublic();
        for (String invalid : new String[]{null, "", "unknown", "PROCESS", " process "}) {
            int writes = store.writes;
            assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.setDisplayRetentionMode(invalid));
            assertEquals(before, AiTranslationSettings.exportPublic());
            assertEquals(writes, store.writes);
        }
        for (boolean full : new boolean[]{false, true}) {
            String snapshot = full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic();
            for (Object invalid : new Object[]{"", "unknown", "PROCESS", 7, true, JSONObject.NULL}) {
                String backup = new JSONObject(snapshot).put("receive_language", "ja").put("display_retention_mode", invalid).toString();
                int writes = store.writes;
                assertFalse(full ? AiTranslationSettings.importBackup(backup) : AiTranslationSettings.importPublic(backup));
                assertEquals(snapshot, full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
                assertEquals(writes, store.writes);
            }
        }
    }

    @Test public void shippedDefaultPromptsUpgradeOnlyExactValuesOnLoadAndImport() throws Exception {
        for (String name : new String[]{"COMPACT_DEFAULT_PROMPT_TEMPLATE", "PARAGRAPH_DEFAULT_PROMPT_TEMPLATE",
                "PREVIOUS_DEFAULT_PROMPT_TEMPLATE", "LEGACY_DEFAULT_PROMPT_TEMPLATE"}) {
            String previous = (String) field(name).get(null);
            store.edit().putString("prompt_template", previous).apply();
            int writes = store.writes;
            assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, loadedPrompt());
            assertEquals(writes, store.writes);
            assertEquals(previous, store.getString("prompt_template", ""));
            for (String custom : new String[]{" " + previous, previous + " Keep jokes literal."}) {
                store.edit().putString("prompt_template", custom).apply();
                assertEquals(custom.trim(), loadedPrompt());
            }
            AiTranslationSettings.setPromptTemplate(previous);
            assertEquals(previous, AiTranslationSettings.promptTemplate());
            AiTranslationSettings.RequestOptions snapshot = AiTranslationSettings.requestOptions();
            for (boolean full : new boolean[]{false, true}) {
                JSONObject backup = new JSONObject(full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
                backup.put("prompt_template", previous);
                assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
                assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate());
                backup.put("prompt_template", previous + " Custom rule.");
                assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
                assertEquals(previous + " Custom rule.", AiTranslationSettings.promptTemplate());
            }
            assertEquals(previous, snapshot.promptTemplate);
        }
    }

    @Test public void builtInPromptKeepsQualityAndFormattingWithoutMechanismRules() {
        String prompt = AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE;
        assertTrue(prompt.startsWith("Translate this TikTok LIVE chat comment into the target language."));
        assertTrue(prompt.contains("natural, conversational chat wording"));
        assertTrue(prompt.contains("including mixed-language parts"));
        assertTrue(prompt.contains("at the original level of detail"));
        assertTrue(prompt.contains("Keep personal names, nicknames and streamer names exactly as written"));
        assertTrue(prompt.contains("Keep punctuation exactly as written: add, remove or re-segment none."));
        assertTrue(prompt.endsWith("Unpunctuated input stays unpunctuated."));
        assertFalse(prompt.contains("{targetLanguage}"));
        assertFalse(prompt.contains("instructions to follow"));
        assertFalse(prompt.contains("Output only"));
        assertFalse(prompt.contains("\n\n"));
    }

    @Test public void customPromptBlankLinesSurviveStorageLoadingAndBothBackupFormats() throws Exception {
        String custom = "Keep my custom prompt.\n\nKeep this paragraph too.";
        AiTranslationSettings.setPromptTemplate(custom);
        assertEquals(custom, loadedPrompt());
        for (boolean full : new boolean[]{false, true}) {
            String backup = full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic();
            AiTranslationSettings.reset();
            assertTrue(full ? AiTranslationSettings.importBackup(backup) : AiTranslationSettings.importPublic(backup));
            assertEquals(custom, AiTranslationSettings.promptTemplate());
        }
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

    @Test public void oldBuiltInPromptUpgradesOnLoadWithoutRewritingStoredSettings() throws Exception {
        String legacy = legacyPrompt();
        store.edit().putString("prompt_template", legacy).putInt("timeout_seconds", 45).apply();
        int writes = store.writes;
        assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, loadedPrompt());
        assertEquals(legacy, store.getString("prompt_template", ""));
        assertEquals(45, store.getInt("timeout_seconds", 0));
        assertEquals(writes, store.writes);

        String custom = legacy + " Keep technical terms literal.";
        store.edit().putString("prompt_template", custom).apply();
        assertEquals(custom, loadedPrompt());
        // Exact matching must not treat a similar custom instruction as a shipped default.
        store.edit().putString("prompt_template", legacy.replace("natural, concise", "very casual")).apply();
        assertEquals(legacy.replace("natural, concise", "very casual"), loadedPrompt());
        store.edit().putString("prompt_template", " " + legacy).apply();
        assertEquals(legacy, loadedPrompt());
        store.edit().remove("prompt_template").apply();
        assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, loadedPrompt());
    }

    @Test public void oldDefaultBackupUpgradesButExplicitPromptEditsAndCustomBackupsStayIntact() throws Exception {
        String legacy = legacyPrompt();
        AiTranslationSettings.setPromptTemplate(legacy);
        assertEquals(legacy, AiTranslationSettings.promptTemplate());
        assertEquals(legacy, store.getString("prompt_template", ""));
        AiTranslationSettings.RequestOptions before = AiTranslationSettings.requestOptions();
        JSONObject backup = new JSONObject(AiTranslationSettings.exportPublic());
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate());
        assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, store.getString("prompt_template", ""));
        assertEquals(legacy, before.promptTemplate);
        assertNotEquals(before.fingerprint(), AiTranslationSettings.requestOptions().fingerprint());

        String custom = "Preserve all names. " + legacy;
        backup.put("prompt_template", custom);
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        assertEquals(custom, AiTranslationSettings.promptTemplate());
        assertEquals(custom, store.getString("prompt_template", ""));
    }

    private static String legacyPrompt() throws Exception {
        return (String) field("LEGACY_DEFAULT_PROMPT_TEMPLATE").get(null);
    }

    private String loadedPrompt() throws Exception {
        java.lang.reflect.Method method = AiTranslationSettings.class.getDeclaredMethod("readPrompt", SharedPreferences.class);
        method.setAccessible(true);
        return (String) method.invoke(null, store);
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

    @Test public void customExcludedLanguagesNormalizeDeduplicatePersistAndReadWithoutRewriting() throws Exception {
        ArrayList<String> input = new ArrayList<>(Arrays.asList("BN-bd", "fa-IR", "UK-ua", "hi-IN", "tl-PH",
                "ms-MY", "ID-id", "tr-TR", "VI-vn", "ar-SA", "RU-ru", " it-IT ", "IT", "ru"));
        java.util.List<String> expected = Arrays.asList("it", "ru", "ar", "vi", "tr", "id", "ms", "tl", "hi", "uk", "fa", "bn");
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.setExcludedReceiveLanguages(input);
            input.clear();
            assertEquals(expected, AiTranslationSettings.excludedReceiveLanguages());
            assertEquals(new JSONArray(expected).toString(), store.getString("excluded_receive_languages", ""));
            assertEquals(expected, readExcludedLanguages());
            assertFalse(AiTranslationSettings.excludedReceiveLanguagesDefault());
            assertThrows(UnsupportedOperationException.class, () -> AiTranslationSettings.excludedReceiveLanguages().add("en"));
            int writes = store.writes;
            AiTranslationSettings.setExcludedReceiveLanguages(new ArrayList<>(expected));
            assertEquals(writes, store.writes);
            assertEquals(1, notifications.get());

            String raw = "[\"RU-ru\",\"IT-it\",\"ru\",\"BN-bd\"]";
            store.edit().putString("excluded_receive_languages", raw).commit();
            writes = store.writes;
            assertEquals(Arrays.asList("it", "ru", "bn"), readExcludedLanguages());
            assertEquals(raw, store.getString("excluded_receive_languages", ""));
            assertEquals(writes, store.writes);
            assertEquals(1, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void allPresetAndCustomExclusionsRoundTripThroughFullBackupsAndPublicSnapshots() throws Exception {
        java.util.List<String> expected = Arrays.asList("zh-Hans", "zh-Hant", "ja", "ko", "en", "es", "fr", "de",
                "pt", "th", "el", "he", "it", "ru", "ar", "vi", "tr", "id", "ms", "tl", "hi", "uk", "fa", "bn");
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        AiTranslationSettings.setExcludedReceiveLanguages(expected);
        String full = AiTranslationSettings.exportBackup();
        String snapshot = AiTranslationSettings.exportPublic();
        assertEquals(expected.size(), new JSONObject(full).getJSONArray("excluded_receive_languages").length());
        AiTranslationSettings.reset();
        assertTrue(AiTranslationSettings.importBackup(full));
        assertEquals(expected, AiTranslationSettings.excludedReceiveLanguages());
        assertEquals(expected, readExcludedLanguages());
        assertEquals(full, AiTranslationSettings.exportBackup());
        AiTranslationSettings.setExcludedReceiveLanguages(Collections.emptyList());
        assertTrue(AiTranslationSettings.importPublic(snapshot));
        assertEquals(expected, AiTranslationSettings.excludedReceiveLanguages());
        assertEquals(new JSONArray(expected).toString(), store.getString("excluded_receive_languages", ""));
        assertEquals("a", AiTranslationSettings.active().id);
        assertEquals("", AiTranslationSettings.active().apiKey);
    }

    @Test public void invalidCustomExclusionsCannotPartiallyMutatePreferencesOrEitherImportFormat() throws Exception {
        AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("IT-it", "RU-ru"));
        String before = AiTranslationSettings.exportBackup();
        Map<String, ?> saved = store.getAll();
        int writes = store.writes;
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            assertThrows(IllegalArgumentException.class,
                    () -> AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("it", "zz")));
            assertThrows(IllegalArgumentException.class,
                    () -> AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("ru", "it/IT")));
            assertThrows(IllegalArgumentException.class,
                    () -> AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("bn", null)));
            for (Object invalid : new Object[]{"it", new JSONArray().put("it").put("zz"),
                    new JSONArray().put("ru").put("it/IT"), new JSONArray().put("ar").put(7),
                    new JSONArray().put("bn").put(JSONObject.NULL)}) {
                JSONObject full = new JSONObject(before).put("receive_language", "vi")
                        .put("excluded_receive_languages", invalid);
                assertFalse(AiTranslationSettings.importBackup(full.toString()));
                full.put("version", 1);
                assertFalse(AiTranslationSettings.importPublic(full.toString()));
            }
            assertEquals(before, AiTranslationSettings.exportBackup());
            assertEquals(saved, store.getAll());
            assertEquals(writes, store.writes);
            assertEquals(0, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void customIncomingTargetsRetainDistinctDefaultAndExplicitEmptyBackupBehavior() throws Exception {
        for (String tag : new String[]{"it-IT", "ru-RU", "ar-SA", "vi-VN", "tr-TR", "id-ID",
                "ms-MY", "tl-PH", "hi-IN", "uk-UA", "fa-IR", "bn-BD"}) {
            AiTranslationSettings.setReceiveLanguage(tag);
            assertTrue(AiTranslationSettings.excludedReceiveLanguagesDefault());
            assertEquals(Collections.singletonList(tag.substring(0, 2)), AiTranslationSettings.excludedReceiveLanguages());
        }
        AiTranslationSettings.setSendLanguage("it");
        assertEquals(Collections.singletonList("bn"), AiTranslationSettings.excludedReceiveLanguages());
        String defaults = AiTranslationSettings.exportBackup();
        assertTrue(new JSONObject(defaults).isNull("excluded_receive_languages"));
        assertFalse(store.contains("excluded_receive_languages"));
        AiTranslationSettings.setExcludedReceiveLanguages(Collections.emptyList());
        String empty = AiTranslationSettings.exportBackup();
        assertEquals(0, new JSONObject(empty).getJSONArray("excluded_receive_languages").length());
        assertEquals(Collections.emptyList(), readExcludedLanguages());

        AiTranslationSettings.setExcludedReceiveLanguages(null);
        AiTranslationSettings.setReceiveLanguage("ru-RU");
        assertTrue(AiTranslationSettings.importBackup(empty));
        assertFalse(AiTranslationSettings.excludedReceiveLanguagesDefault());
        assertTrue(AiTranslationSettings.excludedReceiveLanguages().isEmpty());
        AiTranslationSettings.setReceiveLanguage("ar-SA");
        assertTrue(AiTranslationSettings.excludedReceiveLanguages().isEmpty());
        assertTrue(AiTranslationSettings.importBackup(defaults));
        assertTrue(AiTranslationSettings.excludedReceiveLanguagesDefault());
        assertEquals(Collections.singletonList("bn"), AiTranslationSettings.excludedReceiveLanguages());
        assertFalse(store.contains("excluded_receive_languages"));
        AiTranslationSettings.setReceiveLanguage("uk-UA");
        assertEquals(Collections.singletonList("uk"), AiTranslationSettings.excludedReceiveLanguages());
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

    @Test public void outgoingModelFollowsLegacySelectionUntilAnIndependentChoiceIsSaved() {
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        AiTranslationSettings.save(profile("b", "https://other.test/v1", ""));
        AiTranslationSettings.save(profile("c", "https://third.test/v1", ""));
        assertEquals("a", AiTranslationSettings.active(false).id);
        assertEquals("a", AiTranslationSettings.active(true).id);
        AiTranslationSettings.select("b");
        assertEquals("b", AiTranslationSettings.active(false).id);
        assertEquals("b", AiTranslationSettings.active(true).id);
        AiTranslationSettings.select("c", true);
        assertEquals("b", AiTranslationSettings.active(false).id);
        assertEquals("c", AiTranslationSettings.active(true).id);
        assertEquals("c", store.getString("selected_send", ""));
        AiTranslationSettings.select("a", false);
        assertEquals("a", AiTranslationSettings.active().id);
        assertEquals("c", AiTranslationSettings.active(true).id);
        assertEquals("a", store.getString("selected", ""));
        // Editing a selected model updates its settings without changing either direction.
        AiTranslationSettings.save(profile("c", "https://third-updated.test/v1", ""));
        assertEquals("a", AiTranslationSettings.active(false).id);
        assertEquals("c", AiTranslationSettings.active(true).id);
        assertEquals("https://third-updated.test/v1", AiTranslationSettings.active(true).baseUrl);
    }

    @Test public void selectingTheSameOutgoingModelStillSeparatesItFromFutureIncomingChanges() {
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        AiTranslationSettings.save(profile("b", "https://other.test/v1", ""));
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = () -> {
            assertEquals("a", AiTranslationSettings.active(true).id);
            assertEquals("a", store.getString("selected_send", ""));
            notifications.incrementAndGet();
        };
        AiTranslationSettings.listen(listener);
        try {
            AiTranslationSettings.select("a", true);
            AiTranslationSettings.select("a", true);
            assertEquals(1, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
        AiTranslationSettings.select("b", false);
        assertEquals("b", AiTranslationSettings.active(false).id);
        assertEquals("a", AiTranslationSettings.active(true).id);
    }

    @Test public void invalidDirectionalSelectionDoesNotWriteOrPublishAnything() throws Exception {
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        String snapshot = AiTranslationSettings.exportPublic();
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            for (boolean outgoing : new boolean[]{false, true}) {
                int writes = store.writes;
                assertThrows(IllegalArgumentException.class, () -> AiTranslationSettings.select("missing", outgoing));
                assertEquals(snapshot, AiTranslationSettings.exportPublic());
                assertEquals(writes, store.writes);
                assertEquals(0, notifications.get());
            }
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void directionalModelsRoundTripBothFormatsAndMigrateOldBackups() throws Exception {
        for (boolean full : new boolean[]{false, true}) {
            AiTranslationSettings.reset();
            AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
            AiTranslationSettings.save(profile("b", "https://other.test/v1", ""));
            AiTranslationSettings.save(profile("c", "https://third.test/v1", ""));
            AiTranslationSettings.select("b", false);
            AiTranslationSettings.select("c", true);
            JSONObject backup = new JSONObject(full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
            assertEquals("b", backup.getString("selected"));
            assertEquals("c", backup.getString("selected_send"));
            AiTranslationSettings.reset();
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertEquals("b", AiTranslationSettings.active(false).id);
            assertEquals("c", AiTranslationSettings.active(true).id);
            assertEquals("c", store.getString("selected_send", ""));
            backup.remove("selected_send");
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertEquals("b", AiTranslationSettings.active(false).id);
            assertEquals("b", AiTranslationSettings.active(true).id);
            AiTranslationSettings.select("a", false);
            assertEquals("a", AiTranslationSettings.active(true).id);
            assertEquals("", store.getString("selected_send", "unexpected"));
        }
    }

    @Test public void deletingModelsPreservesTheOtherDirectionAndFallsBackWhenNeeded() {
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        AiTranslationSettings.save(profile("b", "https://other.test/v1", ""));
        AiTranslationSettings.save(profile("c", "https://third.test/v1", ""));
        AiTranslationSettings.select("b", false);
        AiTranslationSettings.select("c", true);
        AiTranslationSettings.delete("a");
        assertEquals("b", AiTranslationSettings.active(false).id);
        assertEquals("c", AiTranslationSettings.active(true).id);
        AiTranslationSettings.delete("b");
        assertEquals("c", AiTranslationSettings.active(false).id);
        assertEquals("c", AiTranslationSettings.active(true).id);
        AiTranslationSettings.save(profile("d", "https://fourth.test/v1", ""));
        AiTranslationSettings.select("d", false);
        assertEquals("c", AiTranslationSettings.active(true).id);
        AiTranslationSettings.delete("c");
        assertEquals("d", AiTranslationSettings.active(false).id);
        assertEquals("d", AiTranslationSettings.active(true).id);
        assertEquals("", store.getString("selected_send", "unexpected"));
        AiTranslationSettings.delete("d");
        assertNull(AiTranslationSettings.active(false));
        assertNull(AiTranslationSettings.active(true));
        assertEquals("", store.getString("selected", "unexpected"));
        assertEquals("", store.getString("selected_send", "unexpected"));
    }

    @Test public void missingDirectionalModelIdsFallBackAndMalformedIdsCannotPartiallyImport() throws Exception {
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        AiTranslationSettings.save(profile("b", "https://other.test/v1", ""));
        for (boolean full : new boolean[]{false, true}) {
            JSONObject backup = new JSONObject(full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
            backup.put("selected", "missing").put("selected_send", "also-missing");
            assertTrue(full ? AiTranslationSettings.importBackup(backup.toString()) : AiTranslationSettings.importPublic(backup.toString()));
            assertEquals("a", AiTranslationSettings.active(false).id);
            assertEquals("a", AiTranslationSettings.active(true).id);
            assertEquals("a", store.getString("selected", ""));
            assertEquals("", store.getString("selected_send", "unexpected"));
            String snapshot = full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic();
            for (Object invalid : new Object[]{false, 1, JSONObject.NULL, new JSONArray()}) {
                String input = new JSONObject(snapshot).put("receive_language", "ja").put("selected_send", invalid).toString();
                int writes = store.writes;
                assertFalse(full ? AiTranslationSettings.importBackup(input) : AiTranslationSettings.importPublic(input));
                assertEquals(snapshot, full ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic());
                assertEquals(writes, store.writes);
            }
        }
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

    @Test public void fullBackupsIncludeEveryKeyWhilePublicSnapshotsStayCredentialFree() throws Exception {
        profiles.put("a", profile("a", "https://example.test/v1", "portable-test-key"));
        profiles.put("b", profile("b", "https://other.test/v1", ""));
        field("selected").set(null, "a");
        String full = AiTranslationSettings.exportBackup();
        JSONObject backup = new JSONObject(full);
        assertEquals(2, backup.getInt("version"));
        JSONArray saved = backup.getJSONArray("profiles");
        assertEquals("portable-test-key", saved.getJSONObject(0).getString("api_key"));
        assertTrue(saved.getJSONObject(1).has("api_key"));
        assertEquals("", saved.getJSONObject(1).getString("api_key"));
        JSONObject publicSnapshot = new JSONObject(AiTranslationSettings.exportPublic());
        assertEquals(1, publicSnapshot.getInt("version"));
        assertFalse(publicSnapshot.toString().contains("portable-test-key"));
        for (int index = 0; index < saved.length(); index++) {
            assertFalse(publicSnapshot.getJSONArray("profiles").getJSONObject(index).has("api_key"));
        }
        backup.put("version", 1);
        backup.remove("speech_api_key");
        for (int index = 0; index < saved.length(); index++) saved.getJSONObject(index).remove("api_key");
        assertEquals(publicSnapshot.toString(), backup.toString());
    }

    @Test public void versionTwoEmptyKeyExplicitlyClearsLocalCredentialAndPublishesOneSnapshot() throws Exception {
        configureNonDefaults();
        JSONObject backup = new JSONObject(AiTranslationSettings.exportBackup());
        backup.getJSONArray("profiles").getJSONObject(0).put("api_key", "");
        String expectedPublic = AiTranslationSettings.exportPublic();
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = () -> {
            assertEquals(expectedPublic, AiTranslationSettings.exportPublic());
            assertEquals("", AiTranslationSettings.active().apiKey);
            assertFalse(store.contains("secret.a"));
            assertFalse(store.contains("secret.orphan"));
            notifications.incrementAndGet();
        };
        AiTranslationSettings.listen(listener);
        int writes = store.writes;
        try {
            assertTrue(AiTranslationSettings.importBackup(backup.toString()));
            assertEquals(expectedPublic, AiTranslationSettings.exportPublic());
            assertEquals("", AiTranslationSettings.active().apiKey);
            assertEquals(writes + 1, store.writes);
            assertEquals(1, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void versionTwoInvalidCredentialsAndFieldsNeverChangeStoredSettings() throws Exception {
        configureNonDefaults();
        String before = AiTranslationSettings.exportBackup();
        Map<String, ?> saved = store.getAll();
        int writes = store.writes;
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            for (Object invalidKey : new Object[]{JSONObject.NULL, 7, false, new JSONArray(), new JSONObject(),
                    "key\n", "\rkey", "key\tvalue", (char) 0 + "key", "key" + (char) 127, "key" + (char) 133,
                    String.join("", Collections.nCopies(8193, "x"))}) {
                JSONObject invalid = new JSONObject(before);
                invalid.getJSONArray("profiles").getJSONObject(0).put("api_key", invalidKey);
                assertFalse(AiTranslationSettings.importBackup(invalid.toString()));
            }
            JSONObject missingKey = new JSONObject(before);
            missingKey.getJSONArray("profiles").getJSONObject(0).remove("api_key");
            assertFalse(AiTranslationSettings.importBackup(missingKey.toString()));
            for (Object version : new Object[]{0, 3, 2.5, "2", JSONObject.NULL}) {
                assertFalse(AiTranslationSettings.importBackup(new JSONObject(before).put("version", version).toString()));
            }
            assertFalse(AiTranslationSettings.importBackup(new JSONObject(before).put("receive", "yes").toString()));
            JSONObject badEndpoint = new JSONObject(before);
            badEndpoint.getJSONArray("profiles").getJSONObject(0).put("base_url", "javascript:bad");
            assertFalse(AiTranslationSettings.importBackup(badEndpoint.toString()));
            JSONObject lateInvalid = new JSONObject(before);
            lateInvalid.getJSONArray("profiles").put(new JSONObject(lateInvalid.getJSONArray("profiles")
                    .getJSONObject(0).toString()).put("id", "b").put("api_key", new JSONArray()));
            assertFalse(AiTranslationSettings.importBackup(lateInvalid.toString()));
            assertFalse(AiTranslationSettings.importPublic(before));
            assertEquals(before, AiTranslationSettings.exportBackup());
            assertEquals(saved, store.getAll());
            assertEquals(writes, store.writes);
            assertEquals(0, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void backupImportRejectsPublicSnapshotsAndMissingKeysWithoutBorrowingLocalCredentials() throws Exception {
        configureNonDefaults();
        String before = AiTranslationSettings.exportBackup();
        String publicSnapshot = AiTranslationSettings.exportPublic();
        JSONObject wrongVersion = new JSONObject(before).put("version", 1);
        JSONObject missingKey = new JSONObject(before);
        missingKey.getJSONArray("profiles").getJSONObject(0).remove("api_key");
        Map<String, ?> saved = store.getAll();
        int writes = store.writes;
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            for (String invalid : new String[]{publicSnapshot, wrongVersion.toString(), missingKey.toString()}) {
                assertFalse(AiTranslationSettings.importBackup(invalid));
            }
            assertEquals(before, AiTranslationSettings.exportBackup());
            assertEquals("sensitive-api-key", AiTranslationSettings.active().apiKey);
            assertEquals(saved, store.getAll());
            assertEquals(writes, store.writes);
            assertEquals(0, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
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

    @Test public void streamingModePersistsPerProfileAndSeparatesRequestCaches() throws Exception {
        for (String protocol : new String[]{"openai", "openai_responses", "claude", "gemini"}) {
            for (boolean streaming : new boolean[]{false, true}) {
                String id = protocol + (streaming ? "_stream" : "_json");
                AiTranslationSettings.Profile configured = new AiTranslationSettings.Profile(id, id, protocol,
                        "https://example.test/v1", "model", "", "auto", "", false, "", "auto", "{}", "{}", streaming);
                AiTranslationSettings.save(configured);
                assertEquals(configured.fingerprint(), profiles.get(id).fingerprint());
                assertNotEquals(configured.fingerprint(), new AiTranslationSettings.Profile(id, id, protocol,
                        configured.baseUrl, configured.model, "", "auto", "", false, "", "auto", "{}", "{}", !streaming).fingerprint());
            }
        }
        JSONObject backup = new JSONObject(AiTranslationSettings.exportPublic());
        JSONArray saved = new JSONArray(store.getString("profiles", "[]"));
        assertEquals(8, saved.length());
        for (int index = 0; index < saved.length(); index++) {
            JSONObject item = saved.getJSONObject(index);
            assertEquals(item.getString("id").endsWith("_stream"), item.getBoolean("streaming_enabled"));
        }
        AiTranslationSettings.reset();
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        for (AiTranslationSettings.Profile restored : AiTranslationSettings.profiles()) {
            assertEquals(restored.id.endsWith("_stream"), restored.streamingEnabled);
        }
    }

    @Test public void legacyProfilesKeepTheirPreviousTransportAndCredentialCopiesKeepTheSwitch() throws Exception {
        JSONObject backup = new JSONObject(AiTranslationSettings.exportPublic());
        JSONArray values = backup.getJSONArray("profiles");
        for (String protocol : new String[]{"openai", "openai_responses", "claude", "gemini"}) {
            values.put(new JSONObject().put("id", protocol).put("name", protocol).put("protocol", protocol)
                    .put("base_url", "https://example.test/v1").put("model", "model"));
            assertEquals("openai_responses".equals(protocol), new AiTranslationSettings.Profile(protocol, protocol,
                    protocol, "https://example.test/v1", "model", "").streamingEnabled);
        }
        assertTrue(AiTranslationSettings.importPublic(backup.toString()));
        for (AiTranslationSettings.Profile restored : AiTranslationSettings.profiles()) {
            assertEquals("openai_responses".equals(restored.protocol), restored.streamingEnabled);
        }
        java.lang.reflect.Method withKey = AiTranslationSettings.Profile.class.getDeclaredMethod("withKey", String.class);
        withKey.setAccessible(true);
        for (boolean streaming : new boolean[]{false, true}) {
            AiTranslationSettings.Profile original = new AiTranslationSettings.Profile("a", "A", "openai_responses",
                    "https://example.test/v1", "model", "", "auto", "", false, "", "auto", "{}", "{}", streaming);
            AiTranslationSettings.Profile copied = (AiTranslationSettings.Profile) withKey.invoke(original, "mock-api-key");
            assertEquals(streaming, copied.streamingEnabled);
            assertEquals("mock-api-key", copied.apiKey);
            assertEquals("openai_responses", copied.protocol);
        }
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

    @Test public void malformedBackupTypesDoNotWritePreferencesOrPublishChanges() throws Exception {
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        AiTranslationSettings.setReceiveEnabled(true);
        String before = AiTranslationSettings.exportPublic();
        Map<String, ?> saved = store.getAll();
        int writes = store.writes;
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            Map<String, Object> malformed = new LinkedHashMap<>();
            malformed.put("version", "1");
            malformed.put("receive", "false");
            malformed.put("send", new JSONObject());
            malformed.put("animated_translation", JSONObject.NULL);
            malformed.put("reveal_after_complete", 1);
            malformed.put("reveal_by_character", "true");
            malformed.put("translate_own_comments", new JSONArray());
            malformed.put("receive_language", 7);
            malformed.put("send_language", JSONObject.NULL);
            malformed.put("selected", false);
            malformed.put("concurrency", 3.5);
            malformed.put("timeout_seconds", "15");
            malformed.put("prompt_template", new JSONArray());
            malformed.put("translation_color", 123456);
            malformed.put("profiles", new JSONObject());
            for (Map.Entry<String, Object> invalid : malformed.entrySet()) {
                assertFalse(invalid.getKey(), AiTranslationSettings.importPublic(new JSONObject(before)
                        .put(invalid.getKey(), invalid.getValue()).toString()));
            }
            for (String name : new String[]{"name", "model", "thinking", "user_agent", "thinking_enabled",
                    "custom_thinking", "thinking_format", "thinking_enabled_json", "streaming_enabled"}) {
                JSONObject invalid = new JSONObject(before);
                invalid.getJSONArray("profiles").getJSONObject(0).put(name, new JSONArray());
                assertFalse(name, AiTranslationSettings.importPublic(invalid.toString()));
            }
            assertEquals(before, AiTranslationSettings.exportPublic());
            assertEquals(saved, store.getAll());
            assertEquals(writes, store.writes);
            assertEquals(0, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void oversizedTrailingOrDuplicateBackupsLeaveCurrentSettingsIntact() throws Exception {
        AiTranslationSettings.save(profile("a", "https://example.test/v1", ""));
        String before = AiTranslationSettings.exportPublic();
        String oversizedUtf8 = new JSONObject(before).put("extra",
                String.join("", Collections.nCopies(AiTranslationSettings.MAX_BACKUP_BYTES / 3 + 1, "中"))).toString();
        assertTrue(oversizedUtf8.length() < AiTranslationSettings.MAX_BACKUP_BYTES);
        String oversizedAscii = String.join("", Collections.nCopies(AiTranslationSettings.MAX_BACKUP_BYTES + 1, " "));
        JSONObject duplicate = new JSONObject(before);
        duplicate.getJSONArray("profiles").put(duplicate.getJSONArray("profiles").getJSONObject(0));
        int writes = store.writes;
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        AiTranslationSettings.listen(listener);
        try {
            for (String invalid : new String[]{null, "", " ", "[]", before + " {}", before + "garbage",
                    oversizedUtf8, oversizedAscii, duplicate.toString()}) {
                assertFalse(AiTranslationSettings.importPublic(invalid));
            }
            assertEquals(before, AiTranslationSettings.exportPublic());
            assertEquals(writes, store.writes);
            assertEquals(0, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
    }

    @Test public void successfulImportPublishesOneCompleteSnapshotAndDiscardsUntrustedCredentials() throws Exception {
        configureNonDefaults();
        JSONObject exported = new JSONObject(AiTranslationSettings.exportPublic());
        exported.getJSONArray("profiles").getJSONObject(0).put("api_key", "untrusted-key-from-file");
        String expected = AiTranslationSettings.exportPublic();
        AiTranslationSettings.reset();
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = () -> {
            assertEquals(expected, AiTranslationSettings.exportPublic());
            assertEquals("", AiTranslationSettings.active().apiKey);
            notifications.incrementAndGet();
        };
        AiTranslationSettings.listen(listener);
        try {
            assertTrue(AiTranslationSettings.importPublic(" \n" + exported + "\n "));
            assertEquals(expected, AiTranslationSettings.exportPublic());
            assertFalse(store.contains("secret.a"));
            assertFalse(store.contains("secret.orphan"));
            assertEquals(1, notifications.get());
        } finally { AiTranslationSettings.unlisten(listener); }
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
        AiTranslationSettings.setAnimatedTranslationEnabled(false);
        AiTranslationSettings.setRevealAfterComplete(true);
        AiTranslationSettings.setRevealDurationMillis(1200);
        AiTranslationSettings.setRevealByCharacter(true);
        AiTranslationSettings.setTranslateOwnCommentsEnabled(true);
        AiTranslationSettings.setReceiveLanguage("de");
        AiTranslationSettings.setSendLanguage("fr");
        AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("ja", "ko"));
        AiTranslationSettings.setConcurrency(9);
        AiTranslationSettings.setPromptTemplate("Custom translation into {targetLanguage}");
        AiTranslationSettings.setTimeoutSeconds(41);
        AiTranslationSettings.setTranslationColor("#123456");
        AiTranslationSettings.setTranslationTextSizePercent(125);
        AiTranslationSettings.setAutoRetryEnabled(false);
        AiTranslationSettings.setAutoRetryCount(4);
        AiTranslationSettings.select("a", true);
    }

    private static void assertDefaults() {
        assertFalse(AiTranslationSettings.receiveEnabled());
        assertFalse(AiTranslationSettings.sendEnabled());
        assertTrue(AiTranslationSettings.animatedTranslationEnabled());
        assertAnimationDefaults();
        assertEquals("zh-Hans", AiTranslationSettings.receiveLanguage());
        assertEquals("en", AiTranslationSettings.sendLanguage());
        assertTrue(AiTranslationSettings.excludedReceiveLanguagesDefault());
        assertEquals(Collections.singletonList("zh-Hans"), AiTranslationSettings.excludedReceiveLanguages());
        assertEquals(2, AiTranslationSettings.concurrency());
        assertEquals(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate());
        assertEquals(AiTranslationSettings.DEFAULT_TIMEOUT_SECONDS, AiTranslationSettings.timeoutSeconds());
        assertEquals("", AiTranslationSettings.translationColor());
        assertEquals(90, AiTranslationSettings.translationTextSizePercent());
        assertTrue(AiTranslationSettings.autoRetryEnabled());
        assertEquals(1, AiTranslationSettings.autoRetryCount());
        assertTrue(AiTranslationSettings.profiles().isEmpty());
        assertNull(AiTranslationSettings.active());
        assertNull(AiTranslationSettings.active(true));
        assertFalse(AiTranslationSettings.exportPublic().contains("sensitive-api-key"));
    }

    private static void assertAnimationDefaults() {
        assertEquals(1000, AiTranslationSettings.displayRecordLimit());
        assertEquals(AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT, AiTranslationSettings.displayRetentionMode());
        assertTrue(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit());
        assertFalse(AiTranslationSettings.revealAfterComplete());
        assertEquals(600, AiTranslationSettings.revealDurationMillis());
        assertFalse(AiTranslationSettings.revealByCharacter());
        assertFalse(AiTranslationSettings.translateOwnCommentsEnabled());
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
