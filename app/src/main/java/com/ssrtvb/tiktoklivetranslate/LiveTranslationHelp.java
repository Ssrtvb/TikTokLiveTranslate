package com.ssrtvb.tiktoklivetranslate;

import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared, on-demand usage help for both settings links and the help directory. */
final class LiveTranslationHelp {
    enum Topic { START, COMMENTS, DISPLAY, HISTORY, LANGUAGES, PROMPT, SERVICE, BACKUP }

    private final ModSettingsActivity activity;
    private final ModSettingsActivity.TranslationUi ui;
    private final Palette palette;
    private final boolean chinese;

    private LiveTranslationHelp(ModSettingsActivity activity, Palette palette, boolean chinese) {
        this.activity = activity;
        this.ui = activity.translationUi();
        this.palette = palette;
        this.chinese = chinese;
    }

    static void openIndex(ModSettingsActivity activity, Palette palette, boolean chinese) {
        new LiveTranslationHelp(activity, palette, chinese).index();
    }

    static void open(ModSettingsActivity activity, Palette palette, boolean chinese, Topic topic) {
        open(activity, palette, chinese, topic, null);
    }

    static void open(ModSettingsActivity activity, Palette palette, boolean chinese, Topic topic, Runnable onClose) {
        new LiveTranslationHelp(activity, palette, chinese).topic(topic, onClose);
    }

    static String title(Topic topic, boolean chinese) {
        switch (topic) {
            case START: return chinese ? "开始使用" : "Getting started";
            case COMMENTS: return chinese ? "评论和输入框" : "Comments and composer";
            case DISPLAY: return chinese ? "显示与流式传输" : "Display and streaming";
            case HISTORY: return chinese ? "记录保留规则" : "History retention";
            case LANGUAGES: return chinese ? "语言识别与跳过" : "Language detection and skipping";
            case PROMPT: return chinese ? "提示词用法" : "Using prompts";
            case SERVICE: return chinese ? "接口与模型" : "Services and models";
            case BACKUP: return chinese ? "设置备份" : "Settings backup";
            default: throw new AssertionError(topic);
        }
    }

    private void index() {
        LinearLayout page = page();
        ui.header(page, t("开始使用", "Getting started"));
        link(ui.card(page), Topic.START, t("配置并开启翻译", "Configure and enable translation"));
        ui.header(page, t("评论和输入框", "Comments and composer"));
        link(ui.card(page), Topic.COMMENTS, t("翻译、复制与恢复原文", "Translate, copy and restore"));
        ui.header(page, t("显示与记录", "Display and history"));
        LinearLayout display = ui.card(page);
        link(display, Topic.DISPLAY, title(Topic.DISPLAY, chinese));
        link(display, Topic.HISTORY, title(Topic.HISTORY, chinese));
        link(display, Topic.LANGUAGES, title(Topic.LANGUAGES, chinese));
        ui.header(page, t("服务与常见问题", "Services and troubleshooting"));
        LinearLayout service = ui.card(page);
        link(service, Topic.SERVICE, title(Topic.SERVICE, chinese));
        link(service, Topic.PROMPT, title(Topic.PROMPT, chinese));
        link(service, Topic.BACKUP, title(Topic.BACKUP, chinese));
        ui.openPage(t("使用帮助", "Usage help"), page);
    }

    private void link(LinearLayout card, Topic topic, String label) {
        ui.navigation(card, label, null, view -> open(activity, palette, chinese, topic));
    }

    private void topic(Topic topic, Runnable onClose) {
        LinearLayout page = page();
        switch (topic) {
            case START:
                section(page, "配置服务", "Configure a service",
                        "添加模型配置，填写协议、API 地址、密钥和模型，再点击保存。请使用服务商提供的连接信息。",
                        "Add a model configuration, enter its protocol, API URL, key and model, then save. Use the connection details supplied by your provider.");
                section(page, "测试连接", "Test the connection",
                        "在配置菜单中选择测试翻译。每次测试都会实际请求服务，不读取或保存翻译记录；待译文字会发给所选服务，可能产生费用。",
                        "Choose Test translation from the configuration menu. Each test contacts the service without reading or saving translation history. Text is sent to that service, which may charge for requests.");
                section(page, "选择所需功能", "Enable the features you need",
                        "选择目标语言后，按需开启评论自动翻译或输入框翻译按钮。输入框译文由你检查并手动发送。",
                        "Choose the target languages, then enable incoming translation or the composer button as needed. Review composer translations and send them yourself.");
                section(page, "保存方式", "Saving changes",
                        "主页开关、动画和记录的预设选项选择后即保存。模型配置、提示词、颜色、不翻译语言以及自定义数值，需要点击保存；返回会放弃这些尚未保存的修改。",
                        "Main-page switches and animation or history presets save when selected. Model configurations, prompts, colors, skipped languages and custom numbers require Save. Going back discards those unsaved edits.");
                break;
            case COMMENTS:
                section(page, "收到的评论", "Incoming comments",
                        "开启后翻译当前可见的普通评论、主播介绍和普通置顶评论，译文显示在原文下方。礼物通知、公告以及纯数字或纯表情等内容会跳过。翻译自己的评论只影响直播间收到的自己评论。",
                        "Translate visible chat comments, host introductions and regular pinned comments below their original text. Gift notices, announcements, numbers-only and emoji-only messages are skipped. Translate my own comments applies only to your comments received in the room.");
                section(page, "输入框与原文恢复", "Composer and restoration",
                        "点击翻译，完整成功后译文回填输入框，再由你手动发送。文字未改动时可点原文恢复；真正编辑后旧恢复状态会失效。修改或关闭输入框会取消未完成的翻译，避免旧结果覆盖新草稿。",
                        "Tap Translate to fill the composer after a complete successful result, then send it yourself. Use Original to restore unchanged translated text. Editing invalidates that restoration. Editing or closing the composer cancels unfinished work so an old result cannot replace a new draft.");
                section(page, "复制译文", "Copy a translation",
                        "译文完整显示后，点击末尾的双页图标复制正文，包括用户名、表情和换行，不包含原评论或发言人昵称。预览、动画和失败状态下不显示复制图标。",
                        "After the full translation is shown, tap its copy icon to copy the body, including usernames, emoji and line breaks. The original comment and speaker name are excluded. Previews, animations and errors have no copy icon.");
                section(page, "失败与重试", "Failures and retries",
                        "评论翻译失败时可点击重试。流式中断后显示的片段会标明未完成；输入框始终等完整成功后回填，不会插入失败或中断的片段。",
                        "Tap Retry when a comment translation fails. Interrupted streaming text is marked incomplete. The composer always waits for a complete success and never inserts failed or interrupted fragments.");
                break;
            case DISPLAY:
                section(page, "两项独立设置", "Two separate settings",
                        "逐段显示控制评论译文的显示效果；模型配置中的流式传输控制服务如何返回结果。开启流式传输前，请确认所选服务支持。",
                        "Gradual reveal controls how incoming translations look. Streaming in the model configuration controls how the service returns results. Enable streaming only when the selected service supports it.");
                section(page, "显示时机", "When text appears",
                        "边接收边显示需要服务支持并开启流式传输。实时显示跟随服务返回速度；非流式服务会等完整结果返回后显示。选择完整返回后播放时，流式请求也会先等完整成功。",
                        "Showing text as it arrives requires supported streaming to be enabled. Live display follows the service's delivery speed; non-streaming waits for the complete result. After the complete result waits for a full success even with streaming enabled.");
                section(page, "播放效果", "Playback",
                        "播放时长与逐字、小段方式用于完整译文的本地播放，从下一次新动画开始生效。同一评论已展示后不因滚回而重播；同文的新评论仍可独立播放。",
                        "Duration and character or chunk style apply to playback of a complete translation, starting with the next new animation. A comment already shown does not replay when revisited. A new comment with the same text can still animate independently.");
                section(page, "输入框", "The composer",
                        "输入框不逐段回填，始终等待完整成功。关闭逐段显示不影响翻译记录的保留。",
                        "The composer waits for a complete success instead of filling in fragments. Turning off gradual reveal does not turn off translation history.");
                break;
            case HISTORY:
                section(page, "保留什么", "What is retained",
                        "成功译文与评论的播放状态一起保留。收到评论和输入框的成功翻译共同使用保留数量；记录还在时，滚回已展示的评论可直接显示全文，不重复请求或播放。",
                        "Successful translations and comment playback state are kept together. Incoming and composer successes share the record limit. Revisiting a retained comment already shown displays its full translation without requesting or playing it again.");
                section(page, "何时清理", "When records clear",
                        "默认在确认退出或切换直播间时清空；选择保留到 TikTok 进程结束，可跨房间保留，返回旧房时复用。切到后台会取消未完成请求，成功记录继续保留。",
                        "By default, records clear when leaving or switching rooms is confirmed. Keep until the TikTok process ends retains them across rooms for later visits. Going to the background cancels unfinished requests and keeps successful records.");
                section(page, "数量与容量", "Count and capacity",
                        "记录不按时间过期。达到数量或文本容量时会移除旧记录，长文本较多时可能提前清理。正在显示的评论受保护，数量可能暂时超限；移除后再次出现的评论可能重新翻译和播放。",
                        "Records do not expire by time. Old records are removed at the count or text limit, and many long texts may cause earlier removal. Visible comments are protected, so the count can temporarily exceed the limit. Removed comments may translate and play again when revisited.");
                section(page, "只保存在内存", "Memory only",
                        "TikTok 进程结束后记录全部消失，不会恢复。模型、目标语言或提示词等翻译配置变化也会清空记录；颜色、播放效果和并发数调整不清空。",
                        "All records disappear when the TikTok process ends and cannot be restored. Changes to translation settings such as the model, target language or prompt also clear them. Color, playback and concurrency changes do not.");
                break;
            case LANGUAGES:
                section(page, "适用范围", "Scope",
                        "只跳过收到的评论，不影响输入框手动翻译。选择后点击保存生效。",
                        "Skip incoming comments only; manual composer translation remains available. Save to apply your selection.");
                section(page, "选择语言", "Choose languages",
                        "可多选，简体中文与繁体中文独立选择。取消全部勾选并清空自定义代码后保存，表示不跳过任何语言。",
                        "Choose several languages, with Simplified and Traditional Chinese selected separately. Uncheck all languages, clear custom codes and save to skip none.");
                section(page, "识别边界", "Detection limits",
                        "混合语言或无法确定语言的评论仍会翻译。“你好”等没有简繁区别的中文，选中任一中文项就会跳过。短句或相近语言可能无法确定，因此仍会翻译。",
                        "Mixed or uncertain languages are still translated. Chinese text without a script distinction, such as 你好, is skipped when either Chinese option is selected. Short text or closely related languages may remain uncertain and be translated.");
                section(page, "自定义代码", "Custom codes",
                        "使用语言代码，例如 th、it，多个代码用逗号或空格分隔。无法识别的代码会提示错误，修改后重新保存；不会只保存其中一部分。",
                        "Enter language codes such as th or it, separated by commas or spaces. An unsupported code shows an error; correct it and save again. The selection is not partially saved.");
                break;
            case PROMPT:
                section(page, "适用范围", "Scope",
                        "收到的评论、输入框和测试翻译共用提示词。修改后点击保存；留空使用默认。恢复默认只会修改编辑内容，仍需保存。",
                        "Incoming, composer and test translations share the prompt. Save to apply edits; a blank prompt uses the default. Restore default changes the editor and still requires Save.");
                section(page, "目标语言", "Target language",
                        "{targetLanguage} 会替换为本次目标语言。即使省略这个占位符，翻译仍使用设置中选择的目标语言。",
                        "{targetLanguage} is replaced with the target language for this request. The selected target language still applies if you omit the placeholder.");
                section(page, "固定规则", "Rules that remain active",
                        "仅输出译文、保护用户名与表情的规则始终保留。自定义提示词会随请求发送到所选服务，请不要在其中填写密钥。",
                        "Translation-only output and username and emoji protection remain active. Your custom prompt is sent to the selected service with the request; do not put keys in it.");
                break;
            case SERVICE:
                section(page, "协议、地址与模型", "Protocol, URL and model",
                        "按服务商要求选择接口协议，填写 API 地址和模型。获取到模型列表不代表模型一定可翻译，保存后再测试翻译。",
                        "Choose the protocol and enter the API URL and model required by your provider. Fetching a model list does not prove the model can translate; save and test a translation.");
                section(page, "密钥与保存", "Keys and saving",
                        "编辑已有配置时，协议和 API 地址均未改变，才可留空沿用已保存的密钥。改协议或地址需重新填写密钥。配置修改点击保存后生效。",
                        "When editing a configuration, a blank key keeps the saved key only if both the protocol and API URL are unchanged. Re-enter the key after changing either. Save to apply configuration changes.");
                section(page, "流式与思考参数", "Streaming and thinking",
                        "根据服务支持开启或关闭流式传输，模块不会在失败后自动切换方式重试。思考开关、强度与参数格式按模型要求选择；User-Agent 和自定义 JSON 也会发给服务，不要填写密钥。",
                        "Enable or disable streaming according to service support. Failed requests do not automatically retry using a different mode. Match thinking controls to the model. User-Agent and custom JSON are also sent to the service; do not put keys in them.");
                section(page, "接口不支持", "Unsupported operation",
                        "若提示 chat_completions_disabled，将接口协议改为 OpenAI Responses，并按服务要求调整地址、重填密钥。只修改思考参数格式不会切换接口。",
                        "For chat_completions_disabled, change Protocol to OpenAI Responses, update the URL as required and re-enter the key. Changing only the thinking parameter format does not switch the operation.");
                section(page, "超时与失败", "Timeouts and failures",
                        "鉴权失败时检查密钥，限流或额度不足时稍后重试或检查服务额度。翻译超时可延长超时、降低思考强度或选择更快的模型；超时时间包含排队。",
                        "Check the key after authentication errors. For rate limits or quota errors, retry later or check your service quota. Increase the timeout, lower thinking effort or choose a faster model for timeouts. The timeout includes queueing.");
                break;
            case BACKUP:
                section(page, "导出设置", "Export settings",
                        "备份包含全部设置和明文 API Key。获得文件的人可使用密钥并产生费用，请妥善保管，不要公开或分享。翻译记录不包含在设置备份中。",
                        "Backups contain all settings and API keys in plain text. Anyone with the file may use the keys and incur charges. Keep it private. Translation history is not included in a settings backup.");
                section(page, "导入设置", "Import settings",
                        "导入会覆盖全部直播翻译设置，并恢复文件中的密钥。只选择可信备份，导入后检查配置并测试；取消选择或无效文件不会更改设置。",
                        "Import replaces all LIVE translation settings and restores the keys in the file. Use a trusted backup, then check configurations and test. Cancelling or selecting an invalid file does not change settings.");
                section(page, "重置设置", "Reset settings",
                        "重置会删除全部模型配置和 API Key，恢复所有默认设置，无法撤销。操作前确认已有需要的备份。",
                        "Reset deletes every model configuration and API key and restores all defaults. It cannot be undone. Make sure you have any backup you need first.");
                break;
            default: throw new AssertionError(topic);
        }
        ui.openPage(title(topic, chinese), page, onClose);
    }

    private void section(LinearLayout page, String zhTitle, String enTitle, String zhText, String enText) {
        ui.header(page, t(zhTitle, enTitle));
        TextView text = new TextView(activity);
        text.setText(t(zhText, enText));
        text.setTextColor(palette.textSecondary);
        text.setTextSize(14);
        text.setTypeface(Fonts.regular(activity));
        text.setPadding(dp(18), dp(4), dp(18), dp(12));
        page.addView(text, new LinearLayout.LayoutParams(-1, -2));
    }

    private LinearLayout page() {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(8), 0, dp(20));
        return page;
    }

    private String t(String zh, String en) { return chinese ? zh : en; }
    private int dp(float value) { return activity.dp(value); }
}
