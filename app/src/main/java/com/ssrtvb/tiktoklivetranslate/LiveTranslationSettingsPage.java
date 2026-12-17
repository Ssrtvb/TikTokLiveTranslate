package com.ssrtvb.tiktoklivetranslate;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

/** Translation controls share the host's rows, typography, navigation and bottom sheets. */
@android.annotation.SuppressLint("ViewConstructor")
final class LiveTranslationSettingsPage extends LinearLayout {
    private static final String[] LANGUAGE_CODES = TranslationLanguages.CODES;
    private static final String[] LANGUAGE_NAMES = TranslationLanguages.NAMES;
    private static final String[] PROTOCOLS = {"openai", "openai_responses", "claude", "gemini"};
    private static final String[] PROTOCOL_NAMES = {"OpenAI Chat Completions", "OpenAI Responses", "Claude (Anthropic)", "Gemini (Google)"};
    private static final String[] DEFAULT_URLS = {"https://api.openai.com/v1", "https://api.openai.com/v1", "https://api.anthropic.com/v1", "https://generativelanguage.googleapis.com/v1beta"};
    private static final String[] EFFORTS = {"auto", "low", "medium", "high", "xhigh", "max", "custom"};
    private static final String[] FORMATS = {"auto", "openai_chat_completions", "openai_responses", "deepseek", "anthropic", "dashscope", "custom_json"};
    private static final String[] FORMAT_NAMES = {"Auto", "OpenAI Chat Completions", "OpenAI Responses", "DeepSeek", "Anthropic", "DashScope", "JSON"};

    private final ModSettingsActivity activity;
    private final ModSettingsActivity.TranslationUi ui;
    private final Palette palette;
    private final boolean chinese;
    private final LinearLayout profiles;
    private final Toggle receive;
    private final Toggle translateOwnComments;
    private final TextView animatedTranslation;
    private final TextView translationHistory;
    private final Toggle send;
    private final TextView receiveLanguage;
    private final TextView excludedReceiveLanguages;
    private final TextView sendLanguage;
    private final TextView receiveModel;
    private final TextView sendModel;
    private final Toggle autoRetry;
    private final TextView autoRetryCount;
    private final TextView translationTextSize;
    private final TextView concurrency;
    private final TextView promptTemplate;
    private final TextView timeout;
    private final TextView translationColor;
    private final Runnable refreshTask = () -> {
        if (isAttachedToWindow()) refresh();
    };
    private final Runnable changed = () -> {
        if (!isAttachedToWindow()) return;
        removeCallbacks(refreshTask);
        post(refreshTask);
    };

    static String title(Locale locale) {
        return "zh".equals(locale.getLanguage()) ? "直播翻译" : "LIVE translation";
    }

    static View create(ModSettingsActivity activity, Palette palette, Locale locale) {
        AiTranslationSettings.init(activity.getApplicationContext());
        return new LiveTranslationSettingsPage(activity, palette, locale);
    }

    private LiveTranslationSettingsPage(ModSettingsActivity activity, Palette palette, Locale locale) {
        super(activity);
        this.activity = activity;
        ui = activity.translationUi();
        this.palette = palette;
        chinese = "zh".equals(locale.getLanguage());
        setOrientation(VERTICAL);
        setPadding(0, dp(8), 0, dp(20));
        ui.header(this, t("收到的评论", "Incoming comments"));
        LinearLayout incoming = ui.card(this);
        receive = ui.toggle(incoming, t("自动翻译收到的评论", "Translate incoming comments"),
                t("在直播评论下方显示译文，方便阅读。", "Show translations below live comments for easier reading."),
                AiTranslationSettings::receiveEnabled, value -> save(() -> AiTranslationSettings.setReceiveEnabled(value)));
        translateOwnComments = ui.toggle(incoming, t("翻译自己的评论", "Translate my own comments"),
                t("显示自己已发送评论的译文。", "Show translations of your own posted comments."),
                AiTranslationSettings::translateOwnCommentsEnabled,
                value -> save(() -> AiTranslationSettings.setTranslateOwnCommentsEnabled(value)));
        receiveLanguage = navigation(incoming, t("接收目标语言", "Incoming language"), () -> chooseLanguage(false));
        receiveModel = navigation(incoming, t("接收模型", "Incoming model"), () -> chooseProfile(false));
        excludedReceiveLanguages = navigation(incoming, t("不翻译语言", "Languages to skip"), this::chooseExcludedLanguages);
        autoRetry = ui.toggle(incoming, t("自动重试", "Auto retry"),
                t("自动翻译失败时，再尝试翻译这条评论。", "Try translating a comment again after automatic translation fails."),
                AiTranslationSettings::autoRetryEnabled, value -> save(() -> AiTranslationSettings.setAutoRetryEnabled(value)));
        autoRetryCount = navigation(incoming, t("自动重试次数", "Auto retry count"), this::chooseAutoRetryCount);
        ui.header(this, t("输入框翻译", "Composer translation"));
        LinearLayout composer = ui.card(this);
        send = ui.toggle(composer, t("输入框翻译按钮", "Composer translation button"),
                t("翻译输入框中的文字，可编辑或恢复原文，再自行发送。", "Translate the draft, then edit or restore it before sending it yourself."),
                AiTranslationSettings::sendEnabled, value -> save(() -> AiTranslationSettings.setSendEnabled(value)));
        sendLanguage = navigation(composer, t("发送目标语言", "Outgoing language"), () -> chooseLanguage(true));
        sendModel = navigation(composer, t("发送模型", "Outgoing model"), () -> chooseProfile(true));
        ui.header(this, t("显示与记录", "Display and history"));
        LinearLayout display = ui.card(this);
        animatedTranslation = navigation(display, t("逐段显示译文", "Reveal translations gradually"), this::editAnimationSettings);
        translationColor = navigation(display, t("译文颜色", "Translation color"), this::editTranslationColor);
        translationTextSize = navigation(display, t("译文字号", "Translation text size"), this::chooseTranslationTextSize);
        translationHistory = navigation(display, t("翻译记录设置", "Translation history settings"), this::editHistorySettings);
        ui.header(this, t("通用设置", "General settings"));
        LinearLayout general = ui.card(this);
        promptTemplate = navigation(general, t("翻译提示词", "Translation prompt"), this::editPrompt);
        concurrency = navigation(general, t("翻译并发数", "Translation concurrency"), this::chooseConcurrency);
        timeout = navigation(general, t("翻译超时", "Translation timeout"), this::chooseTimeout);
        ui.header(this, t("模型配置", "Model configurations"));
        profiles = ui.card(this);
        LinearLayout more = ui.card(this);
        ((LayoutParams) more.getLayoutParams()).topMargin = dp(24);
        navigation(more, t("更多", "More"), this::editMorePage);
        refresh();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        AiTranslationSettings.listen(changed);
        refresh();
    }

    @Override protected void onDetachedFromWindow() {
        AiTranslationSettings.unlisten(changed);
        removeCallbacks(refreshTask);
        super.onDetachedFromWindow();
    }

    private void refresh() {
        receive.setChecked(AiTranslationSettings.receiveEnabled(), false);
        translateOwnComments.setChecked(AiTranslationSettings.translateOwnCommentsEnabled(), false);
        animatedTranslation.setText(AiTranslationSettings.animatedTranslationEnabled()
                ? revealTimingLabel() : t("已关闭", "Off"));
        translationHistory.setText(historyLimitLabel());
        send.setChecked(AiTranslationSettings.sendEnabled(), false);
        receiveLanguage.setText(languageLabel(AiTranslationSettings.receiveLanguage()));
        excludedReceiveLanguages.setText(excludedLanguagesLabel());
        sendLanguage.setText(languageLabel(AiTranslationSettings.sendLanguage()));
        receiveModel.setText(profileLabel(false));
        sendModel.setText(profileLabel(true));
        autoRetry.setChecked(AiTranslationSettings.autoRetryEnabled(), false);
        ((View) autoRetryCount.getParent()).setVisibility(AiTranslationSettings.autoRetryEnabled() ? VISIBLE : GONE);
        autoRetryCount.setText(retryCountLabel(AiTranslationSettings.autoRetryCount()));
        translationTextSize.setText(String.format(Locale.ROOT, "%d%%", AiTranslationSettings.translationTextSizePercent()));
        concurrency.setText(String.format(Locale.ROOT, "%d", AiTranslationSettings.concurrency()));
        promptTemplate.setText(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE.equals(AiTranslationSettings.promptTemplate())
                ? t("默认", "Default") : t("自定义", "Custom"));
        timeout.setText(timeoutLabel(AiTranslationSettings.timeoutSeconds()));
        translationColor.setText(AiTranslationSettings.translationColor().isEmpty()
                ? t("默认", "Default") : AiTranslationSettings.translationColor());
        profiles.removeAllViews();
        AiTranslationSettings.Profile incoming = AiTranslationSettings.active(false);
        AiTranslationSettings.Profile outgoing = AiTranslationSettings.active(true);
        for (AiTranslationSettings.Profile profile : AiTranslationSettings.profiles()) {
            TextView value = navigation(profiles, profile.name, () -> profileMenu(profile));
            boolean receiving = incoming != null && incoming.id.equals(profile.id);
            boolean sending = outgoing != null && outgoing.id.equals(profile.id);
            value.setText(receiving && sending ? t("接收 / 发送", "Incoming / outgoing")
                    : receiving ? t("接收", "Incoming") : sending ? t("发送", "Outgoing") : "");
        }
        navigation(profiles, t("添加模型配置", "Add configuration"), () -> edit(null));
    }

    private TextView navigation(LinearLayout parent, String title, Runnable action) {
        return ui.navigation(parent, title, null, view -> action.run());
    }

    private String profileLabel(boolean outgoing) {
        AiTranslationSettings.Profile profile = AiTranslationSettings.active(outgoing);
        return profile == null ? t("未选择", "Not selected") : profile.name;
    }

    private void chooseProfile(boolean outgoing) {
        List<AiTranslationSettings.Profile> available = AiTranslationSettings.profiles();
        if (available.isEmpty()) { edit(null); return; }
        String[] ids = new String[available.size()];
        String[] names = new String[available.size()];
        for (int index = 0; index < available.size(); index++) {
            ids[index] = available.get(index).id;
            names[index] = available.get(index).name;
        }
        AiTranslationSettings.Profile current = AiTranslationSettings.active(outgoing);
        choose(outgoing ? t("发送模型", "Outgoing model") : t("接收模型", "Incoming model"),
                ids, names, current == null ? "" : current.id,
                id -> save(() -> AiTranslationSettings.select(id, outgoing)));
    }

    private String retryCountLabel(int count) { return count + t(" 次", count == 1 ? " retry" : " retries"); }

    private void chooseAutoRetryCount() {
        String[] values = {"1", "2", "3", "4", "5"};
        String[] labels = new String[values.length];
        for (int index = 0; index < values.length; index++) labels[index] = retryCountLabel(index + 1);
        choose(t("自动重试次数", "Auto retry count"), values, labels,
                Integer.toString(AiTranslationSettings.autoRetryCount()),
                value -> save(() -> AiTranslationSettings.setAutoRetryCount(Integer.parseInt(value))));
    }

    private void chooseTranslationTextSize() {
        String[] values = {"60", "75", "90", "100", "110", "125", "150", "custom"};
        String[] labels = {"60%", "75%", "90%" + t("（默认）", " (default)"), "100%", "110%", "125%", "150%", t("自定义", "Custom")};
        String current = Integer.toString(AiTranslationSettings.translationTextSizePercent());
        Function<String, String> saveSize = numberSaver(60, 150,
                t("请输入 60–150 之间的整数", "Enter a whole number from 60 to 150"),
                AiTranslationSettings::setTranslationTextSizePercent, this::refresh);
        choose(t("译文字号", "Translation text size"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) { saveSize.apply(value); return; }
                    input(t("自定义译文字号（60–150%）", "Custom translation text size (60–150%)"), current,
                            InputType.TYPE_CLASS_NUMBER, saveSize);
                });
    }

    private String revealTimingLabel() {
        return AiTranslationSettings.revealAfterComplete()
                ? t("完整返回后播放", "After the complete result") : t("边接收边显示", "As text arrives");
    }

    private String revealDurationLabel(int millis) { return millis + t(" 毫秒", " ms"); }

    private String historyLimitLabel() {
        return String.format(Locale.ROOT, t("%d 条", "%d records"), AiTranslationSettings.displayRecordLimit());
    }

    private String displayRetentionLabel() {
        return AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit()
                ? t("退出直播间时清空", "Clear when leaving the live room")
                : t("保留到 TikTok 进程结束", "Keep until the TikTok process ends");
    }

    private String revealStyleLabel() {
        return AiTranslationSettings.revealByCharacter()
                ? t("逐字", "Character by character") : t("小段", "Small chunks");
    }

    private void editAnimationSettings() {
        LinearLayout page = column();
        page.setPadding(0, dp(8), 0, dp(20));
        LinearLayout master = ui.card(page);
        LinearLayout options = column();
        ui.toggle(master, t("启用逐段显示", "Enable gradual reveal"),
                t("让评论译文逐字或逐段出现。", "Let comment translations appear character by character or in small chunks."),
                AiTranslationSettings::animatedTranslationEnabled, value -> {
                    save(() -> AiTranslationSettings.setAnimatedTranslationEnabled(value));
                    options.setVisibility(AiTranslationSettings.animatedTranslationEnabled() ? VISIBLE : GONE);
                });
        page.addView(options, new LayoutParams(-1, -2));
        ui.header(options, t("动画设置", "Animation settings"));
        LinearLayout fields = ui.card(options);
        TextView timing = navigation(fields, t("显示时机", "When to reveal"), () -> { });
        TextView duration = navigation(fields, t("播放时长", "Playback duration"), () -> { });
        TextView style = navigation(fields, t("显示方式", "Reveal style"), () -> { });
        Runnable update = () -> {
            options.setVisibility(AiTranslationSettings.animatedTranslationEnabled() ? VISIBLE : GONE);
            timing.setText(revealTimingLabel());
            duration.setText(revealDurationLabel(AiTranslationSettings.revealDurationMillis()));
            style.setText(revealStyleLabel());
        };
        ((View) timing.getParent()).setOnClickListener(Safe.click("settings", view ->
                choose(t("显示时机", "When to reveal"), new String[]{"live", "complete"},
                        new String[]{t("边接收边显示", "As text arrives"), t("完整返回后播放", "After the complete result")},
                        AiTranslationSettings.revealAfterComplete() ? "complete" : "live", value -> {
                            if (save(() -> AiTranslationSettings.setRevealAfterComplete("complete".equals(value)))) update.run();
                        })));
        ((View) duration.getParent()).setOnClickListener(Safe.click("settings", view -> chooseRevealDuration(update)));
        ((View) style.getParent()).setOnClickListener(Safe.click("settings", view ->
                choose(t("显示方式", "Reveal style"), new String[]{"character", "chunks"},
                        new String[]{t("逐字", "Character by character"), t("小段（默认）", "Small chunks (default)")},
                        AiTranslationSettings.revealByCharacter() ? "character" : "chunks", value -> {
                            if (save(() -> AiTranslationSettings.setRevealByCharacter("character".equals(value)))) update.run();
                        })));
        update.run();
        ui.openPage(t("逐段显示译文", "Reveal translations gradually"), page);
    }

    private void editHistorySettings() {
        LinearLayout page = column();
        page.setPadding(0, dp(8), 0, dp(20));
        LinearLayout fields = ui.card(page);
        TextView recordLimit = navigation(fields, t("保留数量", "Record limit"), () -> { });
        TextView retention = navigation(fields, t("清理方式", "When to clear"), () -> { });
        Runnable update = () -> {
            recordLimit.setText(historyLimitLabel());
            retention.setText(displayRetentionLabel());
        };
        ((View) recordLimit.getParent()).setOnClickListener(Safe.click("settings", view -> chooseHistoryRecordLimit(update)));
        ((View) retention.getParent()).setOnClickListener(Safe.click("settings", view ->
                choose(t("清理方式", "When to clear"),
                        new String[]{AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT, AiTranslationSettings.DISPLAY_RETENTION_PROCESS},
                        new String[]{t("退出直播间时清空（默认）", "Clear when leaving the live room (default)"),
                                t("保留到 TikTok 进程结束", "Keep until the TikTok process ends")},
                        AiTranslationSettings.displayRetentionMode(), value -> {
                            if (save(() -> AiTranslationSettings.setDisplayRetentionMode(value))) update.run();
                        })));
        update.run();
        ui.openPage(t("翻译记录设置", "Translation history settings"), page);
    }

    private void chooseHistoryRecordLimit(Runnable update) {
        String[] values = {"1000", "5000", "10000", "20000", "50000", "custom"};
        String[] labels = {"1000", "5000", "10000" + t("（默认）", " (default)"), "20000", "50000", t("自定义", "Custom")};
        String current = Integer.toString(AiTranslationSettings.displayRecordLimit());
        Function<String, String> saveLimit = numberSaver(
                AiTranslationSettings.MIN_DISPLAY_RECORD_LIMIT, AiTranslationSettings.MAX_DISPLAY_RECORD_LIMIT,
                t("请输入 100–50000 之间的整数", "Enter a whole number from 100 to 50000"),
                AiTranslationSettings::setDisplayRecordLimit, update);
        choose(t("保留数量", "Record limit"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) {
                        saveLimit.apply(value);
                        return;
                    }
                    input(t("自定义保留数量（100–50000）", "Custom record limit (100–50000)"),
                            Integer.toString(AiTranslationSettings.displayRecordLimit()), InputType.TYPE_CLASS_NUMBER, saveLimit);
                });
    }

    private void chooseRevealDuration(Runnable update) {
        String[] values = {"300", "600", "1200", "custom"};
        String[] labels = {revealDurationLabel(300), revealDurationLabel(600) + t("（默认）", " (default)"),
                revealDurationLabel(1200), t("自定义", "Custom")};
        String current = Integer.toString(AiTranslationSettings.revealDurationMillis());
        Function<String, String> saveDuration = numberSaver(
                AiTranslationSettings.MIN_REVEAL_DURATION_MILLIS, AiTranslationSettings.MAX_REVEAL_DURATION_MILLIS,
                t("请输入 100–5000 之间的整数毫秒数", "Enter a whole number from 100 to 5000 ms"),
                AiTranslationSettings::setRevealDurationMillis, update);
        choose(t("播放时长", "Playback duration"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) {
                        saveDuration.apply(value);
                        return;
                    }
                    input(t("自定义播放时长（100–5000 毫秒）", "Custom playback duration (100–5000 ms)"),
                            Integer.toString(AiTranslationSettings.revealDurationMillis()), InputType.TYPE_CLASS_NUMBER, saveDuration);
                });
    }

    private Function<String, String> numberSaver(int min, int max, String invalid, IntConsumer setter, Runnable update) {
        return text -> {
            int value;
            try { value = Integer.parseInt(text); }
            catch (NumberFormatException error) { return invalid; }
            if (value < min || value > max || !text.matches("[0-9]+")) return invalid;
            if (!save(() -> setter.accept(value))) return t("无法保存设置", "Could not save settings");
            update.run();
            return null;
        };
    }

    private void chooseLanguage(boolean outgoing) {
        String current = outgoing ? AiTranslationSettings.sendLanguage() : AiTranslationSettings.receiveLanguage();
        String[] values = new String[LANGUAGE_CODES.length + 1];
        String[] names = new String[values.length];
        System.arraycopy(LANGUAGE_CODES, 0, values, 0, LANGUAGE_CODES.length);
        for (int i = 0; i < LANGUAGE_CODES.length; i++) names[i] = languageLabel(LANGUAGE_CODES[i]);
        values[values.length - 1] = "custom";
        names[names.length - 1] = t("自定义", "Custom");
        choose(outgoing ? t("发送目标语言", "Outgoing language") : t("接收目标语言", "Incoming language"),
                values, names, current, value -> {
                    if ("custom".equals(value)) input(t("自定义目标语言", "Custom target language"), current,
                            InputType.TYPE_CLASS_TEXT, text -> {
                                if (!text.matches("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*") || text.length() > 64) {
                                    return t("请输入语言代码，例如 it、zh-Hant", "Enter a language code such as it or zh-Hant");
                                }
                                setLanguage(outgoing, text);
                                return null;
                            });
                    else setLanguage(outgoing, value);
                });
    }

    private void setLanguage(boolean outgoing, String value) {
        save(() -> {
            if (outgoing) AiTranslationSettings.setSendLanguage(value);
            else AiTranslationSettings.setReceiveLanguage(value);
        });
    }

    private String excludedLanguagesLabel() {
        List<String> values = AiTranslationSettings.excludedReceiveLanguages();
        return values.isEmpty() ? t("无", "None") : values.size() == 1
                ? excludedLanguageLabel(values.get(0)) : t("已选 ", "Selected: ") + values.size();
    }

    private String excludedLanguageLabel(String code) {
        switch (code) {
            case "th": return "ไทย";
            case "el": return "Ελληνικά";
            case "he": return "עברית";
            default:
                String label = languageLabel(code);
                return label.equals(code) ? Locale.forLanguageTag(code)
                        .getDisplayLanguage(chinese ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH) : label;
        }
    }

    private void chooseExcludedLanguages() {
        LinearLayout content = column();
        heading(content, t("不翻译语言", "Languages to skip"));
        Set<String> selected = new LinkedHashSet<>(AiTranslationSettings.excludedReceiveLanguages());
        LinearLayout list = column();
        List<String> presets = Arrays.asList(LANGUAGE_CODES);
        for (String code : presets) {
            ui.toggle(list, languageLabel(code), null, () -> selected.contains(code), value -> {
                if (value) selected.add(code);
                else selected.remove(code);
            });
        }
        List<String> custom = new ArrayList<>();
        for (String code : selected) if (!presets.contains(code)) custom.add(code);
        EditText customLanguages = field(list, t("自定义语言", "Custom languages"), String.join(", ", custom), false, false);
        customLanguages.setHint(t("如 th, it；用逗号或空格分隔", "e.g. th, it; separate with commas or spaces"));
        customLanguages.setContentDescription(t("自定义语言，输入语言代码，用逗号或空格分隔", "Custom languages. Enter language codes separated by commas or spaces"));
        customLanguages.setFilters(new InputFilter[]{new InputFilter.LengthFilter(512)});
        content.addView(ui.capped(list));
        button(content, t("保存", "Save"), () -> {
            Set<String> languages = new LinkedHashSet<>();
            for (String code : presets) if (selected.contains(code)) languages.add(code);
            String text = customLanguages.getText().toString().trim();
            for (String value : text.isEmpty() ? new String[0] : text.split("[\\s,，、;；]+")) {
                if (value.isEmpty()) continue;
                String code = LiveTranslationLanguagePolicy.canonical(value);
                if (code.isEmpty() || value.length() > 64) {
                    customLanguages.setError(t("暂不支持识别此语言，请检查语言代码", "This language cannot be identified locally. Check the language code"));
                    customLanguages.requestFocus();
                    return;
                }
                languages.add(code);
            }
            if (save(() -> AiTranslationSettings.setExcludedReceiveLanguages(new ArrayList<>(languages)))) ui.closeSheet();
        });
        ui.openSheet(content);
    }

    private void chooseConcurrency() {
        String[] values = new String[10];
        for (int i = 0; i < values.length; i++) values[i] = Integer.toString(i + 1);
        choose(t("翻译并发数", "Translation concurrency"), values, values,
                Integer.toString(AiTranslationSettings.concurrency()), value ->
                        save(() -> AiTranslationSettings.setConcurrency(Integer.parseInt(value))));
    }

    private String timeoutLabel(int seconds) { return seconds + t(" 秒", " seconds"); }

    private void chooseTimeout() {
        String[] values = {"5", "10", "15", "30", "45", "60", "90", "120", "custom"};
        String[] labels = new String[values.length];
        for (int i = 0; i < values.length - 1; i++) labels[i] = timeoutLabel(Integer.parseInt(values[i]));
        labels[2] += t("（默认）", " (default)");
        labels[labels.length - 1] = t("自定义", "Custom");
        String current = Integer.toString(AiTranslationSettings.timeoutSeconds());
        choose(t("翻译超时", "Translation timeout"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) {
                        save(() -> AiTranslationSettings.setTimeoutSeconds(Integer.parseInt(value)));
                        return;
                    }
                    input(t("自定义超时时间（5–120 秒）", "Custom timeout (5–120 seconds)"),
                            Integer.toString(AiTranslationSettings.timeoutSeconds()), InputType.TYPE_CLASS_NUMBER, text -> {
                                int seconds;
                                try { seconds = Integer.parseInt(text); }
                                catch (NumberFormatException error) { return t("请输入 5–120 之间的整数秒数", "Enter a whole number from 5 to 120 seconds"); }
                                if (seconds < AiTranslationSettings.MIN_TIMEOUT_SECONDS || seconds > AiTranslationSettings.MAX_TIMEOUT_SECONDS) {
                                    return t("请输入 5–120 之间的整数秒数", "Enter a whole number from 5 to 120 seconds");
                                }
                                return save(() -> AiTranslationSettings.setTimeoutSeconds(seconds)) ? null
                                        : t("无法保存设置", "Could not save settings");
                            });
                });
    }

    private void editPrompt() {
        LinearLayout page = column();
        page.setPadding(0, dp(8), 0, dp(20));
        LinearLayout fields = ui.card(page);
        EditText prompt = field(fields, t("提示词内容", "Prompt text"), AiTranslationSettings.promptTemplate(), false, true);
        prompt.setMinLines(8);
        prompt.setMaxLines(18);
        prompt.setGravity(Gravity.TOP | Gravity.START);
        prompt.setFilters(new InputFilter[]{new InputFilter.LengthFilter(AiTranslationSettings.MAX_PROMPT_LENGTH)});
        prompt.setHint(t("留空使用默认提示词", "Leave blank for the default prompt"));
        navigation(fields, t("恢复默认提示词", "Restore default prompt"), () -> {
            prompt.setText(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE);
            prompt.setError(null);
        });
        button(page, t("保存", "Save"), () -> {
            if (save(() -> AiTranslationSettings.setPromptTemplate(prompt.getText().toString()))) ui.closePage();
        });
        ui.openPage(t("翻译提示词", "Translation prompt"), page);
    }

    private void editTranslationColor() {
        LinearLayout page = column();
        page.setPadding(0, dp(8), 0, dp(20));
        TextView preview = note(page, t("译文预览：欢迎来到直播间！ @viewer", "Translation preview: Welcome to the live room! @viewer"));
        preview.setTextSize(16);
        preview.setPadding(dp(16), dp(16), dp(16), dp(16));
        android.graphics.drawable.GradientDrawable surface = new android.graphics.drawable.GradientDrawable();
        surface.setColor(0xFF24262A);
        surface.setCornerRadius(dp(14));
        preview.setBackground(surface);
        LayoutParams previewParams = (LayoutParams) preview.getLayoutParams();
        previewParams.setMargins(dp(16), dp(4), dp(16), dp(12));
        preview.setLayoutParams(previewParams);
        LinearLayout fields = ui.card(page);
        EditText hex = field(fields, t("自定义 HEX 颜色", "Custom HEX color"), AiTranslationSettings.translationColor(), false, false);
        hex.setHint("#RRGGBB");
        // Let an eight-digit pasted color remain visible so validation can reject it,
        // rather than silently truncating it into a different, apparently valid color.
        hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        ColorPicker picker = new ColorPicker(color -> hex.setText(String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF)));
        fields.addView(picker, new LayoutParams(-1, -2));
        LinearLayout choices = ui.card(page);
        choices.setPadding(dp(6), dp(6), dp(6), dp(6));
        choices.setShowDividers(SHOW_DIVIDER_NONE);
        String[] colors = {"", "#76E4BC", "#FFD166", "#FF9FC9", "#FFFFFF", "#C4B5FD"};
        String[] names = {t("默认（浅蓝）", "Default (light blue)"), t("薄荷绿", "Mint green"),
                t("暖黄", "Warm yellow"), t("粉色", "Pink"), t("白色", "White"), t("淡紫", "Lavender")};
        TextView[] presets = new TextView[colors.length];
        for (int start = 0; start < colors.length; start += 3) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(HORIZONTAL);
            choices.addView(row, new LayoutParams(-1, -2));
            for (int index = start; index < Math.min(start + 3, colors.length); index++) {
                String color = colors[index];
                TextView preset = colorPreset(names[index], TranslationAppearance.resolveColor(color), () -> hex.setText(color));
                LayoutParams params = new LayoutParams(0, -1, 1);
                params.setMargins(dp(4), dp(4), dp(4), dp(4));
                row.addView(preset, params);
                presets[index] = preset;
            }
        }
        Runnable refreshPreview = () -> {
            String normalized;
            try { normalized = TranslationAppearance.normalizeColor(hex.getText().toString()); }
            catch (IllegalArgumentException error) { return; }
            hex.setError(null);
            int color = TranslationAppearance.resolveColor(normalized);
            preview.setTextColor(color);
            picker.setColor(color);
            for (int i = 0; i < colors.length; i++) {
                TextView preset = presets[i];
                boolean selected = normalized.equals(colors[i]);
                if (preset.getBackground() == null || preset.isSelected() != selected) {
                    preset.setSelected(selected);
                    android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
                    shape.setColor(selected ? palette.pressed : palette.card);
                    shape.setCornerRadius(dp(10));
                    shape.setStroke(dp(selected ? 2 : 1), selected ? palette.textPrimary : palette.hairline);
                    preset.setBackground(new android.graphics.drawable.RippleDrawable(
                            android.content.res.ColorStateList.valueOf(palette.pressed), shape, null));
                }
            }
        };
        hex.addTextChangedListener(watcher(refreshPreview));
        refreshPreview.run();
        button(page, t("保存", "Save"), () -> {
            String normalized;
            try { normalized = TranslationAppearance.normalizeColor(hex.getText().toString()); }
            catch (IllegalArgumentException error) {
                hex.setError(t("请输入 #RRGGBB 格式的颜色", "Enter a color in #RRGGBB format"));
                hex.requestFocus();
                return;
            }
            if (save(() -> AiTranslationSettings.setTranslationColor(normalized))) ui.closePage();
        });
        ui.openPage(t("译文颜色", "Translation color"), page);
    }

    private TextView colorPreset(String name, int color, Runnable pick) {
        TextView view = new TextView(activity);
        view.setText(name);
        view.setTextColor(palette.textPrimary);
        view.setTextSize(12);
        view.setTypeface(Fonts.regular(activity));
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(48));
        view.setPadding(dp(4), dp(8), dp(4), dp(8));
        android.graphics.drawable.GradientDrawable swatch = new android.graphics.drawable.GradientDrawable();
        swatch.setColor(color);
        swatch.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        swatch.setStroke(dp(1), 0x55333333);
        swatch.setBounds(0, 0, dp(14), dp(14));
        view.setCompoundDrawables(null, swatch, null, null);
        view.setCompoundDrawablePadding(dp(4));
        view.setFocusable(true);
        view.setOnClickListener(Safe.click("settings", ignored -> pick.run()));
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.RadioButton");
                ModSettingsActivity.setAccessibilityChecked(info, host.isSelected());
            }
        });
        return view;
    }

    /** Native sliders keep touch, keyboard and screen-reader color selection available. */
    private final class ColorPicker extends LinearLayout {
        private final SeekBar[] channels = new SeekBar[3];
        private final android.graphics.drawable.GradientDrawable[] tracks = new android.graphics.drawable.GradientDrawable[3];
        private final TextView[] values = new TextView[3];
        private final Consumer<Integer> picked;
        private boolean updating;

        ColorPicker(Consumer<Integer> picked) {
            super(activity);
            this.picked = picked;
            setOrientation(VERTICAL);
            setPadding(dp(18), dp(2), dp(18), dp(6));
            String[] names = {t("红色 R", "Red R"), t("绿色 G", "Green G"), t("蓝色 B", "Blue B")};
            for (int i = 0; i < channels.length; i++) {
                LinearLayout row = new LinearLayout(activity);
                row.setGravity(Gravity.CENTER_VERTICAL);
                addView(row, new LayoutParams(-1, dp(48)));
                TextView name = new TextView(activity);
                name.setText(names[i]);
                name.setTextColor(palette.textSecondary);
                name.setTextSize(13);
                name.setTypeface(Fonts.regular(activity));
                name.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(name, new LayoutParams(dp(58), -2));
                SeekBar channel = new SeekBar(activity);
                channel.setMax(255);
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    channel.setMinHeight(dp(6));
                    channel.setMaxHeight(dp(6));
                }
                channel.setMinimumHeight(dp(48));
                channel.setContentDescription(names[i]);
                channel.setThumbTintList(android.content.res.ColorStateList.valueOf(palette.textPrimary));
                android.graphics.drawable.GradientDrawable track = new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{android.graphics.Color.BLACK, android.graphics.Color.WHITE});
                track.setCornerRadius(dp(3));
                track.setSize(dp(220), dp(6));
                channel.setProgressDrawable(track);
                channel.setProgressTintList(null);
                channel.setProgressBackgroundTintList(null);
                tracks[i] = track;
                row.addView(channel, new LayoutParams(0, dp(48), 1));
                TextView value = new TextView(activity);
                value.setTextColor(palette.textSecondary);
                value.setTextSize(13);
                value.setTypeface(Fonts.regular(activity));
                value.setGravity(Gravity.END);
                value.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(value, new LayoutParams(dp(34), -2));
                channels[i] = channel;
                values[i] = value;
                channel.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        if (!updating && fromUser) ColorPicker.this.picked.accept(currentColor());
                    }
                    @Override public void onStartTrackingTouch(SeekBar seekBar) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    @Override public void onStopTrackingTouch(SeekBar seekBar) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                });
            }
        }

        private int currentColor() {
            return android.graphics.Color.rgb(channels[0].getProgress(), channels[1].getProgress(), channels[2].getProgress());
        }

        void setColor(int color) {
            updating = true;
            try {
                for (int i = 0; i < channels.length; i++) {
                    int shift = (2 - i) * 8;
                    int value = color >> shift & 255;
                    channels[i].setProgress(value);
                    values[i].setText(String.format(Locale.ROOT, "%d", value));
                    int minimum = color & ~(255 << shift);
                    int maximum = minimum | (255 << shift);
                    // Replacing the drawable during a drag resets its bounds to the
                    // full touch-target height. Keep its laid-out track and recolor it.
                    tracks[i].setColors(new int[]{minimum, maximum});
                }
            } finally { updating = false; }
        }
    }

    /** The same radio rows and bottom panel used by the module's quality and refresh controls. */
    private void choose(String title, String[] values, String[] labels, String selected, Consumer<String> pick) {
        LinearLayout content = column();
        heading(content, title);
        LinearLayout list = column();
        for (int i = 0; i < values.length; i++) {
            String value = values[i];
            choice(list, labels[i], value.equals(selected), () -> {
                ui.closeSheet();
                pick.accept(value);
            });
        }
        content.addView(ui.capped(list));
        ui.openSheet(content);
    }

    private void choice(LinearLayout parent, String title, boolean selected, Runnable pick) {
        LinearLayout row = ui.row(parent);
        ui.texts(row, title, null);
        ImageView mark = new ImageView(activity);
        mark.setImageDrawable(ui.radio(selected));
        row.addView(mark, new LayoutParams(dp(22), dp(22)));
        row.setSelected(selected);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.RadioButton");
                ModSettingsActivity.setAccessibilityChecked(info, selected);
            }
        });
        row.setOnClickListener(Safe.click("settings", view -> {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            pick.run();
        }));
    }

    private void edit(AiTranslationSettings.Profile previous) {
        Draft draft = new Draft(previous);
        LinearLayout page = column();
        page.setPadding(0, dp(8), 0, dp(20));
        LinearLayout fields = ui.card(page);
        EditText name = field(fields, t("配置名称", "Configuration name"), draft.name, false, false);
        TextView protocol = navigation(fields, t("接口协议", "Protocol"), () -> { });
        protocol.setText(protocolName(draft.protocol));
        ui.toggle(fields, t("流式传输", "Streaming"),
                t("配合“边接收边显示”，更早看到译文。", "See translations sooner with As text arrives."),
                () -> draft.streamingEnabled, value -> draft.streamingEnabled = value);
        EditText url = field(fields, t("API 地址", "API URL"), draft.url, false, false);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText key = field(fields, "API Key", "", true, false);
        if (previous != null && !previous.apiKey.isEmpty()) {
            key.setHint(t("留空沿用已保存密钥", "Leave blank to keep the saved key"));
            Runnable updateKeyHint = () -> key.setHint(previous.protocol.equals(draft.protocol)
                    && previous.baseUrl.equals(url.getText().toString().trim())
                    ? t("留空沿用已保存密钥", "Leave blank to keep the saved key")
                    : t("请重新填写 API Key", "Re-enter the API key"));
            url.addTextChangedListener(watcher(updateKeyHint));
            protocol.addTextChangedListener(watcher(updateKeyHint));
        }
        TextView model = navigation(fields, t("模型", "Model"), () -> { });
        model.setText(draft.model.isEmpty() ? t("选择", "Select") : draft.model);
        EditText ua = field(fields, "User-Agent", draft.ua, false, false);
        ua.setHint(t("默认", "Default"));
        Runnable sync = () -> {
            draft.name = name.getText().toString().trim();
            draft.url = url.getText().toString().trim();
            draft.key = key.getText().toString().trim();
            draft.ua = ua.getText().toString().trim();
        };
        ((View) protocol.getParent()).setOnClickListener(Safe.click("settings", view ->
                choose(t("接口协议", "Protocol"), PROTOCOLS, PROTOCOL_NAMES, draft.protocol, value -> {
                    sync.run();
                    int before = index(PROTOCOLS, draft.protocol);
                    if (before >= 0 && draft.url.equals(DEFAULT_URLS[before])) url.setText(DEFAULT_URLS[index(PROTOCOLS, value)]);
                    draft.protocol = value;
                    protocol.setText(protocolName(value));
                })));
        ((View) model.getParent()).setOnClickListener(Safe.click("settings", view -> {
            sync.run();
            models(draft, value -> {
                draft.model = value;
                model.setText(value);
            });
        }));

        ui.header(page, t("思考设置", "Thinking"));
        LinearLayout thinking = ui.card(page);
        LinearLayout options = column();
        ui.toggle(thinking, t("思考模式", "Thinking mode"), null,
                () -> draft.thinkingEnabled, value -> {
                    draft.thinkingEnabled = value;
                    options.setVisibility(value ? VISIBLE : GONE);
                });
        thinking.addView(options, new LayoutParams(-1, -2));
        options.setVisibility(draft.thinkingEnabled ? VISIBLE : GONE);
        TextView effort = navigation(options, t("思考强度", "Thinking effort"), () -> { });
        effort.setText(effortLabel(draft));
        ((View) effort.getParent()).setOnClickListener(Safe.click("settings", view ->
                choose(t("思考强度", "Thinking effort"), EFFORTS, effortNames(), draft.effort, value -> {
                    if ("custom".equals(value)) input(t("自定义思考强度", "Custom thinking effort"), draft.custom,
                            InputType.TYPE_CLASS_TEXT, text -> {
                                if (!text.matches("[A-Za-z0-9._-]{1,64}")) return t("请输入 1–64 个字母、数字或 . _ -", "Use 1–64 letters, digits or . _ -");
                                draft.custom = text;
                                draft.effort = "custom";
                                effort.setText(effortLabel(draft));
                                return null;
                            });
                    else {
                        draft.effort = value;
                        effort.setText(effortLabel(draft));
                    }
                })));
        TextView format = navigation(thinking, t("思考参数格式", "Thinking parameter format"), () -> { });
        format.setText(formatName(draft.format));
        LinearLayout jsonFields = column();
        EditText onJson = field(jsonFields, t("启用参数 JSON", "Enabled parameters JSON"), draft.enabledJson, false, true);
        EditText offJson = field(jsonFields, t("关闭参数 JSON", "Disabled parameters JSON"), draft.disabledJson, false, true);
        thinking.addView(jsonFields);
        jsonFields.setVisibility("custom_json".equals(draft.format) ? VISIBLE : GONE);
        ((View) format.getParent()).setOnClickListener(Safe.click("settings", view ->
                choose(t("思考参数格式", "Thinking parameter format"), FORMATS, formatNames(), draft.format, value -> {
                    draft.format = value;
                    format.setText(formatName(value));
                    jsonFields.setVisibility("custom_json".equals(value) ? VISIBLE : GONE);
                })));
        button(page, t("保存", "Save"), () -> {
            sync.run();
            String enabledJson = onJson.getText().toString().trim();
            String disabledJson = offJson.getText().toString().trim();
            if (!jsonObject(enabledJson) || !jsonObject(disabledJson)) {
                draft.format = "custom_json";
                format.setText(formatName(draft.format));
                jsonFields.setVisibility(VISIBLE);
                EditText invalid = !jsonObject(enabledJson) ? onJson : offJson;
                invalid.setError(t("请输入 JSON 对象", "Enter a JSON object"));
                invalid.requestFocus();
                return;
            }
            draft.enabledJson = enabledJson.isEmpty() ? "{}" : enabledJson;
            draft.disabledJson = disabledJson.isEmpty() ? "{}" : disabledJson;
            if (draft.name.isEmpty()) { name.setError(t("请输入名称", "Enter a name")); return; }
            if (draft.model.isEmpty()) { toast(t("请选择或输入模型", "Select or enter a model")); return; }
            if (draft.ua.length() > 256 || draft.ua.chars().anyMatch(Character::isISOControl)) {
                ua.setError(t("User-Agent 最多 256 个字符，不能含控制字符", "Use at most 256 characters without control characters"));
                return;
            }
            try { AiTranslationClient.endpoint(draft.profile()); }
            catch (IllegalArgumentException error) { url.setError(t("请输入有效的 HTTP(S) 地址", "Enter a valid HTTP(S) URL")); return; }
            if (!isOpenAi(draft.protocol) && draft.apiKey().isEmpty()) { key.setError(t("请输入 API Key", "Enter an API key")); return; }
            if (save(() -> AiTranslationSettings.save(draft.profile()))) ui.closePage();
        });
        ui.openPage(previous == null ? t("添加模型配置", "Add configuration") : t("编辑模型配置", "Edit configuration"), page);
    }

    private void models(Draft draft, Consumer<String> select) {
        LinearLayout content = column();
        heading(content, t("选择模型", "Select a model"));
        EditText search = ui.searchBox(content);
        search.setHint(t("搜索模型", "Search models"));
        LinearLayout list = column();
        TextView status = note(list, t("正在获取模型…", "Fetching models…"));
        content.addView(ui.capped(list));
        navigation(content, t("自定义模型 ID", "Custom model ID"), () -> input(t("自定义模型 ID", "Custom model ID"),
                draft.model, InputType.TYPE_CLASS_TEXT, text -> {
                    if (text.isEmpty() || text.length() > 256) return t("请输入模型 ID（最多 256 个字符）", "Enter a model ID (up to 256 characters)");
                    select.accept(text);
                    return null;
                }));
        navigation(content, t("重新获取", "Refresh"), () -> models(draft, select));
        ui.openSheet(content);
        AiTranslationSettings.Profile snapshot = draft.profile();
        new Thread(() -> {
            List<String> result;
            Throwable failure = null;
            try { result = AiTranslationClient.fetchModels(snapshot); }
            catch (Exception error) { result = java.util.Collections.emptyList(); failure = error; }
            List<String> models = result;
            Throwable error = failure;
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || !content.isAttachedToWindow()) return;
                if (error != null) { status.setText(requestError(error, true)); return; }
                if (models.isEmpty()) { status.setText(t("接口没有返回模型", "No models returned")); return; }
                list.removeAllViews();
                List<View> rows = new ArrayList<>();
                for (String id : models) {
                    choice(list, id, id.equals(draft.model), () -> {
                        ui.closeSheet();
                        select.accept(id);
                    });
                    rows.add(list.getChildAt(list.getChildCount() - 1));
                }
                TextView empty = note(list, t("没有匹配的模型", "No matching models"));
                Runnable filter = () -> {
                    String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
                    int shown = 0;
                    for (int i = 0; i < rows.size(); i++) {
                        boolean matches = models.get(i).toLowerCase(Locale.ROOT).contains(query);
                        rows.get(i).setVisibility(matches ? VISIBLE : GONE);
                        if (matches) shown++;
                    }
                    empty.setVisibility(shown == 0 ? VISIBLE : GONE);
                };
                search.addTextChangedListener(watcher(filter));
                filter.run();
            });
        }, "tlt-ai-models").start();
    }

    private void profileMenu(AiTranslationSettings.Profile profile) {
        LinearLayout content = column();
        heading(content, profile.name);
        action(content, t("用于接收翻译", "Use for incoming translation"), () -> save(() -> AiTranslationSettings.select(profile.id, false)));
        action(content, t("用于输入框翻译", "Use for composer translation"), () -> save(() -> AiTranslationSettings.select(profile.id, true)));
        action(content, t("编辑", "Edit"), () -> edit(profile));
        action(content, t("测试翻译", "Test translation"), () -> test(profile));
        action(content, t("删除", "Delete"), () -> {
            LinearLayout confirm = column();
            heading(confirm, t("删除配置？", "Delete configuration?"));
            note(confirm, profile.name);
            button(confirm, t("删除", "Delete"), () -> {
                if (save(() -> AiTranslationSettings.delete(profile.id))) ui.closeSheet();
            });
            ui.openSheet(confirm);
        });
        ui.openSheet(content);
    }

    private void test(AiTranslationSettings.Profile profile) {
        LinearLayout content = column();
        heading(content, t("测试翻译", "Test translation"));
        TextView result = note(content, t("正在请求翻译…", "Requesting a translation…"));
        result.setTextIsSelectable(true);
        ui.openSheet(content);
        TranslationDispatcher.Cancelable task = LiveTranslation.translateTest(profile,
                "Hello, welcome to the live room.", AiTranslationSettings.receiveLanguage(), (value, error) ->
                        activity.runOnUiThread(() -> {
                            if (!activity.isDestroyed() && content.isAttachedToWindow()) result.setText(error == null ? value : requestError(error, false));
                        }));
        content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }
            @Override public void onViewDetachedFromWindow(View view) { task.cancel(); }
        });
    }

    /** Additional maintenance and project information kept separate from live controls. */
    private void editMorePage() {
        LinearLayout page = column();
        page.setPadding(0, dp(8), 0, dp(20));
        ui.header(page, t("关于", "About"));
        LinearLayout about = ui.card(page);
        ui.navigation(about, t("版本", "Version"),
                "v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", null);
        navigation(about, t("项目 GitHub", "Project GitHub"), this::openGitHub);

        ui.header(page, t("设置备份", "Settings backup"));
        LinearLayout backup = ui.card(page);
        navigation(backup, t("导出设置", "Export settings"), this::confirmExport);
        navigation(backup, t("导入设置", "Import settings"), this::confirmImport);

        ui.header(page, t("重置", "Reset"));
        LinearLayout danger = ui.card(page);
        navigation(danger, t("重置所有设置", "Reset all settings"), this::confirmReset);
        ui.openPage(t("更多", "More"), page);
    }

    private void confirmExport() {
        LinearLayout content = column();
        heading(content, t("导出设置", "Export settings"));
        note(content, t("导出文件包含明文 API Key，请勿分享。", "The export contains API keys in plain text. Do not share it."));
        button(content, t("导出", "Export"), () -> {
            ui.closeSheet();
            activity.exportTranslationSettings();
        });
        navigation(content, t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    private void confirmImport() {
        LinearLayout content = column();
        heading(content, t("导入设置", "Import settings"));
        note(content, t("将覆盖全部设置及 API Key。", "This replaces all settings and API keys."));
        button(content, t("选择 JSON 文件", "Choose JSON file"), () -> {
            ui.closeSheet();
            activity.importTranslationSettings();
        });
        navigation(content, t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    private void confirmReset() {
        LinearLayout content = column();
        heading(content, t("重置所有设置？", "Reset all settings?"));
        note(content, t("删除全部配置和 API Key，无法撤销。", "Delete all configurations and API keys. This cannot be undone."));
        button(content, t("重置全部设置", "Reset all settings"), () -> {
            if (activity.isSettingsTransferBusy()) {
                toast(t("正在导入或导出，请稍候", "Import or export is in progress. Please wait."));
                return;
            }
            if (save(AiTranslationSettings::reset)) {
                ui.closeSheet();
                toast(t("已重置所有设置", "All settings reset"));
            }
        });
        navigation(content, t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    private void openGitHub() {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/Ssrtvb/TikTokLiveTranslate")));
        } catch (ActivityNotFoundException error) {
            toast(t("没有可打开链接的应用", "No app can open this link"));
        }
    }

    private void input(String title, String value, int type, Function<String, String> save) {
        LinearLayout content = column();
        heading(content, title);
        EditText input = field(content, null, value, false, false);
        input.setInputType(type | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        button(content, t("保存", "Save"), () -> {
            String error = save.apply(input.getText().toString().trim());
            if (error == null) ui.closeSheet();
            else input.setError(error);
        });
        ui.openSheet(content);
    }

    private EditText field(LinearLayout parent, String title, String value, boolean password, boolean multiline) {
        LinearLayout row = ui.row(parent);
        row.setOrientation(VERTICAL);
        row.setGravity(Gravity.START);
        row.setClickable(false);
        row.setFocusable(false);
        row.setBackground(null);
        if (title != null) {
            TextView label = new TextView(activity);
            label.setText(title);
            label.setTextSize(13.5f);
            label.setTextColor(palette.textSecondary);
            label.setTypeface(Fonts.regular(activity));
            row.addView(label);
        }
        EditText field = new EditText(activity);
        field.setBackground(null);
        field.setPadding(0, dp(6), 0, dp(6));
        field.setTextSize(16);
        field.setTextColor(palette.textPrimary);
        field.setHintTextColor(palette.textTertiary);
        field.setTypeface(Fonts.regular(activity));
        field.setInputType(InputType.TYPE_CLASS_TEXT | (password ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setSingleLine(!multiline);
        if (multiline) { field.setMinLines(2); field.setMaxLines(6); }
        field.setText(value);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(multiline ? 8192 : password ? 8192 : 2048)});
        if (password) field.setSaveEnabled(false);
        row.addView(field, new LayoutParams(-1, -2));
        return field;
    }

    private void heading(LinearLayout parent, String title) { ui.sheetHeader(parent, title, ""); }

    private TextView note(LinearLayout parent, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(palette.textSecondary);
        view.setTextSize(13.5f);
        view.setTypeface(Fonts.regular(activity));
        view.setPadding(dp(18), dp(8), dp(18), dp(12));
        parent.addView(view, new LayoutParams(-1, -2));
        return view;
    }

    private void button(LinearLayout parent, String text, Runnable action) {
        TextView button = new TextView(activity);
        button.setText(text);
        button.setTextColor(palette.background);
        button.setTextSize(16);
        button.setTypeface(Fonts.semibold(activity));
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, dp(13), 0, dp(13));
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(palette.textPrimary);
        shape.setCornerRadius(dp(14));
        button.setBackground(shape);
        button.setOnClickListener(Safe.click("settings", view -> action.run()));
        LayoutParams params = new LayoutParams(-1, -2);
        params.setMargins(dp(16), dp(12), dp(16), 0);
        parent.addView(button, params);
    }

    private void action(LinearLayout parent, String label, Runnable action) {
        navigation(parent, label, () -> {
            ui.closeSheet();
            action.run();
        });
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(VERTICAL);
        return view;
    }

    private boolean save(Runnable action) {
        try { action.run(); return true; }
        catch (RuntimeException error) {
            toast(t("无法保存设置，请检查配置", "Could not save settings. Check the configuration"));
            return false;
        } finally {
            // Consume the listener's queued refresh, including failed or unchanged saves.
            removeCallbacks(refreshTask);
            if (isAttachedToWindow()) refresh();
        }
    }

    private void toast(String value) { Toast.makeText(activity, value, Toast.LENGTH_LONG).show(); }

    private String requestError(Throwable error, boolean models) {
        if (error instanceof AiTranslationClient.TranslationException) {
            AiTranslationClient.TranslationException failure = (AiTranslationClient.TranslationException) error;
            int status = failure.status;
            if (failure.hint == AiTranslationClient.ServiceHint.USE_RESPONSES) {
                return t("服务不支持 Chat Completions（HTTP 400）。请改用 OpenAI Responses，并检查地址、重新填写 API Key。",
                        "The service does not support Chat Completions (HTTP 400). Use OpenAI Responses, check the URL and re-enter the API key.");
            }
            if (status == 401 || status == 403) return t("鉴权失败，请检查 API Key", "Authentication failed. Check the API key");
            if (status == 429) return t("服务限流或额度不足，请稍后重试", "Rate limit or quota reached. Try again later");
            if (status > 0) return t("请求失败，HTTP 状态：", "Request failed. HTTP status: ") + status;
        }
        if (error instanceof java.net.SocketTimeoutException) return models
                ? t("请求超时，请重试", "Request timed out. Try again")
                : t("翻译超时，可延长超时或换用更快的模型。", "Translation timed out. Increase the timeout or choose a faster model.");
        return models ? t("无法获取模型，请检查地址、密钥和网络，也可自定义模型 ID", "Could not fetch models. Check the URL, key and connection, or enter a custom ID")
                : t("无法翻译，请检查模型配置和网络", "Could not translate. Check the configuration and connection");
    }

    private String[] effortNames() { return new String[]{t("自动", "Auto"), t("低", "Low"), t("中", "Medium"), t("高", "High"), t("超高", "XHigh"), t("极高", "Max"), t("自定义", "Custom")}; }
    private String[] formatNames() { String[] names = FORMAT_NAMES.clone(); names[0] = t("自动", "Auto"); names[names.length - 1] = t("自定义 JSON", "Custom JSON"); return names; }
    private String effortLabel(Draft draft) { return "custom".equals(draft.effort) ? draft.custom : label(EFFORTS, effortNames(), draft.effort); }
    private String formatName(String value) { return label(FORMATS, formatNames(), value); }
    private String protocolName(String value) { return label(PROTOCOLS, PROTOCOL_NAMES, value); }
    private String languageLabel(String value) {
        if ("zh-Hans".equals(value)) return t("简体中文", "Chinese (Simplified)");
        if ("zh-Hant".equals(value)) return t("繁体中文", "Chinese (Traditional)");
        return label(LANGUAGE_CODES, LANGUAGE_NAMES, value);
    }
    private static String label(String[] values, String[] labels, String value) { int index = index(values, value); return index < 0 ? value : labels[index]; }
    private static int index(String[] values, String value) { for (int i = 0; i < values.length; i++) if (values[i].equals(value)) return i; return -1; }
    private static boolean isOpenAi(String protocol) { return "openai".equals(protocol) || "openai_responses".equals(protocol); }
    private static boolean jsonObject(String value) { try { new JSONObject(value.isEmpty() ? "{}" : value); return true; } catch (org.json.JSONException error) { return false; } }
    private static TextWatcher watcher(Runnable action) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { action.run(); }
        };
    }
    private String t(String zh, String en) { return chinese ? zh : en; }
    private int dp(float value) { return activity.dp(value); }

    private static final class Draft {
        final AiTranslationSettings.Profile previous;
        final String id;
        String name, protocol, url, model, key = "", ua, effort, custom, format, enabledJson, disabledJson;
        boolean thinkingEnabled, streamingEnabled;

        Draft(AiTranslationSettings.Profile value) {
            previous = value;
            id = value == null ? UUID.randomUUID().toString() : value.id;
            name = value == null ? "" : value.name;
            protocol = value == null ? "openai" : value.protocol;
            url = value == null ? DEFAULT_URLS[0] : value.baseUrl;
            model = value == null ? "" : value.model;
            ua = value == null ? "" : value.userAgent;
            effort = value == null ? "auto" : value.thinking;
            custom = value == null ? "" : value.customThinking;
            format = value == null ? "auto" : value.thinkingFormat;
            enabledJson = value == null ? "{}" : value.thinkingEnabledJson;
            disabledJson = value == null ? "{}" : value.thinkingDisabledJson;
            thinkingEnabled = value != null && value.thinkingEnabled;
            streamingEnabled = value != null && value.streamingEnabled;
        }

        String apiKey() {
            return key.isEmpty() && previous != null && protocol.equals(previous.protocol) && url.equals(previous.baseUrl)
                    ? previous.apiKey : key;
        }

        AiTranslationSettings.Profile profile() {
            return new AiTranslationSettings.Profile(id, name, protocol, url, model, apiKey(), effort, ua,
                    thinkingEnabled, custom, format, enabledJson, disabledJson, streamingEnabled);
        }
    }
}
