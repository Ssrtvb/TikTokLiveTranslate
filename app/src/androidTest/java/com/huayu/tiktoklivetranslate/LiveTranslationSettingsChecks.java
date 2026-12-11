package com.huayu.tiktoklivetranslate;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises the production settings activity in the debug app's private data directory. */
final class LiveTranslationSettingsChecks {
    private static final long WAIT_MS = 8000;
    private static final String TITLE = "直播翻译";
    static final String PROVIDER_ERROR_MESSAGE = "dummy-view-test-key；虚构私密评论：仅供回归测试";
    private final Instrumentation instrumentation;
    private final boolean dark;
    private final AiTranslationSettings.Profile mockProfile;
    private ModSettingsActivity activity;
    private String aiBackup;
    private boolean originalSaving;
    private boolean animationStateCaptured;

    private LiveTranslationSettingsChecks(Instrumentation instrumentation, boolean dark, AiTranslationSettings.Profile mockProfile) {
        this.instrumentation = instrumentation;
        this.dark = dark;
        this.mockProfile = mockProfile;
    }

    static void run(Instrumentation instrumentation, boolean dark, AiTranslationSettings.Profile mockProfile) throws Exception {
        new LiveTranslationSettingsChecks(instrumentation, dark, mockProfile).run();
    }

    private void run() throws Exception {
        check(BuildConfig.DEBUG && BuildConfig.APPLICATION_ID.equals(instrumentation.getTargetContext().getPackageName()),
                "settings checks must run against the debug module, never TikTok");
        check(BuildConfig.APPLICATION_ID.equals("com.huayu.tiktoklivetranslate")
                        || BuildConfig.APPLICATION_ID.startsWith("com.huayu.tiktoklivetranslate."),
                "settings are owned by the independent translation application");
        try {
            ui(() -> aiBackup = AiTranslationSettings.exportPublic());
            Intent intent = new Intent(instrumentation.getTargetContext(), ModSettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(ModSettingsActivity.EXTRA + ".LANG", "zh")
                    .putExtra(ModSettingsActivity.EXTRA_DARK, dark);
            activity = (ModSettingsActivity) instrumentation.startActivitySync(intent);
            await("settings activity receives focus", () -> activity.hasWindowFocus());
            ui(() -> {
                // Keep the real production view path deterministic without changing global
                // animator settings or relying on a frame between every programmatic click.
                // Activity startup reads PowerManager, so override it only after startup.
                Field saving = field("saving");
                originalSaving = saving.getBoolean(null);
                animationStateCaptured = true;
                saving.setBoolean(null, true);
            });
            directSettingsRoot();
            screenshot("page");
            excludedLanguageSelection();
            promptTimeoutAndColorSettings();
            translationFailureGuidance();
            modelFailureAndSheetInteractions();
            configurationSaveAndCancel();
        } finally {
            ui(() -> {
                if (activity != null) activity.finish();
                if (animationStateCaptured) field("saving").setBoolean(null, originalSaving);
                if (aiBackup != null) {
                    check(AiTranslationSettings.importPublic(aiBackup), "AI settings restored after UI checks");
                }
            });
        }
    }

    private void directSettingsRoot() throws Exception {
        await("translation settings open directly", () -> !textViews(page(), "添加模型配置", true).isEmpty());
        ui(() -> {
            equal(1, ((ArrayDeque<?>) field("pages").get(activity)).size(),
                    "translation settings are the root page without a patcher category screen");
            onlyText(page(), TITLE);
            onlyText(page(), "自动翻译收到的评论");
            onlyText(page(), "发送评论翻译按钮");
            equal(0, textViews(page(), "TiktokPatchXposed", false).size(), "root has no original module branding");
            equal(0, textViews(page(), "复制评论", false).size(), "root has no unrelated comment settings");
            check(first(page(), Spinner.class) == null, "translation settings contain no framework spinners");
            click(page(), "翻译并发数");
            View sheet = nativeSheet();
            for (int number = 1; number <= 10; number++) {
                equal(1, textViews(sheet, Integer.toString(number), true).size(), "concurrency choice " + number);
            }
            activity.translationUi().closeSheet();
        });
    }

    private void translationFailureGuidance() throws Exception {
        ui(() -> {
            click(page(), mockProfile.name);
            click(nativeSheet(), "测试翻译");
        });
        await("test translation shows protocol migration guidance", () -> {
            String text = visibleText(nativeSheet());
            return text.contains("HTTP 400") && text.contains("OpenAI Responses") && text.contains("接口协议");
        });
        ui(() -> {
            String text = visibleText(nativeSheet());
            check(text.contains("重新填写 API Key"), "protocol change explains credential re-entry");
            check(!text.contains("dummy-view-test-key") && !text.contains("虚构私密评论")
                    && !text.contains(PROVIDER_ERROR_MESSAGE), "provider error content is never displayed");
        });
        screenshot("translation-error");
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("error sheet closes without leaving translation settings", () -> field("sheet").get(activity) == null
                && !textViews(page(), "添加模型配置", true).isEmpty());
    }

    private void excludedLanguageSelection() throws Exception {
        String before = uiValue(AiTranslationSettings::exportPublic);
        try {
            ui(() -> click(page(), "不翻译语言"));
            await("skip-language sheet completes layout", () -> field("sheet").get(activity) instanceof View
                    && ((View) field("sheet").get(activity)).getHeight() > 0);
            ui(() -> {
                View sheet = nativeSheet();
                check(visibleText(sheet).contains("混合语言、简繁混用或无法确定的评论仍会翻译"),
                        "skip-language sheet explains conservative local detection");
                check(visibleText(sheet).contains("简体和繁体独立选择"),
                        "skip-language sheet explains the separate Chinese choices");
                onlyText(sheet, "简体中文");
                onlyText(sheet, "繁体中文");
                View save = clickable(onlyText(sheet, "保存"));
                Rect saveBounds = new Rect();
                check(save.getGlobalVisibleRect(saveBounds), "skip-language Save is visible");
                equal(save.getHeight(), saveBounds.height(), "skip-language Save is not clipped by the language list");
            });
            screenshot("skip-languages-sheet");
            ui(() -> click(nativeSheet(), "清空（所有语言均可翻译）"));
            await("clearing skip languages returns to settings", () -> field("sheet").get(activity) == null);
            ui(() -> {
                check(!AiTranslationSettings.excludedReceiveLanguagesDefault(), "clear is an explicit selection");
                check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(), "clear allows every incoming language");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "无");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                click(sheet, "简体中文");
                click(sheet, "日本語");
                check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(), "multi-select changes wait for Save");
                click(sheet, "保存");
            });
            await("saving skip languages returns to settings", () -> field("sheet").get(activity) == null);
            ui(() -> {
                equal(Arrays.asList("zh-Hans", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "multiple skip languages are saved through production controls");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "已选 2");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                languageSelected(sheet, "简体中文", true);
                languageSelected(sheet, "繁体中文", false);
                check(first(clickable(onlyText(sheet, "日本語")), Toggle.class).checked(),
                        "saved Japanese choice reopens selected");
                click(sheet, "简体中文");
                click(sheet, "繁体中文");
                click(sheet, "保存");
            });
            await("saving Traditional Chinese returns to settings", () -> field("sheet").get(activity) == null);
            ui(() -> {
                equal(Arrays.asList("zh-Hant", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "Traditional Chinese saves independently of Simplified Chinese");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                languageSelected(sheet, "简体中文", false);
                languageSelected(sheet, "繁体中文", true);
                click(sheet, "简体中文");
                click(sheet, "保存");
            });
            await("saving both Chinese scripts returns to settings", () -> field("sheet").get(activity) == null);
            ui(() -> {
                equal(Arrays.asList("zh-Hans", "zh-Hant", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "both Chinese scripts can be saved together");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "已选 3");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                languageSelected(sheet, "简体中文", true);
                languageSelected(sheet, "繁体中文", true);
                click(sheet, "简体中文");
                click(sheet, "繁体中文");
                equal(Arrays.asList("zh-Hans", "zh-Hant", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "editing both Chinese choices does not save before confirmation");
            });
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            await("Back cancels skip-language edits", () -> field("sheet").get(activity) == null);
            ui(() -> {
                equal(Arrays.asList("zh-Hans", "zh-Hant", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "closing without Save preserves both Chinese choices");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                languageSelected(sheet, "简体中文", true);
                languageSelected(sheet, "繁体中文", true);
                click(sheet, "恢复默认（跟随接收目标语言）");
            });
            await("restoring default skip languages returns to settings", () -> field("sheet").get(activity) == null);
            ui(() -> {
                check(AiTranslationSettings.excludedReceiveLanguagesDefault(), "default follows incoming target language");
                equal(LiveTranslationLanguagePolicy.defaultsForTarget(AiTranslationSettings.receiveLanguage()),
                        AiTranslationSettings.excludedReceiveLanguages(), "default resolves the selected incoming target");
                check(visibleText(clickable(onlyText(page(), "不翻译语言"))).contains("默认："),
                        "settings row identifies the default mode");
                click(page(), "接收目标语言");
                View sheet = nativeSheet();
                onlyText(sheet, "简体中文");
                onlyText(sheet, "繁体中文");
                click(sheet, "简体中文");
                equal("zh-Hans", AiTranslationSettings.receiveLanguage(), "Simplified Chinese target shortcut saves");
                equal(Arrays.asList("zh-Hans"), AiTranslationSettings.excludedReceiveLanguages(),
                        "Simplified Chinese default excludes only its own script");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "默认：简体中文");
                click(page(), "不翻译语言");
                sheet = nativeSheet();
                languageSelected(sheet, "简体中文", true);
                languageSelected(sheet, "繁体中文", false);
                activity.translationUi().closeSheet();
                click(page(), "接收目标语言");
                click(nativeSheet(), "繁体中文");
                equal("zh-Hant", AiTranslationSettings.receiveLanguage(), "Traditional Chinese target shortcut saves");
                check(AiTranslationSettings.excludedReceiveLanguagesDefault(), "changing target retains default mode");
                equal(Arrays.asList("zh-Hant"), AiTranslationSettings.excludedReceiveLanguages(),
                        "Traditional Chinese default excludes only its own script");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "默认：繁体中文");
                click(page(), "不翻译语言");
                sheet = nativeSheet();
                languageSelected(sheet, "简体中文", false);
                languageSelected(sheet, "繁体中文", true);
                activity.translationUi().closeSheet();
                click(page(), "发送目标语言");
                sheet = nativeSheet();
                onlyText(sheet, "简体中文");
                click(sheet, "繁体中文");
                equal("zh-Hant", AiTranslationSettings.sendLanguage(), "outgoing target also offers Traditional Chinese");
                equal(Arrays.asList("zh-Hant"), AiTranslationSettings.excludedReceiveLanguages(),
                        "changing outgoing target does not change incoming exclusions");
            });
            screenshot("skip-languages");
        } finally {
            ui(() -> {
                if (field("sheet").get(activity) != null) activity.translationUi().closeSheet();
                check(AiTranslationSettings.importPublic(before), "skip-language checks restore their original configuration");
            });
        }
    }

    private static void languageSelected(View sheet, String label, boolean expected) {
        Toggle toggle = first(clickable(onlyText(sheet, label)), Toggle.class);
        check(toggle != null, "skip language has its native toggle: " + label);
        equal(expected, toggle.checked(), "skip language reopens with the saved selection: " + label);
    }

    private void promptTimeoutAndColorSettings() throws Exception {
        String before = uiValue(AiTranslationSettings::exportPublic);
        String originalPrompt = uiValue(AiTranslationSettings::promptTemplate);
        int originalTimeout = uiValue(AiTranslationSettings::timeoutSeconds);
        String originalColor = uiValue(AiTranslationSettings::translationColor);
        String customPrompt = "Translate naturally into {targetLanguage}.\nKeep the speaker's casual tone.";
        try {
            ui(() -> click(page(), "翻译提示词"));
            await("prompt editor opens", () -> !textViews(page(), "提示词内容", true).isEmpty());
            ui(() -> {
                check(visibleText(page()).contains("{targetLanguage}"), "prompt editor explains the target language variable");
                equal(originalPrompt, input(page(), "提示词内容").getText().toString(), "prompt editor loads the saved prompt");
                input(page(), "提示词内容").setText(customPrompt);
                equal(originalPrompt, AiTranslationSettings.promptTemplate(), "editing a prompt does not save before confirmation");
                activity.onBackPressed();
                equal(originalPrompt, AiTranslationSettings.promptTemplate(), "Back discards prompt edits");
                click(page(), "翻译提示词");
                input(page(), "提示词内容").setText(customPrompt);
            });
            screenshot("prompt");
            ui(() -> {
                click(page(), "保存");
                equal(customPrompt, AiTranslationSettings.promptTemplate(), "multiline custom prompt saves through production controls");
                onlyText(clickable(onlyText(page(), "翻译提示词")), "自定义");
                click(page(), "翻译提示词");
                equal(customPrompt, input(page(), "提示词内容").getText().toString(), "saved custom prompt reopens unchanged");
                click(page(), "恢复默认提示词");
                equal(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, input(page(), "提示词内容").getText().toString(),
                        "restore default fills the prompt editor");
                equal(customPrompt, AiTranslationSettings.promptTemplate(), "restoring default waits for Save");
                click(page(), "保存");
                equal(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate(), "default prompt saves");
                onlyText(clickable(onlyText(page(), "翻译提示词")), "默认");
                click(page(), "翻译提示词");
                input(page(), "提示词内容").setText("   \n");
                click(page(), "保存");
                equal(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate(), "blank prompt restores the default");
                click(page(), "翻译超时时间");
                View sheet = nativeSheet();
                onlyText(sheet, "15 秒（默认）");
                onlyText(sheet, "5 秒");
                onlyText(sheet, "120 秒");
            });
            screenshot("timeout");
            ui(() -> {
                click(nativeSheet(), "30 秒");
                equal(30, AiTranslationSettings.timeoutSeconds(), "timeout preset saves");
                onlyText(clickable(onlyText(page(), "翻译超时时间")), "30 秒");
                click(page(), "翻译超时时间");
                click(nativeSheet(), "自定义");
                EditText input = first(nativeSheet(), EditText.class);
                equal("30", input.getText().toString(), "custom timeout opens the current value");
                input.setText("4");
                click(nativeSheet(), "保存");
                check(input.getError() != null, "timeout below the range shows a field error");
                equal(30, AiTranslationSettings.timeoutSeconds(), "invalid timeout leaves the saved value unchanged");
                input.setText("121");
                click(nativeSheet(), "保存");
                check(input.getError() != null, "timeout above the range shows a field error");
                equal(30, AiTranslationSettings.timeoutSeconds(), "too-long timeout is not saved");
                input.setText("23");
                click(nativeSheet(), "保存");
                equal(23, AiTranslationSettings.timeoutSeconds(), "valid custom timeout saves");
                onlyText(clickable(onlyText(page(), "翻译超时时间")), "23 秒");
                click(page(), "翻译超时时间");
                check(clickable(onlyText(nativeSheet(), "自定义")).isSelected(), "custom timeout reopens with its radio selected");
                activity.translationUi().closeSheet();
                click(page(), "译文颜色");
            });
            await("translation color editor opens", () -> !textViews(page(), "自定义 HEX 颜色", true).isEmpty());
            ui(() -> {
                check(visibleText(page()).contains("不改变昵称、原评论和输入框文字"), "color editor states which text it changes");
                EditText hex = input(page(), "自定义 HEX 颜色");
                equal(originalColor, hex.getText().toString(), "color editor opens the stored value");
                hex.setText("#12abef");
                TextView preview = onlyText(page(), "译文预览：欢迎来到直播间！ @viewer");
                equal(0xff12abef, preview.getCurrentTextColor(), "custom color previews immediately");
                equal(originalColor, AiTranslationSettings.translationColor(), "color preview does not save before confirmation");
                click(page(), "保存");
                equal("#12ABEF", AiTranslationSettings.translationColor(), "custom color saves in canonical HEX form");
                onlyText(clickable(onlyText(page(), "译文颜色")), "#12ABEF");
                click(page(), "译文颜色");
                hex = input(page(), "自定义 HEX 颜色");
                equal("#12ABEF", hex.getText().toString(), "saved custom color reopens");
                hex.setText("#GGGGGG");
                click(page(), "保存");
                check(hex.getError() != null, "invalid HEX color shows a field error");
                equal("#12ABEF", AiTranslationSettings.translationColor(), "invalid color cannot overwrite the saved value");
                hex.setText("#8012ABEF");
                click(page(), "保存");
                check(hex.getError() != null, "an alpha color is rejected instead of being truncated into another color");
                equal("#12ABEF", AiTranslationSettings.translationColor(), "alpha input leaves the saved color unchanged");
                click(page(), "暖黄");
                equal("#FFD166", hex.getText().toString(), "preset fills the HEX editor");
                equal(0xffffd166, onlyText(page(), "译文预览：欢迎来到直播间！ @viewer").getCurrentTextColor(),
                        "preset previews immediately");
                equal("#12ABEF", AiTranslationSettings.translationColor(), "preset selection also waits for Save");
            });
            screenshot("translation-color");
            ui(() -> {
                click(page(), "保存");
                equal("#FFD166", AiTranslationSettings.translationColor(), "color preset saves");
                click(page(), "译文颜色");
                input(page(), "自定义 HEX 颜色").setText("#FF9FC9");
                activity.onBackPressed();
                equal("#FFD166", AiTranslationSettings.translationColor(), "Back discards color edits");
                click(page(), "译文颜色");
                click(page(), "默认（浅蓝）");
                click(page(), "保存");
                equal("", AiTranslationSettings.translationColor(), "default color clears the custom override");
                onlyText(clickable(onlyText(page(), "译文颜色")), "默认");
            });
        } finally {
            ui(() -> {
                if (field("sheet").get(activity) != null) activity.translationUi().closeSheet();
                while (((ArrayDeque<?>) field("pages").get(activity)).size() > 1) activity.translationUi().closePage();
                check(AiTranslationSettings.importPublic(before), "prompt, timeout and color checks restore their original configuration");
                equal(originalPrompt, AiTranslationSettings.promptTemplate(), "original prompt restored after checks");
                equal(originalTimeout, AiTranslationSettings.timeoutSeconds(), "original timeout restored after checks");
                equal(originalColor, AiTranslationSettings.translationColor(), "original color restored after checks");
            });
        }
    }

    private static String visibleText(View root) {
        StringBuilder text = new StringBuilder();
        if (root instanceof TextView && root.isShown()) text.append(((TextView) root).getText()).append('\n');
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) text.append(visibleText(group.getChildAt(i)));
        }
        return text.toString();
    }

    private void modelFailureAndSheetInteractions() throws Exception {
        ui(() -> click(page(), "添加模型配置"));
        await("configuration editor opens", () -> !textViews(page(), "配置名称", true).isEmpty());
        ui(() -> {
            input(page(), "API 地址").setText("http://127.0.0.1:1/v1");
            click(page(), "模型");
        });
        String failure = "无法获取模型，请检查地址、密钥和网络，也可自定义模型 ID";
        await("model list failure remains actionable", () -> !textViews(nativeSheet(), failure, true).isEmpty());
        ui(() -> {
            onlyText(nativeSheet(), "自定义模型 ID");
            onlyText(nativeSheet(), "重新获取");
        });
        screenshot("models-error");
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("system Back dismisses the model sheet", () -> field("sheet").get(activity) == null);
        ui(() -> {
            check(!textViews(page(), "配置名称", true).isEmpty(), "Back preserves the editor");
            click(page(), "接口协议");
            ((ViewGroup) nativeSheet()).getChildAt(0).performClick();
            check(field("sheet").get(activity) == null, "tapping the dim dismisses the sheet");
            click(page(), "模型");
            click(nativeSheet(), "自定义模型 ID");
            EditText input = first(nativeSheet(), EditText.class);
            input.setText("keyboard-check-model");
            input.requestFocus();
            activity.getSystemService(InputMethodManager.class).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
        if (Build.VERSION.SDK_INT >= 30) {
            await("custom model keyboard is visible", () -> activity.getWindow().getDecorView()
                    .getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
            instrumentation.waitForIdleSync();
            ui(() -> {
                View save = clickable(onlyText(nativeSheet(), "保存"));
                Rect visible = new Rect();
                check(save.getGlobalVisibleRect(visible), "Save is visible while typing");
                equal(save.getHeight(), visible.height(), "Save is not clipped by the sheet");
                View root = activity.getWindow().getDecorView();
                int keyboard = root.getRootWindowInsets().getInsets(WindowInsets.Type.ime()).bottom;
                check(visible.bottom <= root.getHeight() - keyboard, "Save stays above the keyboard");
                check(visible.top >= root.getRootWindowInsets().getInsets(WindowInsets.Type.systemBars()).top,
                        "Save stays below the status bar");
            });
            screenshot("keyboard");
        }
        ui(() -> click(nativeSheet(), "保存"));
        await("saving dismisses the input sheet", () -> field("sheet").get(activity) == null);
        if (Build.VERSION.SDK_INT >= 30) {
            await("saving dismisses the keyboard", () -> !activity.getWindow().getDecorView()
                    .getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
        }
        ui(() -> {
            onlyText(page(), "keyboard-check-model");
            activity.onBackPressed();
        });
        await("canceling returns to translation settings", () -> !textViews(page(), "添加模型配置", true).isEmpty());
    }

    private void screenshot(String state) throws Exception {
        instrumentation.waitForIdleSync();
        // Insets and text can update before SurfaceFlinger presents the new frame.
        // Allow the system keyboard animation to finish for reviewable screenshots.
        SystemClock.sleep(400);
        Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        check(bitmap != null, "settings screenshot is available");
        File file = new File(instrumentation.getTargetContext().getExternalFilesDir(null),
                "live-settings-" + (dark ? "dark-" : "light-") + state + ".png");
        try (FileOutputStream output = new FileOutputStream(file)) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output), "settings screenshot is saved");
        } finally {
            bitmap.recycle();
        }
    }

    private void configurationSaveAndCancel() throws Exception {
        String name = "UI check " + UUID.randomUUID();
        String model = "ui-responses-model";
        String customEffort = "custom.low-1";
        ui(() -> click(page(), "添加模型配置"));
        await("configuration editor opens", () -> !textViews(page(), "配置名称", true).isEmpty());
        ui(() -> {
            input(page(), "配置名称").setText(name);
            // Model discovery may start when opening its sheet. Never contact a real service.
            input(page(), "API 地址").setText("http://127.0.0.1:1/v1");
            click(page(), "接口协议");
            View sheet = nativeSheet();
            for (String label : new String[]{"OpenAI Chat Completions", "OpenAI Responses", "Claude (Anthropic)", "Gemini (Google)"}) {
                equal(1, textViews(sheet, label, true).size(), "protocol is selectable: " + label);
            }
            click(sheet, "OpenAI Responses");
            equal(name, input(page(), "配置名称").getText().toString(), "protocol change retains the editor name");
            equal("http://127.0.0.1:1/v1", input(page(), "API 地址").getText().toString(), "protocol change retains a custom URL");
            click(page(), "模型");
            click(nativeSheet(), "自定义模型 ID");
            EditText custom = first(nativeSheet(), EditText.class);
            check(custom != null, "custom model uses the module input sheet");
            custom.setText(model);
            click(nativeSheet(), "保存");
            equal(1, textViews(page(), model, true).size(), "custom model is applied to the draft");

            TextView effort = onlyText(page(), "思考强度", false);
            check(!effort.isShown(), "new configurations start with thinking disabled");
            click(page(), "思考模式");
            check(effort.isShown(), "enabling thinking reveals its effort control");
            click(page(), "思考强度");
            View efforts = nativeSheet();
            for (String label : new String[]{"自动", "低", "中", "高", "XHigh", "Max", "自定义"}) {
                equal(1, textViews(efforts, label, true).size(), "thinking effort is selectable: " + label);
            }
            click(efforts, "XHigh");
            click(page(), "思考模式");
            check(!effort.isShown(), "disabling thinking hides the effort control");
            click(page(), "思考模式");
            check(effort.isShown(), "reenabling thinking restores its effort control");
            equal(1, textViews(page(), "XHigh", true).size(), "reenabling thinking preserves the selected effort");
            click(page(), "思考强度");
            click(nativeSheet(), "自定义");
            EditText customThinking = first(nativeSheet(), EditText.class);
            check(customThinking != null, "custom thinking uses the module input sheet");
            customThinking.setText(customEffort);
            click(nativeSheet(), "保存");
            equal(1, textViews(page(), customEffort, true).size(), "custom effort is applied to the draft");
            click(page(), "保存");
        });
        await("saving returns to translation settings", () -> !textViews(page(), "添加模型配置", true).isEmpty());
        ui(() -> {
            AiTranslationSettings.Profile saved = profile(name);
            equal("openai_responses", saved.protocol, "Responses protocol is saved");
            equal(model, saved.model, "custom model is saved");
            check(saved.thinkingEnabled, "thinking enabled state is saved");
            equal("custom", saved.thinking, "custom effort mode is saved");
            equal(customEffort, saved.customThinking, "custom effort value is saved");
            click(page(), name);
            click(nativeSheet(), "编辑");
        });
        await("saved configuration can be edited", () -> !textViews(page(), "配置名称", true).isEmpty());
        ui(() -> {
            equal(model, onlyText(page(), model).getText().toString(), "saved model is restored in the editor");
            equal(1, textViews(page(), customEffort, true).size(), "saved custom effort is restored");
            click(page(), "思考参数格式");
            click(nativeSheet(), "自定义 JSON");
            EditText enabledJson = input(page(), "启用参数 JSON");
            EditText disabledJson = input(page(), "关闭参数 JSON");
            enabledJson.setText("{");
            disabledJson.setText("{}");
            click(page(), "思考参数格式");
            click(nativeSheet(), "自动");
            check(!enabledJson.isShown(), "switching formats hides the custom JSON controls");
            View editor = page();
            click(editor, "保存");
            check(page() == editor, "invalid hidden JSON keeps the draft editor open");
            check(enabledJson.isShown(), "invalid hidden JSON is revealed for correction");
            check(enabledJson.getError() != null, "invalid JSON identifies its input error");
            check(enabledJson.hasFocus(), "invalid JSON receives input focus");
            equal(1, textViews(page(), "自定义 JSON", true).size(), "format control points to the invalid custom JSON");
            equal("auto", profile(name).thinkingFormat, "invalid JSON does not change the saved configuration");

            enabledJson.setText("   ");
            disabledJson.setText(" \n ");
            click(page(), "保存");
            AiTranslationSettings.Profile normalized = profile(name);
            equal("{}", normalized.thinkingEnabledJson, "blank enabled JSON is normalized to an object");
            equal("{}", normalized.thinkingDisabledJson, "blank disabled JSON is normalized to an object");
            equal("custom_json", normalized.thinkingFormat, "corrected custom JSON configuration saves");
            click(page(), name);
            click(nativeSheet(), "编辑");
        });
        await("normalized configuration reopens", () -> !textViews(page(), "配置名称", true).isEmpty());
        ui(() -> {
            equal("{}", input(page(), "启用参数 JSON").getText().toString(), "normalized enabled JSON is restored");
            equal("{}", input(page(), "关闭参数 JSON").getText().toString(), "normalized disabled JSON is restored");
            input(page(), "配置名称").setText(name + " discarded");
            click(page(), "思考模式");
            activity.onBackPressed();
            AiTranslationSettings.Profile unchanged = profile(name);
            check(unchanged.thinkingEnabled, "canceling does not save the thinking toggle");
            equal(customEffort, unchanged.customThinking, "canceling retains the saved effort");
            equal(0L, AiTranslationSettings.profiles().stream().filter(p -> p.name.equals(name + " discarded")).count(), "canceling discards the edited name");
        });
    }

    private AiTranslationSettings.Profile profile(String name) {
        for (AiTranslationSettings.Profile value : AiTranslationSettings.profiles()) if (name.equals(value.name)) return value;
        throw new AssertionError("saved configuration missing: " + name);
    }

    private View nativeSheet() throws Exception {
        View sheet = (View) field("sheet").get(activity);
        check(sheet != null && sheet.isAttachedToWindow(), "module bottom sheet is attached");
        check(sheet.getParent() == field("root").get(activity), "sheet belongs to the existing settings window");
        check(activity.hasWindowFocus(), "no separate dialog window takes settings focus");
        check(first(sheet, Spinner.class) == null, "module sheet contains no framework spinners");
        return sheet;
    }

    @SuppressWarnings("unchecked")
    private View page() throws Exception {
        return ((ArrayDeque<View>) field("pages").get(activity)).peek();
    }

    private static Field field(String name) throws Exception {
        Field field = ModSettingsActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static EditText input(View root, String label) {
        TextView title = onlyText(root, label);
        EditText input = first((View) title.getParent(), EditText.class);
        check(input != null, "input is present for " + label);
        return input;
    }

    private static void click(View root, String label) {
        View view = clickable(onlyText(root, label));
        check(view.isEnabled(), "control is enabled: " + label);
        check(view.performClick(), "control handles click: " + label);
    }

    private static View clickable(View view) {
        while (!view.isClickable() && view.getParent() instanceof View) view = (View) view.getParent();
        check(view.isClickable(), "text belongs to a clickable row");
        return view;
    }

    private static TextView onlyText(View root, String text) { return onlyText(root, text, true); }

    private static TextView onlyText(View root, String text, boolean visible) {
        List<TextView> matches = textViews(root, text, visible);
        equal(1, matches.size(), "one label is present: " + text);
        return matches.get(0);
    }

    private static List<TextView> textViews(View root, String text, boolean visible) {
        List<TextView> found = new ArrayList<>();
        collect(root, text, visible, found);
        return found;
    }

    private static void collect(View view, String text, boolean visible, List<TextView> found) {
        if (view instanceof TextView && !(view instanceof EditText) && (!visible || view.isShown())
                && text.contentEquals(((TextView) view).getText())) found.add((TextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) collect(group.getChildAt(index), text, visible, found);
        }
    }

    private static <T extends View> T first(View root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                T match = first(group.getChildAt(index), type);
                if (match != null) return match;
            }
        }
        return null;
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
}
