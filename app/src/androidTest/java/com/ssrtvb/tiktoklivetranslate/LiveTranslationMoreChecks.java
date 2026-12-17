package com.ssrtvb.tiktoklivetranslate;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/** Runs backup and reset flows in the independent debug sandbox, never TikTok. */
final class LiveTranslationMoreChecks {
    private static final long WAIT_MS = 8000;
    private static final String PROJECT_URL = "https://github.com/Ssrtvb/TikTokLiveTranslate";
    private static final String FIXTURE_KEY = "more-page-fixture-key";
    private static final String LOCAL_REPLACEMENT_KEY = "more-page-local-replacement-key";
    private static final String FILE_REPLACEMENT_KEY = "more-page-file-replacement-key";
    private final Instrumentation instrumentation;
    private final boolean dark;
    private final List<File> files = new ArrayList<>();
    private ModSettingsActivity activity;
    private String originalBackup;
    private List<AiTranslationSettings.Profile> originalProfiles;
    private boolean originalSaving;
    private boolean savingCaptured;
    private AiTranslationSettings.Profile fixture;

    static void run(Instrumentation instrumentation, boolean dark) throws Exception {
        new LiveTranslationMoreChecks(instrumentation, dark).run();
    }

    private LiveTranslationMoreChecks(Instrumentation instrumentation, boolean dark) {
        this.instrumentation = instrumentation;
        this.dark = dark;
    }

    private void run() throws Exception {
        check(BuildConfig.DEBUG && BuildConfig.APPLICATION_ID.equals(instrumentation.getTargetContext().getPackageName()),
                "More checks must run in the independent debug sandbox");
        try {
            ui(() -> {
                AiTranslationSettings.init(instrumentation.getTargetContext());
                originalBackup = AiTranslationSettings.exportPublic();
                originalProfiles = AiTranslationSettings.profiles();
                fixture = new AiTranslationSettings.Profile("more-" + UUID.randomUUID(), "备份模型 🎈",
                        AiTranslationSettings.OPENAI, "https://example.test/v1", "fixture-model", FIXTURE_KEY,
                        "auto", "FixtureAgent", false, "", "auto", "{}", "{}", true);
                AiTranslationSettings.save(fixture);
                AiTranslationSettings.select(fixture.id);
                AiTranslationSettings.setReceiveEnabled(true);
                AiTranslationSettings.setSendEnabled(true);
                AiTranslationSettings.setReceiveLanguage("fr");
                AiTranslationSettings.setSendLanguage("ja");
                AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("zh-Hans", "zh-Hant"));
                AiTranslationSettings.setConcurrency(4);
                AiTranslationSettings.setPromptTemplate("保留名字 🎈\nUse natural conversational wording.");
                AiTranslationSettings.setTimeoutSeconds(25);
                AiTranslationSettings.setTranslationColor("#3355AA");
                AiTranslationSettings.setAnimatedTranslationEnabled(true);
                AiTranslationSettings.setRevealAfterComplete(true);
                AiTranslationSettings.setRevealDurationMillis(1200);
                AiTranslationSettings.setRevealByCharacter(true);
                AiTranslationSettings.setTranslateOwnCommentsEnabled(true);
            });
            Intent intent = new Intent(instrumentation.getTargetContext(), ModSettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(ModSettingsActivity.EXTRA + ".LANG", "zh")
                    .putExtra(ModSettingsActivity.EXTRA_DARK, dark);
            activity = (ModSettingsActivity) instrumentation.startActivitySync(intent);
            await("More settings window receives focus", activity::hasWindowFocus);
            ui(() -> {
                originalSaving = field("saving").getBoolean(null);
                savingCaptured = true;
                field("saving").setBoolean(null, true);
                click(page(), "更多");
                text(page(), "更多");
                text(page(), "版本");
                text(page(), "v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
                text(page(), "项目 GitHub");
                text(page(), "导出设置");
                text(page(), "导入设置");
                text(page(), "重置所有设置");
            });
            screenshot();
            noHelpNavigation();
            projectLink();
            confirmationCancellation();
            File backup = exportSettings();
            importSettings(backup);
            invalidImportsKeepSettings();
            resetAndRestore(backup);
            ui(() -> {
                activity.onBackPressed();
                text(page(), "直播翻译");
                text(profileList(page()), fixture.name);
            });
        } finally {
            ui(() -> {
                if (activity != null) activity.finish();
                if (savingCaptured) field("saving").setBoolean(null, originalSaving);
                if (originalBackup != null) {
                    // Public backups intentionally exclude keys. Reset tests must separately
                    // restore the fixture's original credentials, without touching host data.
                    AiTranslationSettings.reset();
                    for (AiTranslationSettings.Profile profile : originalProfiles) AiTranslationSettings.save(profile);
                    check(AiTranslationSettings.importPublic(originalBackup), "More fixture restores public settings");
                }
            });
            for (File file : files) Files.deleteIfExists(file.toPath());
        }
    }

    private void projectLink() throws Exception {
        PickerMonitor monitor = new PickerMonitor(Intent.ACTION_VIEW, Activity.RESULT_CANCELED, null);
        instrumentation.addMonitor(monitor);
        try {
            ui(() -> click(page(), "项目 GitHub"));
            await("GitHub link launches an external view intent", () -> monitor.seen.get() != null);
            equal(PROJECT_URL, monitor.seen.get().getDataString(), "GitHub opens the project repository");
        } finally {
            instrumentation.removeMonitor(monitor);
        }
    }

    private void noHelpNavigation() throws Exception {
        ui(() -> {
            View more = page();
            String settings = AiTranslationSettings.exportBackup();
            for (String label : new String[]{"使用帮助", "记录保留规则", "翻译、复制与恢复原文"}) {
                List<TextView> matches = new ArrayList<>();
                collect(more, label, matches);
                check(matches.isEmpty(), "More has no removed help navigation: " + label);
            }
            activity.onBackPressed();
            text(page(), "直播翻译");
            text(profileList(page()), fixture.name);
            click(page(), "更多");
            text(page(), "更多");
            equal(settings, AiTranslationSettings.exportBackup(), "More navigation changes no settings or credentials");
        });
    }

    private void confirmationCancellation() throws Exception {
        String before = uiValue(AiTranslationSettings::exportBackup);
        PickerMonitor exportMonitor = new PickerMonitor(Intent.ACTION_CREATE_DOCUMENT, Activity.RESULT_CANCELED, null);
        PickerMonitor importMonitor = new PickerMonitor(Intent.ACTION_OPEN_DOCUMENT, Activity.RESULT_CANCELED, null);
        instrumentation.addMonitor(exportMonitor);
        instrumentation.addMonitor(importMonitor);
        try {
            for (String label : new String[]{"导出设置", "导入设置", "重置所有设置"}) {
                ui(() -> {
                    click(page(), label);
                    View sheet = sheet();
                    String explanation = visibleText(sheet);
                    check(explanation.contains("API Key"), "confirmation explains API-key handling: " + label);
                    if ("导出设置".equals(label)) {
                        check(explanation.contains("明文") && explanation.contains("请勿分享"),
                                "export warns that API keys are plain text and the backup must not be shared");
                    } else if ("导入设置".equals(label)) {
                        check(explanation.contains("覆盖全部设置"), "import explains replacement at the action point");
                    } else {
                        check(explanation.contains("删除全部配置") && explanation.contains("无法撤销"),
                                "reset explains configuration deletion at the action point");
                    }
                    click(sheet, "取消");
                    check(field("sheet").get(activity) == null, "cancel closes the confirmation: " + label);
                    check(before.equals(AiTranslationSettings.exportBackup()), "cancel keeps all settings and keys: " + label);
                });
            }
            check(exportMonitor.seen.get() == null && importMonitor.seen.get() == null,
                    "canceling confirmations never starts a system document picker");
        } finally {
            instrumentation.removeMonitor(exportMonitor);
            instrumentation.removeMonitor(importMonitor);
        }
    }

    private File exportSettings() throws Exception {
        File file = newFile("export.json");
        String before = uiValue(AiTranslationSettings::exportBackup);
        write(file, before + "STALE_TRAILING_DATA");
        Intent launched = pick(Intent.ACTION_CREATE_DOCUMENT, file, Activity.RESULT_OK, () -> {
            click(page(), "导出设置");
            click(sheet(), "导出");
        });
        equal("application/json", launched.getType(), "export requests a JSON document");
        check(launched.hasCategory(Intent.CATEGORY_OPENABLE), "export uses an openable document");
        check(launched.getStringExtra(Intent.EXTRA_TITLE).endsWith(".json"), "backup has a JSON filename");
        String exported = read(file);
        check(before.equals(exported), "export writes complete UTF-8 JSON");
        check(exported.contains("保留名字 🎈") && exported.contains("备份模型 🎈"), "Unicode fields survive file export");
        check(exported.contains(FIXTURE_KEY) && exported.contains("api_key"), "export includes the fixture API key");
        JSONObject document = new JSONObject(exported);
        equal(2, document.getInt("version"), "credential-bearing backup uses version 2");
        for (int index = 0; index < document.getJSONArray("profiles").length(); index++) {
            check(document.getJSONArray("profiles").getJSONObject(index).get("api_key") instanceof String,
                    "every version 2 profile includes an explicit string API key");
        }
        assertBackup(before, "export does not modify settings or keys");

        pick(Intent.ACTION_CREATE_DOCUMENT, null, Activity.RESULT_CANCELED, () -> {
            click(page(), "导出设置");
            click(sheet(), "导出");
        });
        assertBackup(before, "canceling the save picker preserves settings and keys");
        return file;
    }

    private void importSettings(File backup) throws Exception {
        String expected = read(backup);
        ui(() -> {
            AiTranslationSettings.setPromptTemplate("changed");
            AiTranslationSettings.setTranslationColor("#112233");
            AiTranslationSettings.setSendEnabled(false);
            AiTranslationSettings.save(fixtureWithKey(LOCAL_REPLACEMENT_KEY));
        });
        Intent launched = importFile(backup, Activity.RESULT_OK);
        check(launched.hasCategory(Intent.CATEGORY_OPENABLE), "import chooses an openable file");
        assertBackup(expected, "import restores every setting and the file's API key");
        check(FIXTURE_KEY.equals(uiValue(() -> AiTranslationSettings.active().apiKey)), "version 2 restores the file key instead of borrowing the local key");

        importFile(null, Activity.RESULT_CANCELED);
        assertBackup(expected, "canceling the open picker preserves settings and keys");
        importFile(null, Activity.RESULT_OK);
        assertBackup(expected, "an empty document result preserves settings and keys");

        JSONObject changedEndpoint = new JSONObject(expected);
        for (int index = 0; index < changedEndpoint.getJSONArray("profiles").length(); index++) {
            JSONObject profile = changedEndpoint.getJSONArray("profiles").getJSONObject(index);
            if (fixture.id.equals(profile.getString("id"))) {
                profile.put("base_url", "https://other.example.test/v1");
                profile.put("api_key", FILE_REPLACEMENT_KEY);
            }
        }
        File otherEndpoint = newFile("other-endpoint.json");
        write(otherEndpoint, changedEndpoint.toString());
        importFile(otherEndpoint, Activity.RESULT_OK);
        check(FILE_REPLACEMENT_KEY.equals(uiValue(() -> AiTranslationSettings.active().apiKey)),
                "version 2 restores the supplied file key for a changed endpoint");
        equal("https://other.example.test/v1", uiValue(() -> AiTranslationSettings.active().baseUrl),
                "version 2 restores the supplied endpoint");
        importFile(backup, Activity.RESULT_OK);
        assertBackup(expected, "original version 2 settings restore after the endpoint-boundary check");

        JSONObject emptyKey = new JSONObject(expected);
        backupProfile(emptyKey).put("api_key", "");
        File emptyKeyFile = newFile("empty-key-v2.json");
        write(emptyKeyFile, emptyKey.toString());
        importFile(emptyKeyFile, Activity.RESULT_OK);
        check(uiValue(() -> AiTranslationSettings.active().apiKey).isEmpty(),
                "an explicit empty version 2 key clears the current credential");
        check(!instrumentation.getTargetContext().getSharedPreferences("tlt_live_translation", 0)
                        .contains("secret." + fixture.id), "an empty file key removes the encrypted local credential");
        importFile(backup, Activity.RESULT_OK);
        assertBackup(expected, "version 2 backup restores keys after an explicit empty key");
        rejectsOldKeylessBackups();
    }

    private void rejectsOldKeylessBackups() throws Exception {
        String before = uiValue(AiTranslationSettings::exportBackup);
        JSONObject oldFormat = new JSONObject(before).put("version", 1);
        for (int index = 0; index < oldFormat.getJSONArray("profiles").length(); index++) {
            oldFormat.getJSONArray("profiles").getJSONObject(index).remove("api_key");
        }
        oldFormat.put("prompt_template", "old backup must never replace the current prompt");
        File oldFile = newFile("old-keyless-v1.json");
        write(oldFile, oldFormat.toString());
        importFile(oldFile, Activity.RESULT_OK);
        assertBackup(before, "old version 1 keyless backup is rejected without changing settings or keys");

        backupProfile(oldFormat).put("base_url", "https://old-other.example.test/v1");
        File otherEndpoint = newFile("old-keyless-other-endpoint.json");
        write(otherEndpoint, oldFormat.toString());
        importFile(otherEndpoint, Activity.RESULT_OK);
        assertBackup(before, "old keyless backup cannot change endpoints or remove their keys");
        check(FIXTURE_KEY.equals(uiValue(() -> AiTranslationSettings.active().apiKey)),
                "rejected old backups retain the current API key");
    }

    private void invalidImportsKeepSettings() throws Exception {
        String before = uiValue(AiTranslationSettings::exportBackup);
        File malformed = newFile("malformed.json");
        write(malformed, "{broken JSON");
        importFile(malformed, Activity.RESULT_OK);
        assertBackup(before, "malformed backup does not replace settings or keys");

        File badEncoding = newFile("bad-utf8.json");
        Files.write(badEncoding.toPath(), new byte[]{'{', '"', (byte) 0xc3, (byte) 0x28});
        importFile(badEncoding, Activity.RESULT_OK);
        assertBackup(before, "invalid UTF-8 does not replace settings or keys");

        File oversized = newFile("oversized.json");
        Files.write(oversized.toPath(), new byte[AiTranslationSettings.MAX_BACKUP_BYTES + 1]);
        importFile(oversized, Activity.RESULT_OK);
        assertBackup(before, "oversized backup does not replace settings or keys");

        JSONObject missingKey = new JSONObject(before);
        backupProfile(missingKey).remove("api_key");
        File missingKeyFile = newFile("missing-key-v2.json");
        write(missingKeyFile, missingKey.toString());
        importFile(missingKeyFile, Activity.RESULT_OK);
        assertBackup(before, "version 2 without an API-key field is rejected atomically");

        for (Object invalidKey : new Object[]{123, true, JSONObject.NULL}) {
            JSONObject invalid = new JSONObject(before);
            backupProfile(invalid).put("api_key", invalidKey);
            File invalidKeyFile = newFile("invalid-key-type-v2.json");
            write(invalidKeyFile, invalid.toString());
            importFile(invalidKeyFile, Activity.RESULT_OK);
            assertBackup(before, "version 2 with a non-string API key is rejected atomically");
        }
        check(FIXTURE_KEY.equals(uiValue(() -> AiTranslationSettings.active().apiKey)), "failed imports retain the current credential");
    }

    private void resetAndRestore(File backup) throws Exception {
        ui(() -> {
            click(page(), "重置所有设置");
            check(visibleText(sheet()).contains("无法撤销"), "reset confirmation warns about deletion");
            click(sheet(), "重置全部设置");
            check(field("sheet").get(activity) == null, "reset confirmation closes after success");
            check(AiTranslationSettings.profiles().isEmpty() && AiTranslationSettings.active() == null,
                    "reset deletes all model configurations");
            check(instrumentation.getTargetContext().getSharedPreferences("tlt_live_translation", 0).getAll().isEmpty(),
                    "reset removes all stored settings including encrypted credentials");
            Field preferences = AiTranslationSettings.class.getDeclaredField("preferences");
            preferences.setAccessible(true);
            preferences.set(null, null);
            AiTranslationSettings.init(instrumentation.getTargetContext());
            check(!AiTranslationSettings.receiveEnabled() && !AiTranslationSettings.sendEnabled(), "reset disables translation");
            equal(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate(), "reset restores default prompt");
            equal("", AiTranslationSettings.translationColor(), "reset restores default color");
            equal("zh-Hans", AiTranslationSettings.receiveLanguage(), "reset restores incoming language");
            equal("en", AiTranslationSettings.sendLanguage(), "reset restores outgoing language");
            check(AiTranslationSettings.excludedReceiveLanguagesDefault(), "reset restores default excluded languages");
            equal(2, AiTranslationSettings.concurrency(), "reset restores default concurrency");
            equal(AiTranslationSettings.DEFAULT_TIMEOUT_SECONDS, AiTranslationSettings.timeoutSeconds(), "reset restores timeout");
            check(AiTranslationSettings.animatedTranslationEnabled() && !AiTranslationSettings.revealAfterComplete()
                    && !AiTranslationSettings.revealByCharacter() && !AiTranslationSettings.translateOwnCommentsEnabled(),
                    "reset restores animation and own-comment defaults");
            equal(AiTranslationSettings.DEFAULT_REVEAL_DURATION_MILLIS, AiTranslationSettings.revealDurationMillis(),
                    "reset restores animation duration");
        });
        importFile(backup, Activity.RESULT_OK);
        assertBackup(read(backup), "version 2 backup restores all settings and API keys after reset");
        check(FIXTURE_KEY.equals(uiValue(() -> AiTranslationSettings.active().apiKey)), "backup restores a deleted API key");
        ui(() -> {
            String encrypted = instrumentation.getTargetContext().getSharedPreferences("tlt_live_translation", 0)
                    .getString("secret." + fixture.id, "");
            check(!encrypted.isEmpty() && !encrypted.contains(FIXTURE_KEY), "restored API key is encrypted in local preferences");
            Field preferences = AiTranslationSettings.class.getDeclaredField("preferences");
            preferences.setAccessible(true);
            preferences.set(null, null);
            AiTranslationSettings.init(instrumentation.getTargetContext());
            check(FIXTURE_KEY.equals(AiTranslationSettings.active().apiKey), "restored encrypted key survives settings reinitialization");
        });
        assertBackup(read(backup), "restored backup survives settings reinitialization");
    }

    private AiTranslationSettings.Profile fixtureWithKey(String key) {
        return new AiTranslationSettings.Profile(fixture.id, fixture.name, fixture.protocol, fixture.baseUrl,
                fixture.model, key, fixture.thinking, fixture.userAgent, fixture.thinkingEnabled,
                fixture.customThinking, fixture.thinkingFormat, fixture.thinkingEnabledJson,
                fixture.thinkingDisabledJson, fixture.streamingEnabled);
    }

    private JSONObject backupProfile(JSONObject backup) throws Exception {
        for (int index = 0; index < backup.getJSONArray("profiles").length(); index++) {
            JSONObject profile = backup.getJSONArray("profiles").getJSONObject(index);
            if (fixture.id.equals(profile.getString("id"))) return profile;
        }
        throw new AssertionError("fixture profile is present in backup");
    }

    private void assertBackup(String expected, String message) throws Exception {
        // Backups now contain secrets. Never include their contents in a failure report.
        check(expected.equals(uiValue(AiTranslationSettings::exportBackup)), message);
    }

    private Intent importFile(File file, int resultCode) throws Exception {
        return pick(Intent.ACTION_OPEN_DOCUMENT, file, resultCode, () -> {
            click(page(), "导入设置");
            click(sheet(), "选择 JSON 文件");
        });
    }

    private Intent pick(String action, File file, int resultCode, CheckedRunnable launch) throws Exception {
        PickerMonitor monitor = new PickerMonitor(action, resultCode,
                file == null ? null : new Intent().setData(Uri.fromFile(file)));
        instrumentation.addMonitor(monitor);
        try {
            ui(launch);
            await("document picker receives " + action, () -> monitor.seen.get() != null);
            await("document operation completes", () -> field("settingsDocumentRequest").getInt(activity) == 0
                    && field("settingsFileTransfer").get(activity) == null);
            return monitor.seen.get();
        } finally {
            instrumentation.removeMonitor(monitor);
        }
    }

    private File newFile(String suffix) throws Exception {
        File file = new File(instrumentation.getTargetContext().getCacheDir(), "more-check-" + UUID.randomUUID() + "-" + suffix);
        files.add(file);
        return file;
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static void write(File file, String content) throws Exception {
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
    }

    private void screenshot() throws Exception {
        instrumentation.waitForIdleSync();
        SystemClock.sleep(400);
        Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        check(bitmap != null, "More screenshot is available");
        File file = new File(instrumentation.getTargetContext().getExternalFilesDir(null),
                "live-settings-" + (dark ? "dark-" : "light-") + "more.png");
        try (FileOutputStream output = new FileOutputStream(file)) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output), "More screenshot is saved");
        } finally {
            bitmap.recycle();
        }
    }

    private View sheet() throws Exception {
        View sheet = (View) field("sheet").get(activity);
        check(sheet != null && sheet.isAttachedToWindow(), "confirmation uses the production bottom sheet");
        return sheet;
    }

    @SuppressWarnings("unchecked")
    private View page() throws Exception { return ((ArrayDeque<View>) field("pages").get(activity)).peek(); }

    private static Field field(String name) throws Exception {
        Field field = ModSettingsActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static View profileList(View view) throws Exception {
        if (view instanceof LiveTranslationSettingsPage) {
            Field profiles = LiveTranslationSettingsPage.class.getDeclaredField("profiles");
            profiles.setAccessible(true);
            return (View) profiles.get(view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View profiles = profileList(group.getChildAt(index));
                if (profiles != null) return profiles;
            }
        }
        return null;
    }

    private static void click(View root, String label) {
        View view = text(root, label);
        while (!view.isClickable() && view.getParent() instanceof View) view = (View) view.getParent();
        check(view.isClickable() && view.isEnabled() && view.performClick(), "enabled control handles click: " + label);
    }

    private static TextView text(View root, String label) {
        List<TextView> found = new ArrayList<>();
        collect(root, label, found);
        equal(1, found.size(), "one visible label is present: " + label);
        return found.get(0);
    }

    private static void collect(View view, String label, List<TextView> found) {
        if (view instanceof TextView && view.isShown() && label.contentEquals(((TextView) view).getText())) found.add((TextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), label, found);
        }
    }

    private static String visibleText(View root) {
        StringBuilder text = new StringBuilder();
        appendText(root, text);
        return text.toString();
    }

    private static void appendText(View view, StringBuilder text) {
        if (view instanceof TextView && view.isShown()) text.append(((TextView) view).getText()).append('\n');
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) appendText(group.getChildAt(i), text);
        }
    }

    private void await(String description, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < deadline) {
            if (uiValue(condition)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out: " + description);
    }

    private void ui(CheckedRunnable action) throws Exception { uiValue(() -> { action.run(); return null; }); }

    private <T> T uiValue(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try { result.set(action.call()); }
            catch (Throwable error) { failure.set(error); }
        });
        Throwable error = failure.get();
        if (error instanceof Exception) throw (Exception) error;
        if (error != null) throw new AssertionError(error);
        return result.get();
    }

    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static void equal(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) throw new AssertionError(message + "; expected=" + expected + ", actual=" + actual);
    }

    private interface CheckedRunnable { void run() throws Exception; }

    /** Return a controlled result without opening a provider or browser outside this fixture. */
    private static final class PickerMonitor extends Instrumentation.ActivityMonitor {
        final String action;
        final int resultCode;
        final Intent result;
        final AtomicReference<Intent> seen = new AtomicReference<>();

        PickerMonitor(String action, int resultCode, Intent result) {
            this.action = action;
            this.resultCode = resultCode;
            this.result = result;
        }

        @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
            if (!action.equals(intent.getAction())) return null;
            seen.set(new Intent(intent));
            return new Instrumentation.ActivityResult(resultCode, result);
        }
    }
}
