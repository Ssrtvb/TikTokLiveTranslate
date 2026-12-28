package com.ssrtvb.tiktoklivetranslate;

import com.ssrtvb.tiktoklivetranslate.AiTranslationSettings.CaptionOptions;
import com.ssrtvb.tiktoklivetranslate.AiTranslationSettings.CaptionStyle;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

/** Translation controls share the host's rows, typography, navigation and bottom sheets. */
@android.annotation.SuppressLint("ViewConstructor")
final class LiveTranslationSettingsPage extends LinearLayout {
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
    private final Toggle receive, send, captions;
    private final TextView receiveStatus, sendStatus, captionStatus, animatedTranslation, quickStatus, modelCount, speechCount;
    private final Set<DetailPage> details = new LinkedHashSet<>();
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
        ui.header(this, t("翻译功能", "Translation"));
        LinearLayout functions = ui.card(this);
        receive = new Toggle(activity, palette);
        send = new Toggle(activity, palette);
        captions = new Toggle(activity, palette);
        receiveStatus = ui.feature(functions, t("评论翻译", "Comments"), () -> editTranslation(false), receive,
                value -> save(() -> AiTranslationSettings.setReceiveEnabled(value)));
        sendStatus = ui.feature(functions, t("输入框翻译", "Composer"), () -> editTranslation(true), send,
                value -> save(() -> AiTranslationSettings.setSendEnabled(value)));
        captionStatus = ui.feature(functions, t("直播音频字幕", "LIVE captions"), this::editAudioCaptions, captions,
                value -> save(() -> AiTranslationSettings.setAudioCaptionsEnabled(value)));

        ui.header(this, t("显示与交互", "Display and interaction"));
        LinearLayout display = ui.card(this);
        navigation(display, t("评论外观", "Comment appearance"), this::editCommentStyle);
        animatedTranslation = navigation(display, t("翻译动画", "Translation animation"), this::editAnimationSettings);
        quickStatus = navigation(display, t("快捷功能", "Quick actions"), this::editQuickActions);

        ui.header(this, t("模型与服务", "Models and services"));
        LinearLayout services = ui.card(this);
        modelCount = navigation(services, t("翻译模型", "Translation models"), () -> editModels(false));
        speechCount = navigation(services, t("语音识别模型", "Speech models"), () -> editModels(true));
        navigation(services, t("高级设置", "Advanced settings"), this::editAdvanced);

        ui.header(this, t("其他", "Other"));
        LinearLayout other = ui.card(this);
        navigation(other, t("功能状态", "Feature status"), () -> showFeatureStatus(FeatureStatus.snapshot()));
        navigation(other, t("备份与恢复", "Backup and restore"), this::editBackup);
        navigation(other, t("关于", "About"), this::editAbout).setText(BuildConfig.VERSION_NAME);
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
        String off = t("已关闭", "Off");
        sync(receive, AiTranslationSettings.receiveEnabled());
        sync(send, AiTranslationSettings.sendEnabled());
        sync(captions, AiTranslationSettings.audioCaptionsEnabled());
        receiveStatus.setText(receive.checked() ? ui.languageLabel(AiTranslationSettings.receiveLanguage()) : off);
        sendStatus.setText(send.checked() ? ui.languageLabel(AiTranslationSettings.sendLanguage()) : off);
        captionStatus.setText(captions.checked() ? captionLabel() : off);
        animatedTranslation.setText(AiTranslationSettings.animatedTranslationEnabled() ? revealStyleLabel() : off);
        int enabled = (AiTranslationSettings.manualTranslationEnabled() ? 1 : 0)
                + (AiTranslationSettings.manualRetryEnabled() ? 1 : 0)
                + (AiTranslationSettings.retranslationEnabled() ? 1 : 0)
                + (AiTranslationSettings.copyTranslationEnabled() ? 1 : 0)
                + (AiTranslationSettings.composerLanguageShortcutEnabled() ? 1 : 0);
        quickStatus.setText(String.format(Locale.ROOT, t("%d 项开启", "%d on"), enabled));
        String count = t("%d 个", "%d");
        modelCount.setText(String.format(Locale.ROOT, count, AiTranslationSettings.profiles().size()));
        speechCount.setText(String.format(Locale.ROOT, count, AiTranslationSettings.speechProfiles().size()));
        for (DetailPage page : details) page.refresh();
    }

    private static void sync(Toggle toggle, boolean checked) {
        if (toggle.checked() != checked) toggle.setChecked(checked, false);
    }

    // Only attached pages take part in the root's existing settings listener.
    private class DetailPage extends LinearLayout {
        final List<Runnable> updates = new ArrayList<>();

        DetailPage() {
            super(activity);
            setOrientation(VERTICAL);
            setPadding(0, 0, 0, dp(4));
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            details.add(this);
            refresh();
        }

        @Override protected void onDetachedFromWindow() {
            details.remove(this);
            super.onDetachedFromWindow();
        }

        void refresh() {
            for (Runnable update : updates) update.run();
        }

        void option(LinearLayout card, String title, Runnable open, java.util.function.Supplier<String> value) {
            TextView label = navigation(card, title, open);
            updates.add(() -> label.setText(value.get()));
        }
    }

    private void editTranslation(boolean outgoing) {
        DetailPage page = new DetailPage();
        ui.header(page, t("翻译设置", "Translation settings"));
        LinearLayout fields = ui.card(page);
        page.option(fields, t("目标语言", "Target language"), () -> ui.chooseLanguage(outgoing, this::save),
                () -> ui.languageLabel(outgoing ? AiTranslationSettings.sendLanguage() : AiTranslationSettings.receiveLanguage()));
        page.option(fields, t("翻译模型", "Translation model"), () -> chooseProfile(outgoing), () -> profileLabel(outgoing));
        if (outgoing) {
            note(page, t("翻译后可以编辑或恢复原文，确认后再自行发送。",
                    "You can edit the translation or restore your draft before sending it yourself."));
        } else {
            page.option(fields, t("不翻译语言", "Languages to skip"), this::chooseExcludedLanguages, this::excludedLanguagesLabel);
            Toggle own = ui.toggle(fields, t("翻译自己的评论", "Translate my own comments"),
                    t("自动翻译自己发出的评论。关闭后仍可手动翻译单条评论。",
                            "Automatically translate your own comments. You can still translate individual comments manually when this is off."),
                    AiTranslationSettings::translateOwnCommentsEnabled,
                    value -> save(() -> AiTranslationSettings.setTranslateOwnCommentsEnabled(value)));
            ui.header(page, t("失败处理", "When translation fails"));
            LinearLayout retry = ui.card(page);
            Toggle automatic = ui.toggle(retry, t("自动重试", "Auto retry"),
                    t("自动翻译失败时，再尝试翻译这条评论。", "Try translating a comment again after automatic translation fails."),
                    AiTranslationSettings::autoRetryEnabled, value -> {
                        ui.animateRows(page);
                        save(() -> AiTranslationSettings.setAutoRetryEnabled(value));
                    });
            TextView count = navigation(retry, t("重试次数", "Retry count"), this::chooseAutoRetryCount);
            page.updates.add(() -> {
                sync(own, AiTranslationSettings.translateOwnCommentsEnabled());
                sync(automatic, AiTranslationSettings.autoRetryEnabled());
                ((View) count.getParent()).setVisibility(automatic.checked() ? VISIBLE : GONE);
                count.setText(retryCountLabel(AiTranslationSettings.autoRetryCount()));
            });
            ui.header(page, t("翻译记录", "Translation history"));
            LinearLayout history = ui.card(page);
            page.option(history, t("保留数量", "Record limit"), this::chooseHistoryRecordLimit, this::historyLimitLabel);
            String clear = t("清理方式", "When to clear");
            page.option(history, clear, () -> choose(clear,
                    new String[]{AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT, AiTranslationSettings.DISPLAY_RETENTION_PROCESS},
                    new String[]{t("退出直播间时清空（默认）", "Clear when leaving the live room (default)"),
                            t("保留到 TikTok 进程结束", "Keep until the TikTok process ends")},
                    AiTranslationSettings.displayRetentionMode(),
                    value -> save(() -> AiTranslationSettings.setDisplayRetentionMode(value))), this::displayRetentionLabel);
        }
        ui.openPage(outgoing ? t("输入框翻译", "Composer") : t("评论翻译", "Comments"), page);
    }

    private void editAdvanced() {
        DetailPage page = new DetailPage();
        page.setPadding(0, dp(8), 0, 0);
        LinearLayout fields = ui.card(page);
        page.option(fields, t("翻译提示词", "Translation prompt"), this::editPrompt,
                () -> AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE.equals(AiTranslationSettings.promptTemplate())
                        ? t("默认", "Default") : t("自定义", "Custom"));
        page.option(fields, t("翻译并发数", "Translation concurrency"), this::chooseConcurrency,
                () -> Integer.toString(AiTranslationSettings.concurrency()));
        page.option(fields, t("翻译超时", "Translation timeout"), this::chooseTimeout,
                () -> timeoutLabel(AiTranslationSettings.timeoutSeconds()));
        ui.openPage(t("高级设置", "Advanced settings"), page);
    }

    private void editModels(boolean speech) {
        DetailPage page = new DetailPage();
        page.setPadding(0, dp(8), 0, 0);
        LinearLayout list = ui.card(page);
        page.updates.add(() -> {
            list.removeAllViews();
            for (AiTranslationSettings.Profile profile : speech ? AiTranslationSettings.speechProfiles() : AiTranslationSettings.profiles()) {
                List<String> uses = new ArrayList<>();
                if (speech) {
                    if (selected(profile, AiTranslationSettings.activeSpeech())) uses.add(t("语音识别", "Transcription"));
                } else {
                    if (selected(profile, AiTranslationSettings.active(false))) uses.add(t("评论翻译", "Comments"));
                    if (selected(profile, AiTranslationSettings.active(true))) uses.add(t("输入框翻译", "Composer"));
                    if (AiTranslationSettings.translateCaptions() && selected(profile, AiTranslationSettings.activeCaption()))
                        uses.add(t("字幕翻译", "Captions"));
                }
                ui.modelRow(list, profile.name, uses.isEmpty() ? t("未使用", "Unused") : String.join(" · ", uses),
                        () -> profileMenu(profile, speech));
            }
            navigation(list, t("添加模型配置", "Add configuration"), () -> edit(null, speech));
        });
        ui.openPage(speech ? t("语音识别模型", "Speech models") : t("翻译模型", "Translation models"), page);
    }

    private static boolean selected(AiTranslationSettings.Profile profile, AiTranslationSettings.Profile active) {
        return active != null && active.id.equals(profile.id);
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
        if (available.isEmpty()) { edit(null, false); return; }
        AiTranslationSettings.Profile current = AiTranslationSettings.active(outgoing);
        chooseProfile(t("翻译模型", "Translation model"),
                available, current == null ? "" : current.id, null, id -> AiTranslationSettings.select(id, outgoing));
    }

    private void chooseProfile(String title, List<AiTranslationSettings.Profile> available, String current,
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
        choose(title, ids, names, current, id -> save(() -> select.accept(id)));
    }

    private String retryCountLabel(int count) { return count + t(" 次", count == 1 ? " retry" : " retries"); }

    private void chooseAutoRetryCount() {
        String[] values = {"1", "2", "3", "4", "5"};
        String[] labels = new String[values.length];
        for (int index = 0; index < values.length; index++) labels[index] = retryCountLabel(index + 1);
        choose(t("重试次数", "Retry count"), values, labels,
                Integer.toString(AiTranslationSettings.autoRetryCount()),
                value -> save(() -> AiTranslationSettings.setAutoRetryCount(Integer.parseInt(value))));
    }

    private void chooseTranslationTextSize() {
        String[] values = {"60", "75", "90", "100", "110", "125", "150", "custom"};
        String[] labels = {"60%", "75%", "90%" + t("（默认）", " (default)"), "100%", "110%", "125%", "150%", t("自定义", "Custom")};
        String current = Integer.toString(AiTranslationSettings.translationTextSizePercent());
        Function<String, String> saveSize = numberSaver(60, 150,
                t("请输入 60–150 之间的整数", "Enter a whole number from 60 to 150"),
                AiTranslationSettings::setTranslationTextSizePercent);
        choose(t("译文字号", "Translation text size"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) { saveSize.apply(value); return; }
                    ui.input(t("自定义译文字号（60–150%）", "Custom translation text size (60–150%)"), current,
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

    private void editQuickActions() {
        ui.openPage(t("快捷功能", "Quick actions"), new QuickActionsPage());
    }

    private static final String[] CAPTION_MODES = {CaptionOptions.BOTH, CaptionOptions.TRANSLATED, CaptionOptions.ORIGINAL};

    private String[] captionLabels() {
        return new String[]{t("双语字幕", "Bilingual"), t("仅显示译文", "Translation only"), t("仅显示原文", "Transcript only")};
    }

    private String captionLabel() {
        return captionLabels()[index(CAPTION_MODES, AiTranslationSettings.captions().mode)];
    }

    private void editAudioCaptions() {
        DetailPage page = new DetailPage();
        ui.header(page, t("字幕设置", "Caption settings"));
        LinearLayout fields = ui.card(page);
        String mode = t("显示模式", "Display mode");
        page.option(fields, mode, () -> choose(mode, CAPTION_MODES, captionLabels(), AiTranslationSettings.captions().mode,
                value -> save(() -> AiTranslationSettings.setCaptionOption("mode", value))), this::captionLabel);
        navigation(fields, t("字幕外观", "Caption appearance"), this::editCaptionStyle);
        ui.header(page, t("模型选择", "Model selection"));
        LinearLayout models = ui.card(page);
        String speechTitle = t("语音识别模型", "Speech model");
        TextView speechModel = navigation(models, speechTitle, () -> {
            AiTranslationSettings.Profile current = AiTranslationSettings.activeSpeech();
            if (current == null) edit(null, true);
            else chooseProfile(speechTitle, AiTranslationSettings.speechProfiles(), current.id, null, AiTranslationSettings::selectSpeech);
        });
        String follow = t("跟随评论翻译", "Use comment model");
        String title = t("字幕翻译模型", "Caption translation model");
        TextView translationModel = navigation(models, title, () -> {
            List<AiTranslationSettings.Profile> available = AiTranslationSettings.profiles();
            if (available.isEmpty()) edit(null, false);
            else chooseProfile(title, available, AiTranslationSettings.captionSelection(), follow, AiTranslationSettings::selectCaption);
        });
        page.updates.add(() -> {
            AiTranslationSettings.Profile speech = AiTranslationSettings.activeSpeech();
            speechModel.setText(speech == null ? t("未选择", "Not selected") : speech.name);
            ((View) translationModel.getParent()).setVisibility(AiTranslationSettings.translateCaptions() ? VISIBLE : GONE);
            AiTranslationSettings.Profile caption = AiTranslationSettings.activeCaption();
            translationModel.setText(caption == null || AiTranslationSettings.captionSelection().isEmpty() ? follow : caption.name);
        });
        ui.header(page, t("使用帮助", "Help"));
        String help = t("字幕操作说明", "Using captions");
        navigation(ui.card(page), help, () -> ui.showInfo(help, t(
                "开启后，直播音频片段会发送到所选语音识别服务。字幕目标语言跟随评论翻译。\n\n点字幕或淡色 CC 回看，点底部下箭头回到最新字幕。点减号收起，点 CC 恢复。\n\n实时字幕、历史框和 CC 共用位置。长按拖动字幕，或直接拖动顶部横条、CC。拖动右下角调整大小。",
                "Audio clips go to the selected speech service. Captions use the comment language.\n\nTap captions or the faded CC to review history. Tap the down arrow to return to the latest caption. Tap minus to minimize and CC to resume.\n\nCaptions, history and CC share a position. Hold and drag captions, or drag the top handle or CC directly. Drag the bottom corner to resize.")));
        ui.openPage(t("直播音频字幕", "LIVE captions"), page);
    }

    private void editCaptionStyle() {
        ui.openPage(t("字幕外观", "Caption appearance"), new CaptionStylePage());
    }

    private class PreviewPage extends DetailPage {
        final LinearLayout preview = ui.column();
        private final GradientDrawable previewFade = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{palette.background, palette.background & 0x00ffffff});
        private final android.view.ViewTreeObserver.OnScrollChangedListener pin = this::pinPreview;

        PreviewPage() {
            preview.setPadding(dp(16), dp(6), dp(16), dp(10));
            preview.setBackgroundColor(palette.background);
            // Keep the preview above scrolling rows, without casting an elevation shadow.
            preview.setOutlineProvider(null);
            preview.setTranslationZ(dp(1));
            preview.setClickable(true);
            addView(preview, new LayoutParams(-1, -2));
            getOverlay().add(previewFade);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnScrollChangedListener(pin);
        }

        @Override protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnScrollChangedListener(pin);
            super.onDetachedFromWindow();
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            pinPreview();
        }

        // Let tall samples scroll away on small screens so controls remain reachable.
        private void pinPreview() {
            android.view.ViewParent parent = getParent();
            while (parent != null && !(parent instanceof android.widget.ScrollView)) parent = parent.getParent();
            if (parent == null) return;
            View viewport = (View) parent;
            int offset = viewport.getHeight() > 2 * preview.getHeight() + dp(56)
                    ? Math.max(0, viewport.getScrollY()) : 0;
            preview.setTranslationY(offset);
            int edge = preview.getBottom() + offset;
            int fadeHeight = dp(24);
            previewFade.setBounds(0, edge, getWidth(), edge + fadeHeight);
            previewFade.setAlpha(Math.round(255 * Math.min(1f, offset / (float) fadeHeight)));
        }
    }

    private void editCommentStyle() {
        PreviewPage page = new PreviewPage();
        TextView sample = new TextView(activity);
        sample.setTextSize(16);
        sample.setTextColor(0xffffffff);
        sample.setLineSpacing(dp(3), 1f);
        sample.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff354354, 0xff252433, 0xff433840});
        backdrop.setCornerRadius(dp(18));
        sample.setBackground(backdrop);
        page.preview.addView(sample, new LayoutParams(-1, -2));
        IntConsumer render = color -> {
            SpannableStringBuilder text = new SpannableStringBuilder("Alex  ");
            text.setSpan(new ForegroundColorSpan(0xffbec6d3), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int originalStart = text.length();
            text.append(t("How are you today?", "你今天过得怎么样？"));
            text.setSpan(new ForegroundColorSpan(0xffffffff), originalStart, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (AiTranslationSettings.manualTranslationEnabled())
                new TranslationIcon.Translate(0xffffffff, t("翻译这条评论", "Translate this comment")).appendTo(text);
            text.append('\n');
            int start = text.length();
            text.append(t("你今天过得怎么样？", "How are you today?"));
            text.setSpan(new RelativeSizeSpan(AiTranslationSettings.translationTextSizePercent() / 100f),
                    start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new ForegroundColorSpan(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (AiTranslationSettings.retranslationEnabled())
                new TranslationIcon.Retranslate(color, t("重译", "Retranslate")).appendTo(text);
            if (AiTranslationSettings.copyTranslationEnabled())
                new TranslationCopyIcon(color, t("复制译文", "Copy translation")).appendTo(text);
            sample.setText(text);
        };
        page.updates.add(() -> render.accept(TranslationAppearance.resolveColor(AiTranslationSettings.translationColor())));
        LinearLayout fields = ui.card(page);
        page.option(fields, t("译文字号", "Translation text size"), this::chooseTranslationTextSize,
                () -> AiTranslationSettings.translationTextSizePercent() + "%");
        ui.header(page, t("译文颜色", "Translation color"));
        EditText color = addColorControls(ui.card(page), AiTranslationSettings.translationColor(), "", render,
                value -> {
                    if (!value.equals(AiTranslationSettings.translationColor())) {
                        save(() -> AiTranslationSettings.setTranslationColor(value));
                    }
                });
        LinearLayout reset = ui.card(page);
        ((LayoutParams) reset.getLayoutParams()).topMargin = dp(16);
        navigation(reset, t("恢复默认样式", "Reset style"), () -> {
            if (save(AiTranslationSettings::resetCommentStyle)) {
                color.setText("");
                toast(t("已恢复默认样式", "Style reset"));
            }
        });
        ui.openPage(t("评论外观", "Comment appearance"), page);
    }

    private final class CaptionStylePage extends PreviewPage {
        private final LinearLayout sample = ui.column();
        private final CaptionLines live = new CaptionLines(activity, true);
        private final CaptionLines older = new CaptionLines(activity, false);
        private final CaptionLines latest = new CaptionLines(activity, false);
        private final TextView liveTab, historyTab;
        private final LinearLayout liveFields, historyFields;
        private boolean history;

        CaptionStylePage() {
            LinearLayout tabs = new LinearLayout(activity);
            tabs.setBackground(ModSettingsActivity.rounded(palette.dark ? palette.card : 0xffe6e6e9, dp(12)));
            tabs.setPadding(dp(3), dp(3), dp(3), dp(3));
            preview.addView(tabs, new LayoutParams(-1, -2));
            liveTab = tab(tabs, t("实时字幕", "Live captions"), false);
            historyTab = tab(tabs, t("历史记录", "History"), true);
            LinearLayout scene = ui.column();
            GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xff52677c, 0xff817087, 0xffa78d80});
            gradient.setCornerRadius(dp(18));
            scene.setBackground(gradient);
            scene.setPadding(dp(12), dp(14), dp(12), dp(14));
            LayoutParams bounds = new LayoutParams(-1, -2);
            bounds.topMargin = dp(10);
            preview.addView(scene, bounds);
            scene.addView(sample, new LayoutParams(-1, -2));
            sample.addView(live);
            sample.addView(older);
            sample.addView(latest);
            older.setAlpha(CaptionLines.HISTORY_ALPHA);

            liveFields = styleFields(false);
            historyFields = styleFields(true);
            ui.header(this, t("重置", "Reset"));
            LinearLayout reset = ui.card(this);
            navigation(reset, t("恢复默认样式", "Reset style"), () -> {
                if (save(() -> AiTranslationSettings.resetCaptionStyle(history))) {
                    toast(history ? t("已恢复历史记录样式", "History style reset") : t("已恢复实时字幕样式", "Live style reset"));
                }
            });
        }

        private LinearLayout styleFields(boolean expanded) {
            LinearLayout group = ui.column();
            addView(group, new LayoutParams(-1, -2));
            java.util.function.Supplier<CaptionStyle> style = () -> AiTranslationSettings.captions().style(expanded);
            String prefix = style.get().prefix;
            String mode = AiTranslationSettings.captions().mode;
            boolean transcript = CaptionOptions.ORIGINAL.equals(mode);
            LinearLayout fields = ui.card(group);
            if (CaptionOptions.BOTH.equals(mode)) {
                number(fields, t("原文字号", "Transcript size"), prefix + "source_size", 10, 24, " sp",
                        new int[]{10, 12, 13, 14, 16, 18, 20, 24}, () -> style.get().sourceSize);
                color(fields, t("原文颜色", "Transcript color"), prefix + "source_color", CaptionStyle.SOURCE_COLOR,
                        () -> style.get().sourceColor);
            }
            number(fields, transcript ? t("字幕字号", "Caption size") : t("译文字号", "Translation size"),
                    prefix + "target_size", 10, 30, " sp", new int[]{12, 14, 15, 16, 17, 18, 20, 22, 24, 30},
                    () -> style.get().targetSize);
            color(fields, transcript ? t("字幕颜色", "Caption color") : t("译文颜色", "Translation color"),
                    prefix + "target_color", CaptionStyle.TARGET_COLOR, () -> style.get().targetColor);
            Toggle medium = ui.toggle(fields, transcript ? t("字幕加粗", "Bold captions") : t("译文加粗", "Bold translations"),
                    null, () -> style.get().medium,
                    value -> save(() -> AiTranslationSettings.setCaptionOption(prefix + "medium", value)));
            Toggle shadow = ui.toggle(fields, t("文字阴影", "Text shadow"), null, () -> style.get().shadow,
                    value -> save(() -> AiTranslationSettings.setCaptionOption(prefix + "shadow", value)));
            updates.add(() -> {
                sync(medium, style.get().medium);
                sync(shadow, style.get().shadow);
            });
            ui.header(group, t("显示", "Display"));
            LinearLayout display = ui.card(group);
            number(display, t("背景不透明度", "Background opacity"), prefix + "opacity", 0, 100, "%",
                    new int[]{0, 15, 30, 50, 55, 70, 78, 85, 100}, () -> style.get().opacity);
            if (expanded) {
                number(display, t("历史字幕数量", "Caption history"), "limit", 50, 1000, t(" 条", " lines"),
                        new int[]{50, 100, 200, 500, 1000}, () -> AiTranslationSettings.captions().limit);
            } else {
                number(display, t("字幕消失时间", "Hide captions after"), "seconds", 1, 60, t(" 秒", " s"),
                        new int[]{2, 3, 5, 8, 10, 15}, () -> AiTranslationSettings.captions().seconds);
            }
            return group;
        }

        private TextView tab(LinearLayout tabs, String title, boolean expanded) {
            TextView tab = new TextView(activity);
            tab.setText(title);
            tab.setTextSize(14);
            tab.setGravity(Gravity.CENTER);
            tab.setMinHeight(dp(38));
            tab.setOnClickListener(Safe.click("settings", v -> selectStyle(expanded)));
            tabs.addView(tab, new LayoutParams(0, -2, 1));
            return tab;
        }

        private void selectStyle(boolean expanded) {
            history = expanded;
            liveFields.setVisibility(history ? GONE : VISIBLE);
            historyFields.setVisibility(history ? VISIBLE : GONE);
            for (TextView tab : new TextView[]{liveTab, historyTab}) {
                boolean selected = (tab == historyTab) == expanded;
                tab.setSelected(selected);
                tab.setBackground(selected ? ModSettingsActivity.rounded(palette.dark ? palette.trackOff : palette.card, dp(10)) : null);
                tab.setTextColor(selected ? palette.textPrimary : palette.textSecondary);
                tab.setTypeface(selected ? Fonts.semibold(activity) : Fonts.regular(activity));
            }
            CaptionOptions options = AiTranslationSettings.captions();
            sample.setBackground(CaptionLines.background(activity, options.style(history).opacity));
            sample.setPadding(0, history ? dp(10) : 0, 0, 0);
            live.setVisibility(history ? GONE : VISIBLE);
            older.setVisibility(history ? VISIBLE : GONE);
            latest.setVisibility(history ? VISIBLE : GONE);
            if (history) {
                older.bind(options, "Emma", CaptionLines.GUESTS[0], t("Hi, everyone!", "大家好！"),
                        t("大家好！", "Hi, everyone!"), false);
            }
            (history ? latest : live).bind(options, "Alex", CaptionLines.HOST,
                    t("Welcome to my stream!", "欢迎来到我的直播间！"),
                    t("欢迎来到我的直播间！", "Welcome to my stream!"), false);
        }

        @Override void refresh() {
            super.refresh();
            selectStyle(history);
        }

        private void number(LinearLayout fields, String title, String key, int min, int max, String unit,
                            int[] choices, java.util.function.IntSupplier current) {
            option(fields, title, () -> {
                String[] values = new String[choices.length + 1];
                String[] names = new String[values.length];
                for (int i = 0; i < choices.length; i++) {
                    values[i] = Integer.toString(choices[i]);
                    names[i] = String.format(Locale.getDefault(), "%d%s", choices[i], unit);
                }
                values[choices.length] = "custom";
                names[choices.length] = t("自定义", "Custom");
                String value = Integer.toString(current.getAsInt());
                String range = min + "–" + max;
                Function<String, String> accept = numberSaver(min, max,
                        t("请输入整数 ", "Enter an integer from ") + range,
                        number -> AiTranslationSettings.setCaptionOption(key, number));
                choose(title, values, names, index(values, value) < 0 ? "custom" : value, choice -> {
                    if (choice.equals("custom")) ui.input(title + " (" + range + ")", value, InputType.TYPE_CLASS_NUMBER, accept);
                    else accept.apply(choice);
                });
            }, () -> String.format(Locale.getDefault(), "%d%s", current.getAsInt(), unit));
        }

        private void color(LinearLayout fields, String title, String key, String fallback,
                           java.util.function.Supplier<String> current) {
            option(fields, title, () -> editCaptionColor(title, key, current.get(), fallback), current);
        }
    }

    private final class QuickActionsPage extends DetailPage {
        private final Toggle manualTranslation;
        private final Toggle manualRetry;
        private final Toggle retranslation;
        private final Toggle copyTranslation;
        private final Toggle composerLanguageShortcut;
        QuickActionsPage() {
            ui.header(this, t("评论操作", "Comment actions"));
            LinearLayout fields = ui.card(this);
            manualTranslation = ui.toggle(fields, t("手动翻译", "Manual translation"),
                    t("在未译评论末尾显示翻译图标。", "Show a translate icon after untranslated comments."),
                    AiTranslationSettings::manualTranslationEnabled,
                    value -> save(() -> AiTranslationSettings.setManualTranslationEnabled(value)));
            manualRetry = ui.toggle(fields, t("手动重试", "Manual retry"),
                    t("评论翻译失败时，点击「重试」再次翻译。", "Show Retry when a comment translation fails."),
                    AiTranslationSettings::manualRetryEnabled,
                    value -> save(() -> AiTranslationSettings.setManualRetryEnabled(value)));
            retranslation = ui.toggle(fields, t("重新翻译", "Retranslate"),
                    t("在完整译文末尾显示重译图标。", "Show a retranslate icon after complete translations."),
                    AiTranslationSettings::retranslationEnabled,
                    value -> save(() -> AiTranslationSettings.setRetranslationEnabled(value)));
            copyTranslation = ui.toggle(fields, t("复制译文", "Copy translations"),
                    t("在完整译文末尾显示复制图标。", "Show a copy icon after complete translations."),
                    AiTranslationSettings::copyTranslationEnabled,
                    value -> save(() -> AiTranslationSettings.setCopyTranslationEnabled(value)));
            ui.header(this, t("输入框操作", "Composer actions"));
            composerLanguageShortcut = ui.toggle(ui.card(this), t("快捷切换目标语言", "Quick language switching"),
                    t("在输入框工具条显示目标语言入口。", "Show the target language in the composer toolbar."),
                    AiTranslationSettings::composerLanguageShortcutEnabled,
                    value -> save(() -> AiTranslationSettings.setComposerLanguageShortcutEnabled(value)));
        }

        @Override void refresh() {
            sync(manualTranslation, AiTranslationSettings.manualTranslationEnabled());
            sync(manualRetry, AiTranslationSettings.manualRetryEnabled());
            sync(retranslation, AiTranslationSettings.retranslationEnabled());
            sync(copyTranslation, AiTranslationSettings.copyTranslationEnabled());
            sync(composerLanguageShortcut, AiTranslationSettings.composerLanguageShortcutEnabled());
        }

    }

    private void editAnimationSettings() {
        DetailPage page = new DetailPage();
        page.setPadding(0, dp(8), 0, 0);
        LinearLayout master = ui.card(page);
        LinearLayout options = ui.column();
        Toggle enabled = ui.toggle(master, t("启用翻译动画", "Enable gradual reveal"),
                t("让评论和字幕译文逐字或逐段出现。", "Reveal translated comments and captions character by character or in small chunks."),
                AiTranslationSettings::animatedTranslationEnabled,
                value -> save(() -> AiTranslationSettings.setAnimatedTranslationEnabled(value)));
        page.updates.add(() -> {
            sync(enabled, AiTranslationSettings.animatedTranslationEnabled());
            options.setVisibility(enabled.checked() ? VISIBLE : GONE);
        });
        page.addView(options, new LayoutParams(-1, -2));
        ui.header(options, t("动画设置", "Animation settings"));
        LinearLayout fields = ui.card(options);
        String timing = t("显示时机", "When to reveal");
        page.option(fields, timing, () -> choose(timing, new String[]{"live", "complete"},
                new String[]{t("边接收边显示", "As text arrives"), t("完整返回后播放", "After the complete result")},
                AiTranslationSettings.revealAfterComplete() ? "complete" : "live",
                value -> save(() -> AiTranslationSettings.setRevealAfterComplete("complete".equals(value)))),
                this::revealTimingLabel);
        page.option(fields, t("播放时长", "Playback duration"), this::chooseRevealDuration,
                () -> revealDurationLabel(AiTranslationSettings.revealDurationMillis()));
        String style = t("显示方式", "Reveal style");
        page.option(fields, style, () -> choose(style, new String[]{"character", "chunks"},
                new String[]{t("逐字", "Character by character"), t("小段（默认）", "Small chunks (default)")},
                AiTranslationSettings.revealByCharacter() ? "character" : "chunks",
                value -> save(() -> AiTranslationSettings.setRevealByCharacter("character".equals(value)))),
                this::revealStyleLabel);
        ui.openPage(t("翻译动画", "Translation animation"), page);
    }

    private void chooseHistoryRecordLimit() {
        String defaultLimit = Integer.toString(AiTranslationSettings.DEFAULT_DISPLAY_RECORD_LIMIT);
        String[] values = {"100", "200", "500", defaultLimit, "custom"};
        String[] labels = {"100", "200", "500", defaultLimit + t("（默认）", " (default)"), t("自定义", "Custom")};
        String current = Integer.toString(AiTranslationSettings.displayRecordLimit());
        Function<String, String> saveLimit = numberSaver(
                AiTranslationSettings.MIN_DISPLAY_RECORD_LIMIT, AiTranslationSettings.MAX_DISPLAY_RECORD_LIMIT,
                t("请输入 100–50000 之间的整数", "Enter a whole number from 100 to 50000"),
                AiTranslationSettings::setDisplayRecordLimit);
        choose(t("保留数量", "Record limit"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) {
                        saveLimit.apply(value);
                        return;
                    }
                    ui.input(t("自定义保留数量（100–50000）", "Custom record limit (100–50000)"),
                            Integer.toString(AiTranslationSettings.displayRecordLimit()), InputType.TYPE_CLASS_NUMBER, saveLimit);
                });
    }

    private void chooseRevealDuration() {
        String[] values = {"300", "600", "1200", "custom"};
        String[] labels = {revealDurationLabel(300), revealDurationLabel(600) + t("（默认）", " (default)"),
                revealDurationLabel(1200), t("自定义", "Custom")};
        String current = Integer.toString(AiTranslationSettings.revealDurationMillis());
        Function<String, String> saveDuration = numberSaver(
                AiTranslationSettings.MIN_REVEAL_DURATION_MILLIS, AiTranslationSettings.MAX_REVEAL_DURATION_MILLIS,
                t("请输入 100–5000 之间的整数毫秒数", "Enter a whole number from 100 to 5000 ms"),
                AiTranslationSettings::setRevealDurationMillis);
        choose(t("播放时长", "Playback duration"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) {
                        saveDuration.apply(value);
                        return;
                    }
                    ui.input(t("自定义播放时长（100–5000 毫秒）", "Custom playback duration (100–5000 ms)"),
                            Integer.toString(AiTranslationSettings.revealDurationMillis()), InputType.TYPE_CLASS_NUMBER, saveDuration);
                });
    }

    private Function<String, String> numberSaver(int min, int max, String invalid, IntConsumer setter) {
        return text -> {
            int value;
            try { value = Integer.parseInt(text); }
            catch (NumberFormatException error) { return invalid; }
            if (value < min || value > max || !text.matches("[0-9]+")) return invalid;
            if (!save(() -> setter.accept(value))) return t("无法保存设置", "Could not save settings");
            return null;
        };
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
                String label = ui.languageLabel(code);
                return label.equals(code) ? Locale.forLanguageTag(code)
                        .getDisplayLanguage(chinese ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH) : label;
        }
    }

    private void chooseExcludedLanguages() {
        LinearLayout content = ui.sheetColumn();
        heading(content, t("不翻译语言", "Languages to skip"));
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
        EditText customLanguages = ui.field(list, t("自定义语言", "Custom languages"), String.join(", ", custom), false, false);
        customLanguages.setHint(t("如 th, it；用逗号或空格分隔", "e.g. th, it; separate with commas or spaces"));
        customLanguages.setContentDescription(t("自定义语言，输入语言代码，用逗号或空格分隔", "Custom languages. Enter language codes separated by commas or spaces"));
        customLanguages.setFilters(new InputFilter[]{new InputFilter.LengthFilter(512)});
        content.addView(ui.capped(list));
        ui.button(content, t("保存", "Save"), () -> {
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
                    ui.input(t("自定义超时时间（5–120 秒）", "Custom timeout (5–120 seconds)"),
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
        LinearLayout page = ui.column();
        page.setPadding(0, dp(8), 0, 0);
        LinearLayout fields = ui.card(page);
        EditText prompt = ui.field(fields, t("提示词内容", "Prompt text"), AiTranslationSettings.promptTemplate(), false, true);
        prompt.setMinLines(8);
        prompt.setMaxLines(18);
        prompt.setGravity(Gravity.TOP | Gravity.START);
        prompt.setFilters(new InputFilter[]{new InputFilter.LengthFilter(AiTranslationSettings.MAX_PROMPT_LENGTH)});
        prompt.setHint(t("留空使用默认提示词", "Leave blank for the default prompt"));
        navigation(fields, t("恢复默认提示词", "Restore default prompt"), () -> {
            prompt.setText(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE);
            prompt.setError(null);
        });
        ui.button(page, t("保存", "Save"), () -> {
            if (save(() -> AiTranslationSettings.setPromptTemplate(prompt.getText().toString()))) ui.closePage();
        });
        ui.openPage(t("翻译提示词", "Translation prompt"), page);
    }

    private void editCaptionColor(String title, String key, String current, String fallback) {
        LinearLayout page = ui.column();
        page.setPadding(0, dp(8), 0, 0);
        TextView preview = note(page, t("字幕预览：欢迎来到我的直播间！", "Caption preview: Welcome to my stream!"));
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
        ui.header(fields, title);
        // Captions store the resolved HEX, but the picker represents Default with an empty override.
        String override = current.equals(fallback) ? "" : current;
        EditText hex = addColorControls(fields, override, fallback, preview::setTextColor, null);
        ui.button(page, t("保存", "Save"), () -> {
            String normalized;
            try { normalized = TranslationAppearance.normalizeColor(hex.getText().toString()); }
            catch (IllegalArgumentException error) {
                hex.setError(t("请输入 #RRGGBB 格式的颜色", "Enter a color in #RRGGBB format"));
                hex.requestFocus();
                return;
            }
            String value = normalized.isEmpty() ? fallback : normalized;
            if (save(() -> AiTranslationSettings.setCaptionOption(key, value))) ui.closePage();
        });
        ui.openPage(title, page);
    }

    private EditText addColorControls(LinearLayout fields, String current, String fallback,
                                      IntConsumer preview, Consumer<String> autoSave) {
        EditText hex = ui.field(fields, t("自定义 HEX 颜色", "Custom HEX color"), current, false, false);
        hex.setHint("#RRGGBB");
        // Let an eight-digit pasted color remain visible so validation can reject it,
        // rather than silently truncating it into a different, apparently valid color.
        hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        ColorPicker picker = new ColorPicker(color -> hex.setText(String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF)));
        fields.addView(picker, new LayoutParams(-1, -2));
        LinearLayout choices = ui.column();
        fields.addView(choices, new LayoutParams(-1, -2));
        choices.setPadding(dp(6), dp(6), dp(6), dp(6));
        String[] colors = {"", "#76E4BC", "#FFD166", "#FF9FC9", "#FFFFFF", "#C4B5FD"};
        String[] names = {fallback.isEmpty() ? t("默认（浅蓝）", "Default (light blue)") : t("默认", "Default"), t("薄荷绿", "Mint green"),
                t("暖黄", "Warm yellow"), t("粉色", "Pink"), t("白色", "White"), t("淡紫", "Lavender")};
        TextView[] presets = new TextView[colors.length];
        for (int start = 0; start < colors.length; start += 3) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(HORIZONTAL);
            choices.addView(row, new LayoutParams(-1, -2));
            for (int index = start; index < Math.min(start + 3, colors.length); index++) {
                String color = colors[index];
                TextView preset = colorPreset(names[index], TranslationAppearance.resolveColor(color.isEmpty() ? fallback : color), () -> hex.setText(color));
                LayoutParams params = new LayoutParams(0, -1, 1);
                params.setMargins(dp(4), dp(4), dp(4), dp(4));
                row.addView(preset, params);
                presets[index] = preset;
            }
        }
        Runnable refreshPreview = () -> {
            String normalized;
            try { normalized = TranslationAppearance.normalizeColor(hex.getText().toString()); }
            catch (IllegalArgumentException error) {
                if (autoSave != null) hex.setError(t("请输入 #RRGGBB 格式的颜色", "Enter a color in #RRGGBB format"));
                return;
            }
            hex.setError(null);
            int color = TranslationAppearance.resolveColor(normalized.isEmpty() ? fallback : normalized);
            preview.accept(color);
            if (autoSave != null && !picker.tracking) autoSave.accept(normalized);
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
        if (autoSave != null) picker.onRelease = refreshPreview;
        hex.addTextChangedListener(watcher(refreshPreview));
        refreshPreview.run();
        return hex;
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
        private boolean updating, tracking;
        private Runnable onRelease;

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
                        tracking = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    @Override public void onStopTrackingTouch(SeekBar seekBar) {
                        tracking = false;
                        getParent().requestDisallowInterceptTouchEvent(false);
                        if (onRelease != null) onRelease.run();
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

    private void choose(String title, String[] values, String[] labels, String selected, Consumer<String> pick) {
        LinearLayout content = ui.sheetColumn();
        heading(content, title);
        LinearLayout list = ui.sheetColumn();
        for (int i = 0; i < values.length; i++) {
            String value = values[i];
            ui.choice(list, labels[i], value.equals(selected), () -> {
                ui.closeSheet();
                pick.accept(value);
            });
        }
        content.addView(ui.capped(list));
        ui.openSheet(content);
    }

    private void edit(AiTranslationSettings.Profile previous, boolean speech) {
        Draft draft = new Draft(previous);
        LinearLayout page = ui.column();
        page.setPadding(0, dp(8), 0, 0);
        LinearLayout fields = ui.card(page);
        EditText name = ui.field(fields, t("配置名称", "Configuration name"), draft.name, false, false);
        TextView protocol = speech ? null : navigation(fields, t("接口协议", "Protocol"), () -> { });
        if (protocol != null) protocol.setText(protocolName(draft.protocol));
        if (!speech) ui.toggle(fields, t("流式传输", "Streaming"),
                t("配合“边接收边显示”，更早看到译文。", "See translations sooner with As text arrives."),
                () -> draft.streamingEnabled, value -> draft.streamingEnabled = value);
        EditText url = ui.field(fields, t("API 地址", "API URL"), draft.url, false, false);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText key = ui.field(fields, "API Key", "", true, false);
        if (previous != null && !previous.apiKey.isEmpty()) {
            key.setHint(t("留空沿用已保存密钥", "Leave blank to keep the saved key"));
            Runnable updateKeyHint = () -> key.setHint(previous.protocol.equals(draft.protocol)
                    && previous.baseUrl.equals(url.getText().toString().trim())
                    ? t("留空沿用已保存密钥", "Leave blank to keep the saved key")
                    : t("请重新填写 API Key", "Re-enter the API key"));
            url.addTextChangedListener(watcher(updateKeyHint));
            if (protocol != null) protocol.addTextChangedListener(watcher(updateKeyHint));
        }
        TextView model = speech ? null : navigation(fields, t("模型", "Model"), () -> { });
        EditText speechModel = speech
                ? ui.field(fields, t("语音识别模型 ID", "Speech recognition model ID"), draft.model, false, false)
                : null;
        if (speechModel != null) speechModel.setHint(t("填写服务商支持的语音转文字模型", "Enter a speech-to-text model supported by your provider"));
        if (model != null) model.setText(draft.model.isEmpty() ? t("选择", "Select") : draft.model);
        EditText ua = ui.field(fields, "User-Agent", draft.ua, false, false);
        ua.setHint(t("默认", "Default"));
        Runnable sync = () -> {
            draft.name = name.getText().toString().trim();
            draft.url = url.getText().toString().trim();
            draft.key = key.getText().toString().trim();
            draft.ua = ua.getText().toString().trim();
            if (speechModel != null) draft.model = speechModel.getText().toString().trim();
        };
        if (protocol != null) ((View) protocol.getParent()).setOnClickListener(Safe.click("settings", view ->
                choose(t("接口协议", "Protocol"), PROTOCOLS, PROTOCOL_NAMES, draft.protocol, value -> {
                    sync.run();
                    int before = index(PROTOCOLS, draft.protocol);
                    if (before >= 0 && draft.url.equals(DEFAULT_URLS[before])) url.setText(DEFAULT_URLS[index(PROTOCOLS, value)]);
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
            ui.button(page, t("保存", "Save"), () -> {
                sync.run();
                if (!validSpeechUrl(draft, url) || !validateDraft(draft, name, ua, url, key)) return;
                if (save(() -> AiTranslationSettings.saveSpeech(draft.profile()))) ui.closePage();
            });
        } else {
            translationOptions(page, draft, sync, name, ua, url, key);
        }
        ui.openPage(previous == null ? t("添加模型配置", "Add configuration") : t("编辑模型配置", "Edit configuration"), page);
    }

    private boolean validSpeechUrl(Draft draft, EditText url) {
        try {
            draft.url = AiTranslationSettings.normalizeSpeechBaseUrl(draft.url);
            return true;
        } catch (IllegalArgumentException error) {
            url.setError(t("请输入有效的语音 API 地址", "Enter a valid speech API URL"));
            return false;
        }
    }

    private void translationOptions(LinearLayout page, Draft draft, Runnable sync, EditText name,
                                    EditText ua, EditText url, EditText key) {
        ui.header(page, t("思考设置", "Thinking"));
        LinearLayout thinking = ui.card(page);
        LinearLayout options = ui.column();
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
                    if ("custom".equals(value)) ui.input(t("自定义思考强度", "Custom thinking effort"), draft.custom,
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
        LinearLayout jsonFields = ui.column();
        EditText onJson = ui.field(jsonFields, t("启用参数 JSON", "Enabled parameters JSON"), draft.enabledJson, false, true);
        EditText offJson = ui.field(jsonFields, t("关闭参数 JSON", "Disabled parameters JSON"), draft.disabledJson, false, true);
        thinking.addView(jsonFields);
        jsonFields.setVisibility("custom_json".equals(draft.format) ? VISIBLE : GONE);
        ((View) format.getParent()).setOnClickListener(Safe.click("settings", view ->
                choose(t("思考参数格式", "Thinking parameter format"), FORMATS, formatNames(), draft.format, value -> {
                    draft.format = value;
                    format.setText(formatName(value));
                    jsonFields.setVisibility("custom_json".equals(value) ? VISIBLE : GONE);
                })));
        ui.button(page, t("保存", "Save"), () -> {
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
            if (validateDraft(draft, name, ua, url, key)
                    && save(() -> AiTranslationSettings.save(draft.profile()))) ui.closePage();
        });
    }

    private boolean validateDraft(Draft draft, EditText name, EditText ua, EditText url, EditText key) {
        if (draft.name.isEmpty()) { name.setError(t("请输入名称", "Enter a name")); return false; }
        if (draft.model.isEmpty()) { toast(t("请选择或输入模型", "Select or enter a model")); return false; }
        if (draft.ua.length() > 256 || draft.ua.chars().anyMatch(Character::isISOControl)) {
            ua.setError(t("User-Agent 最多 256 个字符，不能含控制字符", "Use at most 256 characters without control characters"));
            return false;
        }
        try { AiTranslationClient.endpoint(draft.profile()); }
        catch (IllegalArgumentException error) { url.setError(t("请输入有效的 HTTP(S) 地址", "Enter a valid HTTP(S) URL")); return false; }
        if (!isOpenAi(draft.protocol) && draft.apiKey().isEmpty()) { key.setError(t("请输入 API Key", "Enter an API key")); return false; }
        return true;
    }

    private void models(Draft draft, Consumer<String> select) {
        LinearLayout content = ui.sheetColumn();
        heading(content, t("选择模型", "Select a model"));
        EditText search = ui.searchBox(content);
        search.setHint(t("搜索模型", "Search models"));
        LinearLayout list = ui.sheetColumn();
        TextView status = note(list, t("正在获取模型…", "Fetching models…"));
        content.addView(ui.capped(list));
        navigation(content, t("自定义模型 ID", "Custom model ID"), () -> ui.input(t("自定义模型 ID", "Custom model ID"),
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
                    ui.choice(list, id, id.equals(draft.model), () -> {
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

    private void profileMenu(AiTranslationSettings.Profile profile, boolean speech) {
        LinearLayout content = ui.sheetColumn();
        heading(content, profile.name);
        if (speech) {
            action(content, t("用于语音识别", "Use for transcription"), () -> save(() -> AiTranslationSettings.selectSpeech(profile.id)));
        } else {
            action(content, t("用于评论翻译", "Use for comments"), () -> save(() -> AiTranslationSettings.select(profile.id, false)));
            action(content, t("用于输入框翻译", "Use for composer translation"), () -> save(() -> AiTranslationSettings.select(profile.id, true)));
            action(content, t("用于字幕翻译", "Use for captions"), () -> save(() -> AiTranslationSettings.selectCaption(profile.id)));
        }
        action(content, t("编辑", "Edit"), () -> edit(profile, speech));
        String testTitle = speech ? t("测试语音识别", "Test speech recognition") : t("测试翻译", "Test translation");
        action(content, testTitle, () -> test(profile, speech, testTitle));
        action(content, t("删除", "Delete"), () -> {
            LinearLayout confirm = ui.sheetColumn();
            heading(confirm, t("删除配置？", "Delete configuration?"));
            note(confirm, profile.name);
            ui.button(confirm, t("删除", "Delete"), () -> {
                if (save(() -> {
                    if (speech) AiTranslationSettings.deleteSpeech(profile.id);
                    else AiTranslationSettings.delete(profile.id);
                })) ui.closeSheet();
            });
            ui.openSheet(confirm);
        });
        ui.openSheet(content);
    }

    private void test(AiTranslationSettings.Profile profile, boolean speech, String title) {
        LinearLayout content = ui.sheetColumn();
        heading(content, title);
        if (speech) note(content, t("内置测试语音  Hello everyone.", "Test audio  Hello everyone."));
        TextView result = note(content, speech ? t("正在识别…", "Transcribing…") : t("正在请求翻译…", "Requesting a translation…"));
        result.setTextIsSelectable(true);
        ui.openSheet(content);
        long start = android.os.SystemClock.elapsedRealtime();
        LiveTranslation.Callback completed = (value, error) -> {
            long elapsed = android.os.SystemClock.elapsedRealtime() - start;
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || !content.isAttachedToWindow()) return;
                if (error != null) {
                    result.setText(speech ? LiveSpeechClient.failure(error, chinese) : requestError(error, false));
                    return;
                }
                String answer = speech ? t("识别结果  ", "Transcript  ") + value : value;
                result.setText(String.format(Locale.ROOT, t("%s\n\n响应耗时  %.2f 秒", "%s\n\nResponse time  %.2f s"),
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

    /** Additional maintenance and project information kept separate from live controls. */
    private void editAbout() {
        LinearLayout page = ui.column();
        page.setPadding(0, dp(8), 0, 0);
        LinearLayout about = ui.card(page);
        ui.navigation(about, t("版本", "Version"),
                "v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", null);
        navigation(about, t("项目 GitHub", "Project GitHub"), this::openGitHub);

        ui.openPage(t("关于", "About"), page);
    }

    void showFeatureStatus(Map<FeatureStatus, FeatureStatus.Evidence> results) {
        LinearLayout page = ui.column();
        String host = activity.getPackageName();
        try {
            host += " " + activity.getPackageManager().getPackageInfo(host, 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        if (Module.targets(activity.getPackageName())) host = host.replace(activity.getPackageName(), "TikTok");
        else host = "Debug";
        note(page, host + " · " + t("模块 ", "Module ") + BuildConfig.VERSION_NAME);
        LinearLayout card = ui.card(page);
        for (FeatureStatus.Group group : FeatureStatus.Group.values()) {
            FeatureStatus issue = group.issue(results);
            String reason = issue == null ? null : statusReason(issue, results.get(issue));
            statusRow(card, t(group.zh, group.en), group.state(results), reason);
        }
        ui.openPage(t("功能状态", "Feature status"), page);
    }

    private String statusReason(FeatureStatus issue, FeatureStatus.Evidence evidence) {
        switch (issue) {
            case CHAT: return t("无法读取普通评论", "Unable to read comments");
            case PIN: return t("置顶评论翻译不可用", "Pinned comments can't be translated");
            case COMPOSER: return t("无法连接直播输入框", "Unable to access the comment editor");
            case DRAFT:
                return evidence == FeatureStatus.Evidence.NO_SEND
                        ? t("无法确认草稿是否已发送", "Unable to confirm when a draft is sent")
                        : t("草稿恢复不可用", "Draft restoration unavailable");
            case STREAM:
                if (evidence == FeatureStatus.Evidence.NO_STREAM) {
                    return t("当前直播间暂无可用音轨", "No audio track available in this room");
                }
                if (evidence == FeatureStatus.Evidence.AMBIGUOUS) {
                    return t("无法确定当前直播音轨", "Unable to identify the current audio track");
                }
                return t("无法获取直播间音频", "Unable to access LIVE audio");
            case SPEAKER: return t("说话人识别受限", "Speaker detection is limited");
            case GUEST: return t("部分嘉宾暂用麦位代号", "Some guests are shown by seat");
            default: return t("字幕显示不可用", "Caption display unavailable");
        }
    }

    private void statusRow(LinearLayout card, String title, FeatureStatus.State state, String reason) {
        LinearLayout row = ui.row(card);
        row.setClickable(false);
        row.setFocusable(false);
        row.setBackground(null);
        ui.texts(row, title, reason);
        TextView value = new TextView(activity);
        value.setText(t(state.zh, state.en));
        value.setTypeface(Fonts.regular(activity));
        value.setFontVariationSettings("'wght' 500");
        value.setTextSize(13);
        value.setIncludeFontPadding(false);
        value.setGravity(Gravity.CENTER);
        value.setMinHeight(dp(25));
        int color;
        switch (state) {
            case READY: color = palette.dark ? 0xff82baff : 0xff1d5fba; break;
            case OK: color = palette.dark ? 0xff5dd5a0 : 0xff08764b; break;
            case LIMITED: color = palette.dark ? 0xffffbe61 : 0xff975400; break;
            case MISSING: color = palette.dark ? 0xffff858b : 0xffb52b38; break;
            default: color = palette.dark ? 0xffa2a6af : 0xff696d76; break;
        }
        value.setTextColor(color);
        GradientDrawable badge = ModSettingsActivity.rounded(color, dp(7));
        badge.setAlpha(Math.round(255 * 0.09f));
        value.setBackground(badge);
        value.setPadding(dp(9), dp(3), dp(9), dp(3));
        LayoutParams params = new LayoutParams(-2, -2);
        params.setMarginStart(dp(12));
        row.addView(value, params);
    }

    private void editBackup() {
        LinearLayout page = ui.column();
        ui.header(page, t("设置备份", "Settings backup"));
        LinearLayout backup = ui.card(page);
        navigation(backup, t("导出设置", "Export settings"), this::confirmExport);
        navigation(backup, t("导入设置", "Import settings"), this::confirmImport);

        ui.header(page, t("重置", "Reset"));
        LinearLayout danger = ui.card(page);
        navigation(danger, t("重置所有设置", "Reset all settings"), this::confirmReset);
        ui.openPage(t("备份与恢复", "Backup and restore"), page);
    }

    private void confirmExport() {
        LinearLayout content = ui.sheetColumn();
        heading(content, t("导出设置", "Export settings"));
        note(content, t("导出文件包含明文 API Key，请勿分享。", "The export contains API keys in plain text. Do not share it."));
        ui.button(content, t("导出", "Export"), () -> {
            ui.closeSheet();
            activity.exportTranslationSettings();
        });
        navigation(content, t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    private void confirmImport() {
        LinearLayout content = ui.sheetColumn();
        heading(content, t("导入设置", "Import settings"));
        note(content, t("将覆盖全部设置及 API Key。", "This replaces all settings and API keys."));
        ui.button(content, t("选择 JSON 文件", "Choose JSON file"), () -> {
            ui.closeSheet();
            activity.importTranslationSettings();
        });
        navigation(content, t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    private void confirmReset() {
        LinearLayout content = ui.sheetColumn();
        heading(content, t("重置所有设置？", "Reset all settings?"));
        note(content, t("删除全部配置和 API Key，无法撤销。", "Delete all configurations and API keys. This cannot be undone."));
        ui.button(content, t("重置全部设置", "Reset all settings"), () -> {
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

    private void heading(LinearLayout parent, String title) { ui.heading(parent, title); }

    private TextView note(LinearLayout parent, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(palette.textSecondary);
        view.setTextSize(13.5f);
        view.setTypeface(Fonts.regular(activity));
        view.setPadding(dp(20), dp(8), dp(20), dp(12));
        parent.addView(view, new LayoutParams(-1, -2));
        return view;
    }

    private void action(LinearLayout parent, String label, Runnable action) {
        navigation(parent, label, () -> {
            ui.closeSheet();
            action.run();
        });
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
            String guidance = failure.guidance(chinese);
            if (guidance != null) return status == 0 ? guidance : guidance + " (HTTP " + status + ")";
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
