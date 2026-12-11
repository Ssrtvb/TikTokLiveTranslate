package com.huayu.tiktoklivetranslate;

import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** Translation controls share the host's rows, typography, navigation and bottom sheets. */
@android.annotation.SuppressLint("ViewConstructor")
final class LiveTranslationSettingsPage extends LinearLayout {
    private static final String[] LANGUAGE_CODES = {"zh-Hans", "zh-Hant", "en", "ja", "ko", "es", "fr", "de", "pt", "ru", "ar"};
    private static final String[] LANGUAGE_NAMES = {"简体中文", "繁体中文", "English", "日本語", "한국어", "Español", "Français", "Deutsch", "Português", "Русский", "العربية"};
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
    private final Toggle send;
    private final TextView receiveLanguage;
    private final TextView excludedReceiveLanguages;
    private final TextView sendLanguage;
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
        LinearLayout behavior = ui.card(this);
        receive = ui.toggle(behavior, t("自动翻译收到的评论", "Translate incoming comments"),
                t("在直播原评论下方显示译文。需要翻译的文字会发送到所选服务。", "Show translations below the original comments. Text to translate is sent to the selected service."),
                AiTranslationSettings::receiveEnabled, value -> save(() -> AiTranslationSettings.setReceiveEnabled(value)));
        receiveLanguage = navigation(behavior, t("接收目标语言", "Incoming language"), () -> chooseLanguage(false));
        excludedReceiveLanguages = navigation(behavior, t("不翻译语言", "Languages to skip"), this::chooseExcludedLanguages);
        send = ui.toggle(behavior, t("发送评论翻译按钮", "Translate outgoing comments"),
                t("翻译后回填输入框，可编辑、恢复原文并手动发送。", "Fill the composer with the translation, then edit, restore the original or send it yourself."),
                AiTranslationSettings::sendEnabled, value -> save(() -> AiTranslationSettings.setSendEnabled(value)));
        sendLanguage = navigation(behavior, t("发送目标语言", "Outgoing language"), () -> chooseLanguage(true));
        concurrency = navigation(behavior, t("翻译并发数", "Translation concurrency"), this::chooseConcurrency);
        promptTemplate = navigation(behavior, t("翻译提示词", "Translation prompt"), this::editPrompt);
        timeout = navigation(behavior, t("翻译超时时间", "Translation timeout"), this::chooseTimeout);
        translationColor = navigation(behavior, t("译文颜色", "Translation color"), this::editTranslationColor);
        ui.header(this, t("模型配置", "Model configurations"));
        profiles = ui.card(this);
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
        send.setChecked(AiTranslationSettings.sendEnabled(), false);
        receiveLanguage.setText(languageLabel(AiTranslationSettings.receiveLanguage()));
        excludedReceiveLanguages.setText(excludedLanguagesLabel());
        sendLanguage.setText(languageLabel(AiTranslationSettings.sendLanguage()));
        concurrency.setText(Integer.toString(AiTranslationSettings.concurrency()));
        promptTemplate.setText(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE.equals(AiTranslationSettings.promptTemplate())
                ? t("默认", "Default") : t("自定义", "Custom"));
        timeout.setText(timeoutLabel(AiTranslationSettings.timeoutSeconds()));
        translationColor.setText(AiTranslationSettings.translationColor().isEmpty()
                ? t("默认", "Default") : AiTranslationSettings.translationColor());
        profiles.removeAllViews();
        AiTranslationSettings.Profile selected = AiTranslationSettings.active();
        for (AiTranslationSettings.Profile profile : AiTranslationSettings.profiles()) {
            TextView value = navigation(profiles, profile.name, () -> profileMenu(profile));
            value.setText(selected != null && selected.id.equals(profile.id) ? t("当前", "Selected") : "");
        }
        navigation(profiles, t("添加模型配置", "Add configuration"), () -> edit(null));
    }

    private TextView navigation(LinearLayout parent, String title, Runnable action) {
        return ui.navigation(parent, title, null, view -> action.run());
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
        String selection = values.isEmpty() ? t("无", "None") : values.size() == 1
                ? excludedLanguageLabel(values.get(0)) : t("已选 ", "Selected: ") + values.size();
        return AiTranslationSettings.excludedReceiveLanguagesDefault() ? t("默认：", "Default: ") + selection : selection;
    }

    private String excludedLanguageLabel(String code) {
        switch (code) {
            case "th": return "ไทย";
            case "el": return "Ελληνικά";
            case "he": return "עברית";
            default: return languageLabel(code);
        }
    }

    private void chooseExcludedLanguages() {
        LinearLayout content = column();
        heading(content, t("不翻译语言", "Languages to skip"));
        note(content, t("仅跳过收到的评论，不影响手动翻译输入框。默认跟随接收目标语言，可多选或清空。简体和繁体独立选择；“你好”等共用字在任一中文被选中时跳过。混合语言、简繁混用或无法确定的评论仍会翻译。",
                "Skip incoming comments only; manual composer translation stays available. The default follows the incoming language. Select several or clear all. Simplified and Traditional Chinese are separate; shared characters such as 你好 are skipped when either is selected. Mixed languages, mixed Chinese scripts and uncertain comments are still translated."));
        Set<String> selected = new LinkedHashSet<>(AiTranslationSettings.excludedReceiveLanguages());
        LinearLayout list = column();
        navigation(list, t("恢复默认（跟随接收目标语言）", "Use default (follow incoming language)"), () -> {
            if (save(() -> AiTranslationSettings.setExcludedReceiveLanguages(null))) ui.closeSheet();
        });
        navigation(list, t("清空（所有语言均可翻译）", "Clear (allow every language)"), () -> {
            if (save(() -> AiTranslationSettings.setExcludedReceiveLanguages(java.util.Collections.emptyList()))) ui.closeSheet();
        });
        for (String code : LiveTranslationLanguagePolicy.supportedCodes()) {
            ui.toggle(list, excludedLanguageLabel(code), null, () -> selected.contains(code), value -> {
                if (value) selected.add(code);
                else selected.remove(code);
            });
        }
        content.addView(ui.capped(list));
        button(content, t("保存", "Save"), () -> {
            if (save(() -> AiTranslationSettings.setExcludedReceiveLanguages(new ArrayList<>(selected)))) ui.closeSheet();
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
        choose(t("翻译超时时间", "Translation timeout"), values, labels,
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
        note(page, t("接收、发送和测试翻译共用此提示词。{targetLanguage} 会替换为本次目标语言；即使省略，仍会按设置的目标语言翻译。用户名保护和仅输出译文的规则始终保留。",
                "Incoming, outgoing and test translations share this prompt. {targetLanguage} is replaced with the target language; the selected target still applies if you omit it. Username protection and translation-only output rules always remain active."));
        LinearLayout fields = ui.card(page);
        EditText prompt = field(fields, t("提示词内容", "Prompt text"), AiTranslationSettings.promptTemplate(), false, true);
        prompt.setMinLines(8);
        prompt.setMaxLines(18);
        prompt.setGravity(Gravity.TOP | Gravity.START);
        prompt.setFilters(new InputFilter[]{new InputFilter.LengthFilter(AiTranslationSettings.MAX_PROMPT_LENGTH)});
        navigation(fields, t("恢复默认提示词", "Restore default prompt"), () -> {
            prompt.setText(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE);
            prompt.setError(null);
        });
        note(page, t("修改和恢复默认后，点击保存生效。留空将使用默认提示词。返回会放弃本次修改。",
                "Save to apply edits or restore the default. A blank prompt uses the default. Going back discards unsaved edits."));
        button(page, t("保存", "Save"), () -> {
            if (save(() -> AiTranslationSettings.setPromptTemplate(prompt.getText().toString()))) ui.closePage();
        });
        ui.openPage(t("翻译提示词", "Translation prompt"), page);
    }

    private void editTranslationColor() {
        LinearLayout page = column();
        page.setPadding(0, dp(8), 0, dp(20));
        note(page, t("仅修改收到评论下方的译文颜色，不改变昵称、原评论和输入框文字。",
                "Change translations below incoming comments. Nicknames, original comments and composer text keep their own colors."));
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
        note(page, t("使用 #RRGGBB 格式，例如 #BDE6FF；留空使用默认浅蓝色。选择下方颜色或输入色值可即时预览，点击保存后生效。",
                "Use #RRGGBB, for example #BDE6FF. Leave blank for the default light blue. Pick a color or enter a value to preview it, then save to apply."));
        LinearLayout choices = ui.card(page);
        String[] colors = {"", "#BDE6FF", "#76E4BC", "#FFD166", "#FF9FC9", "#FFFFFF"};
        String[] names = {t("默认（浅蓝）", "Default (light blue)"), t("浅蓝", "Light blue"), t("薄荷绿", "Mint green"),
                t("暖黄", "Warm yellow"), t("粉色", "Pink"), t("白色", "White")};
        Runnable refreshPreview = () -> {
            String normalized;
            try { normalized = TranslationAppearance.normalizeColor(hex.getText().toString()); }
            catch (IllegalArgumentException error) { return; }
            hex.setError(null);
            preview.setTextColor(TranslationAppearance.resolveColor(normalized));
            choices.removeAllViews();
            for (int i = 0; i < colors.length; i++) {
                String color = colors[i];
                choice(choices, names[i], normalized.equals(color), () -> hex.setText(color));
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
                info.setCheckable(true);
                info.setChecked(selected);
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
        EditText url = field(fields, t("API 地址", "API URL"), draft.url, false, false);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText key = field(fields, "API Key", "", true, false);
        if (previous != null && !previous.apiKey.isEmpty()) key.setHint(t("留空保留已保存的密钥", "Leave blank to keep the saved key"));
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
        action(content, t("设为当前配置", "Use this configuration"), () -> save(() -> AiTranslationSettings.select(profile.id)));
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

    private void input(String title, String value, int type, java.util.function.Function<String, String> save) {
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
                return t("该服务已停用 Chat Completions（HTTP 400）。请编辑配置，将「接口协议」改为 OpenAI Responses，并重新填写 API Key。仅修改「思考参数格式」不会切换接口。",
                        "This service has disabled Chat Completions (HTTP 400). Edit the configuration, set Protocol to OpenAI Responses and re-enter the API key. Changing only the thinking parameter format does not switch the endpoint.");
            }
            if (status == 401 || status == 403) return t("鉴权失败，请检查 API Key", "Authentication failed. Check the API key");
            if (status == 429) return t("服务限流或额度不足，请稍后重试", "Rate limit or quota reached. Try again later");
            if (status > 0) return t("请求失败，HTTP 状态：", "Request failed. HTTP status: ") + status;
        }
        if (error instanceof java.net.SocketTimeoutException) return models
                ? t("请求超时，请重试", "Request timed out. Try again")
                : t("翻译请求超时，可在设置中延长超时时间，或降低思考强度、选择更快的模型", "Translation timed out. Increase the timeout in settings, lower thinking effort or choose a faster model");
        return models ? t("无法获取模型，请检查地址、密钥和网络，也可自定义模型 ID", "Could not fetch models. Check the URL, key and connection, or enter a custom ID")
                : t("无法翻译，请检查模型配置和网络", "Could not translate. Check the configuration and connection");
    }

    private String[] effortNames() { return new String[]{t("自动", "Auto"), t("低", "Low"), t("中", "Medium"), t("高", "High"), "XHigh", "Max", t("自定义", "Custom")}; }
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
        boolean thinkingEnabled;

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
        }

        String apiKey() {
            return key.isEmpty() && previous != null && protocol.equals(previous.protocol) && url.equals(previous.baseUrl)
                    ? previous.apiKey : key;
        }

        AiTranslationSettings.Profile profile() {
            return new AiTranslationSettings.Profile(id, name, protocol, url, model, apiKey(), effort, ua,
                    thinkingEnabled, custom, format, enabledJson, disabledJson);
        }
    }
}
