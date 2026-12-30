package com.ssrtvb.tiktoklivetranslate.settings;

import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.ModSettingsActivity;
import com.ssrtvb.tiktoklivetranslate.caption.LiveSpeechClient;
import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.DetailPage;
import com.ssrtvb.tiktoklivetranslate.translation.AiTranslationClient;
import com.ssrtvb.tiktoklivetranslate.translation.TranslationDispatcher;
import com.ssrtvb.tiktoklivetranslate.util.Safe;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

import static com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.index;
import static com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.watcher;

/** Translation and speech profiles, configuration editor, model catalog and service tests. */
final class TranslationModelPages {
    private static final String[] PROTOCOLS = {"openai", "openai_responses", "claude", "gemini"};
    private static final String[] PROTOCOL_NAMES = {"OpenAI Chat Completions", "OpenAI Responses", "Claude (Anthropic)", "Gemini (Google)"};
    private static final String[] DEFAULT_URLS = {"https://api.openai.com/v1", "https://api.openai.com/v1", "https://api.anthropic.com/v1", "https://generativelanguage.googleapis.com/v1beta"};
    private static final String[] EFFORTS = {"auto", "low", "medium", "high", "xhigh", "max", "custom"};
    private static final String[] FORMATS = {"auto", "openai_chat_completions", "openai_responses", "deepseek", "anthropic", "dashscope", "custom_json"};
    private static final String[] FORMAT_NAMES = {"Auto", "OpenAI Chat Completions", "OpenAI Responses", "DeepSeek", "Anthropic", "DashScope", "JSON"};

    private final LiveTranslationSettingsPage host;
    private final ModSettingsActivity.TranslationUi ui;
    private final FallbackModelRow fallback;

    TranslationModelPages(LiveTranslationSettingsPage host) {
        this.host = host;
        ui = host.ui;
        fallback = new FallbackModelRow(host);
    }

    void editModels(boolean speech) {
        DetailPage page = new DetailPage(host);
        page.setPadding(0, host.dp(8), 0, 0);
        LinearLayout list = ui.card(page);
        page.updates.add(() -> {
            list.removeAllViews();
            for (AiTranslationSettings.Profile profile : speech ? AiTranslationSettings.speechProfiles() : AiTranslationSettings.profiles()) {
                List<String> uses = new ArrayList<>();
                if (speech) {
                    if (selected(profile, AiTranslationSettings.activeSpeech())) uses.add(host.t("语音识别", "Transcription"));
                } else {
                    if (selected(profile, AiTranslationSettings.active(false))) uses.add(host.t("评论翻译", "Comments"));
                    if (selected(profile, AiTranslationSettings.active(true))) uses.add(host.t("输入框翻译", "Composer"));
                    if (AiTranslationSettings.translateCaptions() && selected(profile, AiTranslationSettings.activeCaption()))
                        uses.add(host.t("字幕翻译", "Captions"));
                }
                if (selected(profile, AiTranslationSettings.fallback(speech))) uses.add(host.t("备用", "Fallback"));
                ui.modelRow(list, profile.name, uses.isEmpty() ? host.t("未使用", "Unused") : String.join(" · ", uses),
                        () -> profileMenu(profile, speech));
            }
            host.navigation(list, host.t("添加模型配置", "Add configuration"), () -> edit(null, speech));
        });
        ui.openPage(speech ? host.t("语音识别模型", "Speech models") : host.t("翻译模型", "Translation models"), page);
    }

    private static boolean selected(AiTranslationSettings.Profile profile, AiTranslationSettings.Profile active) {
        return active != null && active.id.equals(profile.id);
    }

    void addTranslationModels(DetailPage page, LinearLayout fields, boolean outgoing) {
        String title = host.t("翻译模型", "Translation model");
        page.option(fields, title, () -> chooseTranslationProfile(title, outgoing), () -> {
            AiTranslationSettings.Profile profile = AiTranslationSettings.active(outgoing);
            return profile == null ? host.t("未选择", "Not selected") : profile.name;
        });
        fallback.addTo(page, fields, false);
    }

    private void chooseTranslationProfile(String title, boolean outgoing) {
        List<AiTranslationSettings.Profile> available = AiTranslationSettings.profiles();
        if (available.isEmpty()) { edit(null, false); return; }
        AiTranslationSettings.Profile current = AiTranslationSettings.active(outgoing);
        chooseProfile(title, available, current == null ? "" : current.id, null,
                id -> AiTranslationSettings.select(id, outgoing));
    }

    void addCaptionModels(DetailPage page) {
        ui.header(page, host.t("模型选择", "Model selection"));
        LinearLayout models = ui.card(page);
        String speechTitle = host.t("语音识别模型", "Speech model");
        TextView speechModel = host.navigation(models, speechTitle, () -> {
            AiTranslationSettings.Profile current = AiTranslationSettings.activeSpeech();
            if (current == null) edit(null, true);
            else chooseProfile(speechTitle, AiTranslationSettings.speechProfiles(), current.id, null, AiTranslationSettings::selectSpeech);
        });
        fallback.addTo(page, models, true);
        String follow = host.t("跟随评论翻译", "Use comment model");
        String title = host.t("字幕翻译模型", "Caption translation model");
        TextView translationModel = host.navigation(models, title, () -> {
            List<AiTranslationSettings.Profile> available = AiTranslationSettings.profiles();
            if (available.isEmpty()) edit(null, false);
            else chooseProfile(title, available, AiTranslationSettings.captionSelection(), follow, AiTranslationSettings::selectCaption);
        });
        TextView translationFallback = fallback.addTo(page, models, false);
        page.updates.add(() -> {
            AiTranslationSettings.Profile speech = AiTranslationSettings.activeSpeech();
            speechModel.setText(speech == null ? host.t("未选择", "Not selected") : speech.name);
            int visibility = AiTranslationSettings.translateCaptions() ? View.VISIBLE : View.GONE;
            ((View) translationModel.getParent()).setVisibility(visibility);
            ((View) translationFallback.getParent()).setVisibility(visibility);
            AiTranslationSettings.Profile caption = AiTranslationSettings.activeCaption();
            translationModel.setText(caption == null || AiTranslationSettings.captionSelection().isEmpty() ? follow : caption.name);
        });
    }

    void chooseProfile(String title, List<AiTranslationSettings.Profile> available, String current,
                       String defaultLabel, Consumer<String> select) {
        int start = defaultLabel == null ? 0 : 1;
        String[] ids = new String[available.size() + start];
        String[] names = new String[ids.length];
        if (start == 1) {
            ids[0] = "";
            names[0] = defaultLabel;
        }
        for (int i = 0; i < available.size(); i++) {
            ids[i + start] = available.get(i).id;
            names[i + start] = available.get(i).name;
        }
        host.choose(title, ids, names, current, id -> host.save(() -> select.accept(id)));
    }

    private void profileMenu(AiTranslationSettings.Profile profile, boolean speech) {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, profile.name);
        if (speech) {
            action(content, host.t("用于语音识别", "Use for transcription"), () -> host.save(() -> AiTranslationSettings.selectSpeech(profile.id)));
        } else {
            action(content, host.t("用于评论翻译", "Use for comments"), () -> host.save(() -> AiTranslationSettings.select(profile.id, false)));
            action(content, host.t("用于输入框翻译", "Use for composer translation"), () -> host.save(() -> AiTranslationSettings.select(profile.id, true)));
            action(content, host.t("用于字幕翻译", "Use for captions"), () -> host.save(() -> AiTranslationSettings.selectCaption(profile.id)));
        }
        action(content, host.t("编辑", "Edit"), () -> edit(profile, speech));
        String testTitle = speech ? host.t("测试语音识别", "Test speech recognition") : host.t("测试翻译", "Test translation");
        action(content, testTitle, () -> test(profile, speech, testTitle));
        action(content, host.t("删除", "Delete"), () -> {
            LinearLayout confirm = ui.sheetColumn();
            ui.heading(confirm, host.t("删除配置？", "Delete configuration?"));
            host.note(confirm, profile.name);
            ui.button(confirm, host.t("删除", "Delete"), () -> {
                if (host.save(() -> {
                    if (speech) AiTranslationSettings.deleteSpeech(profile.id);
                    else AiTranslationSettings.delete(profile.id);
                })) ui.closeSheet();
            });
            ui.openSheet(confirm);
        });
        ui.openSheet(content);
    }

    private void action(LinearLayout parent, String label, Runnable action) {
        host.navigation(parent, label, () -> {
            ui.closeSheet();
            action.run();
        });
    }

    private void edit(AiTranslationSettings.Profile previous, boolean speech) {
        Draft draft = new Draft(previous);
        LinearLayout page = ui.column();
        page.setPadding(0, host.dp(8), 0, 0);
        LinearLayout fields = ui.card(page);
        EditText name = ui.field(fields, host.t("配置名称", "Configuration name"), draft.name, false, false);
        TextView protocol = speech ? null : host.navigation(fields, host.t("接口协议", "Protocol"), () -> { });
        if (protocol != null) protocol.setText(protocolName(draft.protocol));
        if (!speech) ui.toggle(fields, host.t("流式传输", "Streaming"),
                host.t("配合“边接收边显示”，更早看到译文。", "See translations sooner with As text arrives."),
                () -> draft.streamingEnabled, value -> draft.streamingEnabled = value);
        EditText url = ui.field(fields, host.t("API 地址", "API URL"), draft.url, false, false);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText key = ui.field(fields, "API Key", "", true, false);
        if (previous != null && !previous.apiKey.isEmpty()) {
            key.setHint(host.t("留空沿用已保存密钥", "Leave blank to keep the saved key"));
            Runnable updateKeyHint = () -> key.setHint(previous.protocol.equals(draft.protocol)
                    && previous.baseUrl.equals(url.getText().toString().trim())
                    ? host.t("留空沿用已保存密钥", "Leave blank to keep the saved key")
                    : host.t("请重新填写 API Key", "Re-enter the API key"));
            url.addTextChangedListener(watcher(updateKeyHint));
            if (protocol != null) protocol.addTextChangedListener(watcher(updateKeyHint));
        }
        TextView model = speech ? null : host.navigation(fields, host.t("模型", "Model"), () -> { });
        EditText speechModel = speech
                ? ui.field(fields, host.t("语音识别模型 ID", "Speech recognition model ID"), draft.model, false, false)
                : null;
        if (speechModel != null) speechModel.setHint(host.t("填写服务商支持的语音转文字模型", "Enter a speech-to-text model supported by your provider"));
        if (model != null) model.setText(draft.model.isEmpty() ? host.t("选择", "Select") : draft.model);
        EditText ua = ui.field(fields, "User-Agent", draft.ua, false, false);
        ua.setHint(host.t("默认", "Default"));
        Runnable sync = () -> {
            draft.name = name.getText().toString().trim();
            draft.url = url.getText().toString().trim();
            draft.key = key.getText().toString().trim();
            draft.ua = ua.getText().toString().trim();
            if (speechModel != null) draft.model = speechModel.getText().toString().trim();
        };
        if (protocol != null) ((View) protocol.getParent()).setOnClickListener(Safe.click("settings", view ->
                host.choose(host.t("接口协议", "Protocol"), PROTOCOLS, PROTOCOL_NAMES, draft.protocol, value -> {
                    sync.run();
                    if (isProviderDefaultUrl(draft.url)) {
                        draft.url = defaultUrl(value);
                        url.setText(draft.url);
                    }
                    draft.protocol = value;
                    protocol.setText(protocolName(value));
                })));
        if (model != null) ((View) model.getParent()).setOnClickListener(Safe.click("settings", view -> {
            sync.run();
            models(draft, value -> {
                draft.model = value;
                model.setText(value);
            });
        }));

        if (speech) {
            ui.button(page, host.t("保存", "Save"), () -> {
                sync.run();
                if (!validSpeechUrl(draft, url) || !validateDraft(draft, name, ua, url, key)) return;
                if (host.save(() -> AiTranslationSettings.saveSpeech(draft.profile()))) ui.closePage();
            });
        } else {
            translationOptions(page, draft, sync, name, ua, url, key);
        }
        ui.openPage(previous == null ? host.t("添加模型配置", "Add configuration") : host.t("编辑模型配置", "Edit configuration"), page);
    }

    private boolean validSpeechUrl(Draft draft, EditText url) {
        try {
            draft.url = AiTranslationSettings.normalizeSpeechBaseUrl(draft.url);
            return true;
        } catch (IllegalArgumentException error) {
            url.setError(host.t("请输入有效的语音 API 地址", "Enter a valid speech API URL"));
            return false;
        }
    }

    private void translationOptions(LinearLayout page, Draft draft, Runnable sync, EditText name,
                                    EditText ua, EditText url, EditText key) {
        ui.header(page, host.t("思考设置", "Thinking"));
        LinearLayout thinking = ui.card(page);
        LinearLayout options = ui.column();
        ui.toggle(thinking, host.t("思考模式", "Thinking mode"), null,
                () -> draft.thinkingEnabled, value -> {
                    draft.thinkingEnabled = value;
                    options.setVisibility(value ? View.VISIBLE : View.GONE);
                });
        thinking.addView(options, new LayoutParams(-1, -2));
        options.setVisibility(draft.thinkingEnabled ? View.VISIBLE : View.GONE);
        TextView effort = host.navigation(options, host.t("思考强度", "Thinking effort"), () -> { });
        effort.setText(effortLabel(draft));
        ((View) effort.getParent()).setOnClickListener(Safe.click("settings", view ->
                host.choose(host.t("思考强度", "Thinking effort"), EFFORTS, effortNames(), draft.effort, value -> {
                    if ("custom".equals(value)) ui.input(host.t("自定义思考强度", "Custom thinking effort"), draft.custom,
                            InputType.TYPE_CLASS_TEXT, text -> {
                                if (!text.matches("[A-Za-z0-9._-]{1,64}")) return host.t("请输入 1–64 个字母、数字或 . _ -", "Use 1–64 letters, digits or . _ -");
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
        TextView format = host.navigation(thinking, host.t("思考参数格式", "Thinking parameter format"), () -> { });
        format.setText(formatName(draft.format));
        LinearLayout jsonFields = ui.column();
        EditText onJson = ui.field(jsonFields, host.t("启用参数 JSON", "Enabled parameters JSON"), draft.enabledJson, false, true);
        EditText offJson = ui.field(jsonFields, host.t("关闭参数 JSON", "Disabled parameters JSON"), draft.disabledJson, false, true);
        thinking.addView(jsonFields);
        jsonFields.setVisibility("custom_json".equals(draft.format) ? View.VISIBLE : View.GONE);
        ((View) format.getParent()).setOnClickListener(Safe.click("settings", view ->
                host.choose(host.t("思考参数格式", "Thinking parameter format"), FORMATS, formatNames(), draft.format, value -> {
                    draft.format = value;
                    format.setText(formatName(value));
                    jsonFields.setVisibility("custom_json".equals(value) ? View.VISIBLE : View.GONE);
                })));
        ui.button(page, host.t("保存", "Save"), () -> {
            sync.run();
            String enabledJson = onJson.getText().toString().trim();
            String disabledJson = offJson.getText().toString().trim();
            if (!jsonObject(enabledJson) || !jsonObject(disabledJson)) {
                draft.format = "custom_json";
                format.setText(formatName(draft.format));
                jsonFields.setVisibility(View.VISIBLE);
                EditText invalid = !jsonObject(enabledJson) ? onJson : offJson;
                invalid.setError(host.t("请输入 JSON 对象", "Enter a JSON object"));
                invalid.requestFocus();
                return;
            }
            draft.enabledJson = enabledJson.isEmpty() ? "{}" : enabledJson;
            draft.disabledJson = disabledJson.isEmpty() ? "{}" : disabledJson;
            if (validateDraft(draft, name, ua, url, key)
                    && host.save(() -> AiTranslationSettings.save(draft.profile()))) ui.closePage();
        });
    }

    private boolean validateDraft(Draft draft, EditText name, EditText ua, EditText url, EditText key) {
        if (draft.name.isEmpty()) { name.setError(host.t("请输入名称", "Enter a name")); return false; }
        if (draft.model.isEmpty()) { host.toast(host.t("请选择或输入模型", "Select or enter a model")); return false; }
        if (draft.ua.length() > 256 || draft.ua.chars().anyMatch(Character::isISOControl)) {
            ua.setError(host.t("User-Agent 最多 256 个字符，不能含控制字符", "Use at most 256 characters without control characters"));
            return false;
        }
        try { AiTranslationClient.endpoint(draft.profile()); }
        catch (IllegalArgumentException error) { url.setError(host.t("请输入有效的 HTTP(S) 地址", "Enter a valid HTTP(S) URL")); return false; }
        if (!isOpenAi(draft.protocol) && draft.apiKey().isEmpty()) { key.setError(host.t("请输入 API Key", "Enter an API key")); return false; }
        return true;
    }

    private void models(Draft draft, Consumer<String> select) {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, host.t("选择模型", "Select a model"));
        EditText search = ui.searchBox(content);
        search.setHint(host.t("搜索模型", "Search models"));
        LinearLayout list = ui.sheetColumn();
        TextView status = host.note(list, host.t("正在获取模型…", "Fetching models…"));
        content.addView(ui.capped(list));
        host.navigation(content, host.t("自定义模型 ID", "Custom model ID"), () -> ui.input(host.t("自定义模型 ID", "Custom model ID"),
                draft.model, InputType.TYPE_CLASS_TEXT, text -> {
                    if (text.isEmpty() || text.length() > 256) return host.t("请输入模型 ID（最多 256 个字符）", "Enter a model ID (up to 256 characters)");
                    select.accept(text);
                    return null;
                }));
        host.navigation(content, host.t("重新获取", "Refresh"), () -> models(draft, select));
        ui.openSheet(content);
        AiTranslationSettings.Profile snapshot = draft.profile();
        new Thread(() -> {
            List<String> result;
            Throwable failure = null;
            try { result = AiTranslationClient.fetchModels(snapshot); }
            catch (Exception error) { result = java.util.Collections.emptyList(); failure = error; }
            List<String> models = result;
            Throwable error = failure;
            host.activity.runOnUiThread(() -> {
                if (host.activity.isDestroyed() || !content.isAttachedToWindow()) return;
                if (error != null) { status.setText(requestError(error, true)); return; }
                if (models.isEmpty()) { status.setText(host.t("接口没有返回模型", "No models returned")); return; }
                list.removeAllViews();
                List<View> rows = new ArrayList<>();
                for (String id : models) {
                    ui.choice(list, id, id.equals(draft.model), () -> {
                        ui.closeSheet();
                        select.accept(id);
                    });
                    rows.add(list.getChildAt(list.getChildCount() - 1));
                }
                TextView empty = host.note(list, host.t("没有匹配的模型", "No matching models"));
                Runnable filter = () -> {
                    String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
                    int shown = 0;
                    for (int i = 0; i < rows.size(); i++) {
                        boolean matches = models.get(i).toLowerCase(Locale.ROOT).contains(query);
                        rows.get(i).setVisibility(matches ? View.VISIBLE : View.GONE);
                        if (matches) shown++;
                    }
                    empty.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
                };
                search.addTextChangedListener(watcher(filter));
                filter.run();
            });
        }, "tlt-ai-models").start();
    }

    private void test(AiTranslationSettings.Profile profile, boolean speech, String title) {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, title);
        if (speech) host.note(content, host.t("内置测试语音  Hello everyone.", "Test audio  Hello everyone."));
        TextView result = host.note(content, speech ? host.t("正在识别…", "Transcribing…") : host.t("正在请求翻译…", "Requesting a translation…"));
        result.setTextIsSelectable(true);
        ui.openSheet(content);
        long start = android.os.SystemClock.elapsedRealtime();
        LiveTranslation.Callback completed = (value, error) -> {
            long elapsed = android.os.SystemClock.elapsedRealtime() - start;
            host.activity.runOnUiThread(() -> {
                if (host.activity.isDestroyed() || !content.isAttachedToWindow()) return;
                if (error != null) {
                    result.setText(speech ? LiveSpeechClient.failure(error, host.chinese) : requestError(error, false));
                    return;
                }
                String answer = speech ? host.t("识别结果  ", "Transcript  ") + value : value;
                result.setText(String.format(Locale.ROOT, host.t("%s\n\n响应耗时  %.2f 秒", "%s\n\nResponse time  %.2f s"),
                        answer, elapsed / 1000.0));
            });
        };
        TranslationDispatcher.Cancelable task = speech ? LiveTranslation.speechTest(profile, completed)
                : LiveTranslation.translateTest(profile, "Hello, welcome to the live room.",
                        AiTranslationSettings.receiveLanguage(), completed);
        content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }
            @Override public void onViewDetachedFromWindow(View view) { task.cancel(); }
        });
    }

    private String requestError(Throwable error, boolean models) {
        if (error instanceof AiTranslationClient.TranslationException) {
            AiTranslationClient.TranslationException failure = (AiTranslationClient.TranslationException) error;
            int status = failure.status;
            if (failure.hint == AiTranslationClient.ServiceHint.USE_RESPONSES) {
                return host.t("服务不支持 Chat Completions（HTTP 400）。请改用 OpenAI Responses，并检查地址、重新填写 API Key。",
                        "The service does not support Chat Completions (HTTP 400). Use OpenAI Responses, check the URL and re-enter the API key.");
            }
            String guidance = failure.guidance(host.chinese);
            if (guidance != null) return status == 0 ? guidance : guidance + " (HTTP " + status + ")";
            if (status > 0) return host.t("请求失败，HTTP 状态：", "Request failed. HTTP status: ") + status;
        }
        if (error instanceof java.net.SocketTimeoutException) return models
                ? host.t("请求超时，请重试", "Request timed out. Try again")
                : host.t("翻译超时，可延长超时或换用更快的模型。", "Translation timed out. Increase the timeout or choose a faster model.");
        return models ? host.t("无法获取模型，请检查地址、密钥和网络，也可自定义模型 ID", "Could not fetch models. Check the URL, key and connection, or enter a custom ID")
                : host.t("无法翻译，请检查模型配置和网络", "Could not translate. Check the configuration and connection");
    }

    private String[] effortNames() { return new String[]{host.t("自动", "Auto"), host.t("低", "Low"), host.t("中", "Medium"), host.t("高", "High"), host.t("超高", "XHigh"), host.t("极高", "Max"), host.t("自定义", "Custom")}; }
    private String[] formatNames() { String[] names = FORMAT_NAMES.clone(); names[0] = host.t("自动", "Auto"); names[names.length - 1] = host.t("自定义 JSON", "Custom JSON"); return names; }
    private String effortLabel(Draft draft) { return "custom".equals(draft.effort) ? draft.custom : label(EFFORTS, effortNames(), draft.effort); }
    private String formatName(String value) { return label(FORMATS, formatNames(), value); }
    private String protocolName(String value) { return label(PROTOCOLS, PROTOCOL_NAMES, value); }
    private static String label(String[] values, String[] labels, String value) { int index = index(values, value); return index < 0 ? value : labels[index]; }

    private static boolean isOpenAi(String protocol) { return "openai".equals(protocol) || "openai_responses".equals(protocol); }
    static String defaultUrl(String protocol) {
        int value = index(PROTOCOLS, protocol);
        return value < 0 ? "" : DEFAULT_URLS[value];
    }

    private static boolean isProviderDefaultUrl(String url) {
        if (url == null || url.isEmpty()) return true;
        for (String value : DEFAULT_URLS) if (value.equals(url)) return true;
        return false;
    }
    private static boolean jsonObject(String value) { try { new JSONObject(value.isEmpty() ? "{}" : value); return true; } catch (org.json.JSONException error) { return false; } }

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
            url = value == null ? defaultUrl(protocol) : value.baseUrl;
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
