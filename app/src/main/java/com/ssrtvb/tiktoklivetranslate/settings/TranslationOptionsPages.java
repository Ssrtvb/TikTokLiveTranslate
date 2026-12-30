package com.ssrtvb.tiktoklivetranslate.settings;

import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.ModSettingsActivity;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.CaptionOptions;
import com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.DetailPage;
import com.ssrtvb.tiktoklivetranslate.translation.LiveTranslationLanguagePolicy;
import com.ssrtvb.tiktoklivetranslate.ui.Toggle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

import static com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.index;
import static com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.sync;

/** Comment, composer, audio caption and advanced settings. */
final class TranslationOptionsPages {
    private static final String[] COMMENT_SCOPES = {"all", "host", "me", "manual"};
    private static final String[] CAPTION_MODES = {CaptionOptions.BOTH, CaptionOptions.TRANSLATED, CaptionOptions.ORIGINAL};

    private final LiveTranslationSettingsPage host;
    private final ModSettingsActivity.TranslationUi ui;

    TranslationOptionsPages(LiveTranslationSettingsPage host) {
        this.host = host;
        ui = host.ui;
    }

    void editTranslation(boolean outgoing) {
        DetailPage page = new DetailPage(host);
        ui.header(page, host.t("翻译设置", "Translation settings"));
        LinearLayout fields = ui.card(page);
        page.option(fields, host.t("目标语言", "Target language"), () -> ui.chooseLanguage(outgoing, host::save),
                () -> ui.languageLabel(outgoing ? AiTranslationSettings.sendLanguage() : AiTranslationSettings.receiveLanguage()));
        page.option(fields, host.t("翻译模型", "Translation model"), () -> host.modelPages.chooseProfile(outgoing), () -> host.modelPages.profileLabel(outgoing));
        if (outgoing) {
            host.note(page, host.t("翻译后可以编辑或恢复原文，确认后再自行发送。",
                    "You can edit the translation or restore your draft before sending it yourself."));
        } else {
            String scope = host.t("翻译范围", "Translation scope");
            String[] scopes = {host.t("全部评论", "All comments"), host.t("仅主播评论", "Host comments only"),
                    host.t("仅回复或 @ 我的评论", "Replies and mentions of me"), host.t("仅手动翻译", "Manual only")};
            page.option(fields, scope, () -> host.choose(scope, COMMENT_SCOPES, scopes, AiTranslationSettings.commentScope(),
                    value -> host.save(() -> AiTranslationSettings.setCommentScope(value))),
                    () -> scopes[index(COMMENT_SCOPES, AiTranslationSettings.commentScope())]);
            page.option(fields, host.t("不翻译语言", "Languages to skip"), this::chooseExcludedLanguages, this::excludedLanguagesLabel);
            Toggle own = ui.toggle(fields, host.t("翻译自己的评论", "Translate my own comments"),
                    host.t("仅在所选范围内自动翻译自己的评论。范围外的评论仍可手动翻译。",
                            "Include your own comments within the selected scope. You can translate other comments manually."),
                    AiTranslationSettings::translateOwnCommentsEnabled,
                    value -> host.save(() -> AiTranslationSettings.setTranslateOwnCommentsEnabled(value)));
            ui.header(page, host.t("失败处理", "When translation fails"));
            LinearLayout retry = ui.card(page);
            Toggle automatic = ui.toggle(retry, host.t("自动重试", "Auto retry"),
                    host.t("自动翻译失败时，再尝试翻译这条评论。", "Try translating a comment again after automatic translation fails."),
                    AiTranslationSettings::autoRetryEnabled, value -> {
                        ui.animateRows(page);
                        host.save(() -> AiTranslationSettings.setAutoRetryEnabled(value));
                    });
            TextView count = host.navigation(retry, host.t("重试次数", "Retry count"), this::chooseAutoRetryCount);
            page.updates.add(() -> {
                sync(own, AiTranslationSettings.translateOwnCommentsEnabled());
                sync(automatic, AiTranslationSettings.autoRetryEnabled());
                ((View) count.getParent()).setVisibility(automatic.checked() ? View.VISIBLE : View.GONE);
                count.setText(retryCountLabel(AiTranslationSettings.autoRetryCount()));
            });
            ui.header(page, host.t("翻译记录", "Translation history"));
            LinearLayout history = ui.card(page);
            page.option(history, host.t("保留数量", "Record limit"), this::chooseHistoryRecordLimit, this::historyLimitLabel);
            String clear = host.t("清理方式", "When to clear");
            page.option(history, clear, () -> host.choose(clear,
                    new String[]{AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT, AiTranslationSettings.DISPLAY_RETENTION_PROCESS},
                    new String[]{host.t("退出直播间时清空（默认）", "Clear when leaving the live room (default)"),
                            host.t("保留到 TikTok 进程结束", "Keep until the TikTok process ends")},
                    AiTranslationSettings.displayRetentionMode(),
                    value -> host.save(() -> AiTranslationSettings.setDisplayRetentionMode(value))), this::displayRetentionLabel);
        }
        ui.openPage(outgoing ? host.t("输入框翻译", "Composer") : host.t("评论翻译", "Comments"), page);
    }

    private String retryCountLabel(int count) { return count + host.t(" 次", count == 1 ? " retry" : " retries"); }

    private void chooseAutoRetryCount() {
        String[] values = {"1", "2", "3", "4", "5"};
        String[] labels = new String[values.length];
        for (int index = 0; index < values.length; index++) labels[index] = retryCountLabel(index + 1);
        host.choose(host.t("重试次数", "Retry count"), values, labels,
                Integer.toString(AiTranslationSettings.autoRetryCount()),
                value -> host.save(() -> AiTranslationSettings.setAutoRetryCount(Integer.parseInt(value))));
    }

    private String historyLimitLabel() {
        return String.format(Locale.ROOT, host.t("%d 条", "%d records"), AiTranslationSettings.displayRecordLimit());
    }

    private String displayRetentionLabel() {
        return AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit()
                ? host.t("退出直播间时清空", "Clear when leaving the live room")
                : host.t("保留到 TikTok 进程结束", "Keep until the TikTok process ends");
    }

    private void chooseHistoryRecordLimit() {
        String defaultLimit = Integer.toString(AiTranslationSettings.DEFAULT_DISPLAY_RECORD_LIMIT);
        String[] values = {"100", "200", "500", defaultLimit, "custom"};
        String[] labels = {"100", "200", "500", defaultLimit + host.t("（默认）", " (default)"), host.t("自定义", "Custom")};
        String current = Integer.toString(AiTranslationSettings.displayRecordLimit());
        Function<String, String> saveLimit = host.numberSaver(
                AiTranslationSettings.MIN_DISPLAY_RECORD_LIMIT, AiTranslationSettings.MAX_DISPLAY_RECORD_LIMIT,
                host.t("请输入 100–50000 之间的整数", "Enter a whole number from 100 to 50000"),
                AiTranslationSettings::setDisplayRecordLimit);
        host.choose(host.t("保留数量", "Record limit"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) {
                        saveLimit.apply(value);
                        return;
                    }
                    ui.input(host.t("自定义保留数量（100–50000）", "Custom record limit (100–50000)"),
                            Integer.toString(AiTranslationSettings.displayRecordLimit()), InputType.TYPE_CLASS_NUMBER, saveLimit);
                });
    }

    private String excludedLanguagesLabel() {
        List<String> values = AiTranslationSettings.excludedReceiveLanguages();
        return values.isEmpty() ? host.t("无", "None") : values.size() == 1
                ? excludedLanguageLabel(values.get(0)) : host.t("已选 ", "Selected: ") + values.size();
    }

    private String excludedLanguageLabel(String code) {
        switch (code) {
            case "th": return "ไทย";
            case "el": return "Ελληνικά";
            case "he": return "עברית";
            default:
                String label = ui.languageLabel(code);
                return label.equals(code) ? Locale.forLanguageTag(code)
                        .getDisplayLanguage(host.chinese ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH) : label;
        }
    }

    private void chooseExcludedLanguages() {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, host.t("不翻译语言", "Languages to skip"));
        Set<String> selected = new LinkedHashSet<>(AiTranslationSettings.excludedReceiveLanguages());
        LinearLayout list = ui.sheetColumn();
        List<String> presets = Arrays.asList(TranslationLanguages.CODES);
        for (String code : presets) {
            ui.toggle(list, ui.languageLabel(code), null, () -> selected.contains(code), value -> {
                if (value) selected.add(code);
                else selected.remove(code);
            });
        }
        List<String> custom = new ArrayList<>();
        for (String code : selected) if (!presets.contains(code)) custom.add(code);
        EditText customLanguages = ui.field(list, host.t("自定义语言", "Custom languages"), String.join(", ", custom), false, false);
        customLanguages.setHint(host.t("如 th, it；用逗号或空格分隔", "e.g. th, it; separate with commas or spaces"));
        customLanguages.setContentDescription(host.t("自定义语言，输入语言代码，用逗号或空格分隔", "Custom languages. Enter language codes separated by commas or spaces"));
        customLanguages.setFilters(new InputFilter[]{new InputFilter.LengthFilter(512)});
        content.addView(ui.capped(list));
        ui.button(content, host.t("保存", "Save"), () -> {
            Set<String> languages = new LinkedHashSet<>();
            for (String code : presets) if (selected.contains(code)) languages.add(code);
            String text = customLanguages.getText().toString().trim();
            for (String value : text.isEmpty() ? new String[0] : text.split("[\\s,，、;；]+")) {
                if (value.isEmpty()) continue;
                String code = LiveTranslationLanguagePolicy.canonical(value);
                if (code.isEmpty() || value.length() > 64) {
                    customLanguages.setError(host.t("暂不支持识别此语言，请检查语言代码", "This language cannot be identified locally. Check the language code"));
                    customLanguages.requestFocus();
                    return;
                }
                languages.add(code);
            }
            if (host.save(() -> AiTranslationSettings.setExcludedReceiveLanguages(new ArrayList<>(languages)))) ui.closeSheet();
        });
        ui.openSheet(content);
    }

    private String[] captionLabels() {
        return new String[]{host.t("双语字幕", "Bilingual"), host.t("仅显示译文", "Translation only"), host.t("仅显示原文", "Transcript only")};
    }

    String captionLabel() {
        return captionLabels()[index(CAPTION_MODES, AiTranslationSettings.captions().mode)];
    }

    void editAudioCaptions() {
        DetailPage page = new DetailPage(host);
        ui.header(page, host.t("字幕设置", "Caption settings"));
        LinearLayout fields = ui.card(page);
        String mode = host.t("显示模式", "Display mode");
        page.option(fields, mode, () -> host.choose(mode, CAPTION_MODES, captionLabels(), AiTranslationSettings.captions().mode,
                value -> host.save(() -> AiTranslationSettings.setCaptionOption("mode", value))), this::captionLabel);
        host.navigation(fields, host.t("字幕外观", "Caption appearance"), host.displayPages::editCaptionStyle);
        host.modelPages.addCaptionModels(page);
        ui.header(page, host.t("使用帮助", "Help"));
        String help = host.t("字幕操作说明", "Using captions");
        host.navigation(ui.card(page), help, () -> ui.showInfo(help, host.t(
                "开启后，直播音频片段会发送到所选语音识别服务。字幕目标语言跟随评论翻译。\n\n点字幕或淡色 CC 回看，点底部下箭头回到最新字幕。点减号收起，点 CC 恢复。\n\n实时字幕、历史框和 CC 共用位置。长按拖动字幕，或直接拖动顶部横条、CC。拖动右下角调整大小。",
                "Audio clips go to the selected speech service. Captions use the comment language.\n\nTap captions or the faded CC to review history. Tap the down arrow to return to the latest caption. Tap minus to minimize and CC to resume.\n\nCaptions, history and CC share a position. Hold and drag captions, or drag the top handle or CC directly. Drag the bottom corner to resize.")));
        ui.openPage(host.t("直播音频字幕", "LIVE captions"), page);
    }

    void editAdvanced() {
        DetailPage page = new DetailPage(host);
        page.setPadding(0, host.dp(8), 0, 0);
        LinearLayout fields = ui.card(page);
        page.option(fields, host.t("翻译提示词", "Translation prompt"), this::editPrompt,
                () -> AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE.equals(AiTranslationSettings.promptTemplate())
                        ? host.t("默认", "Default") : host.t("自定义", "Custom"));
        page.option(fields, host.t("翻译并发数", "Translation concurrency"), this::chooseConcurrency,
                () -> Integer.toString(AiTranslationSettings.concurrency()));
        page.option(fields, host.t("翻译超时", "Translation timeout"), this::chooseTimeout,
                () -> timeoutLabel(AiTranslationSettings.timeoutSeconds()));
        ui.openPage(host.t("高级设置", "Advanced settings"), page);
    }

    private void chooseConcurrency() {
        String[] values = new String[10];
        for (int i = 0; i < values.length; i++) values[i] = Integer.toString(i + 1);
        host.choose(host.t("翻译并发数", "Translation concurrency"), values, values,
                Integer.toString(AiTranslationSettings.concurrency()), value ->
                        host.save(() -> AiTranslationSettings.setConcurrency(Integer.parseInt(value))));
    }

    private String timeoutLabel(int seconds) { return seconds + host.t(" 秒", " seconds"); }

    private void chooseTimeout() {
        String[] values = {"5", "10", "15", "30", "45", "60", "90", "120", "custom"};
        String[] labels = new String[values.length];
        for (int i = 0; i < values.length - 1; i++) labels[i] = timeoutLabel(Integer.parseInt(values[i]));
        labels[2] += host.t("（默认）", " (default)");
        labels[labels.length - 1] = host.t("自定义", "Custom");
        String current = Integer.toString(AiTranslationSettings.timeoutSeconds());
        host.choose(host.t("翻译超时", "Translation timeout"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) {
                        host.save(() -> AiTranslationSettings.setTimeoutSeconds(Integer.parseInt(value)));
                        return;
                    }
                    ui.input(host.t("自定义超时时间（5–120 秒）", "Custom timeout (5–120 seconds)"),
                            Integer.toString(AiTranslationSettings.timeoutSeconds()), InputType.TYPE_CLASS_NUMBER, text -> {
                                int seconds;
                                try { seconds = Integer.parseInt(text); }
                                catch (NumberFormatException error) { return host.t("请输入 5–120 之间的整数秒数", "Enter a whole number from 5 to 120 seconds"); }
                                if (seconds < AiTranslationSettings.MIN_TIMEOUT_SECONDS || seconds > AiTranslationSettings.MAX_TIMEOUT_SECONDS) {
                                    return host.t("请输入 5–120 之间的整数秒数", "Enter a whole number from 5 to 120 seconds");
                                }
                                return host.save(() -> AiTranslationSettings.setTimeoutSeconds(seconds)) ? null
                                        : host.t("无法保存设置", "Could not save settings");
                            });
                });
    }

    private void editPrompt() {
        LinearLayout page = ui.column();
        page.setPadding(0, host.dp(8), 0, 0);
        LinearLayout fields = ui.card(page);
        EditText prompt = ui.field(fields, host.t("提示词内容", "Prompt text"), AiTranslationSettings.promptTemplate(), false, true);
        prompt.setMinLines(8);
        prompt.setMaxLines(18);
        prompt.setGravity(Gravity.TOP | Gravity.START);
        prompt.setFilters(new InputFilter[]{new InputFilter.LengthFilter(AiTranslationSettings.MAX_PROMPT_LENGTH)});
        prompt.setHint(host.t("留空使用默认提示词", "Leave blank for the default prompt"));
        host.navigation(fields, host.t("恢复默认提示词", "Restore default prompt"), () -> {
            prompt.setText(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE);
            prompt.setError(null);
        });
        ui.button(page, host.t("保存", "Save"), () -> {
            if (host.save(() -> AiTranslationSettings.setPromptTemplate(prompt.getText().toString()))) ui.closePage();
        });
        ui.openPage(host.t("翻译提示词", "Translation prompt"), page);
    }
}
