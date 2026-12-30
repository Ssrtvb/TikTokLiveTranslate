package com.ssrtvb.tiktoklivetranslate.settings;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.ssrtvb.tiktoklivetranslate.BuildConfig;
import com.ssrtvb.tiktoklivetranslate.ModSettingsActivity;
import com.ssrtvb.tiktoklivetranslate.compat.FeatureStatus;
import com.ssrtvb.tiktoklivetranslate.ui.Fonts;
import com.ssrtvb.tiktoklivetranslate.ui.Palette;
import com.ssrtvb.tiktoklivetranslate.ui.Toggle;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

/** Translation controls share the host's rows, typography, navigation and bottom sheets. */
@android.annotation.SuppressLint("ViewConstructor")
public final class LiveTranslationSettingsPage extends LinearLayout {
    final ModSettingsActivity activity;
    final ModSettingsActivity.TranslationUi ui;
    final Palette palette;
    final boolean chinese;
    final TranslationModelPages modelPages;
    final TranslationDisplayPages displayPages;
    private final TranslationOptionsPages optionsPages;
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

    public static String title(Locale locale) {
        return "zh".equals(locale.getLanguage()) ? "直播翻译" : "LIVE translation";
    }

    public static View create(ModSettingsActivity activity, Palette palette, Locale locale) {
        AiTranslationSettings.init(activity.getApplicationContext());
        return new LiveTranslationSettingsPage(activity, palette, locale);
    }

    private LiveTranslationSettingsPage(ModSettingsActivity activity, Palette palette, Locale locale) {
        super(activity);
        this.activity = activity;
        ui = activity.translationUi();
        this.palette = palette;
        chinese = "zh".equals(locale.getLanguage());
        modelPages = new TranslationModelPages(this);
        displayPages = new TranslationDisplayPages(this);
        optionsPages = new TranslationOptionsPages(this);
        TranslationMaintenancePages maintenance = new TranslationMaintenancePages(this);

        setOrientation(VERTICAL);
        ui.header(this, t("翻译功能", "Translation"));
        LinearLayout functions = ui.card(this);
        receive = new Toggle(activity, palette);
        send = new Toggle(activity, palette);
        captions = new Toggle(activity, palette);
        receiveStatus = ui.feature(functions, t("评论翻译", "Comments"), () -> optionsPages.editTranslation(false), receive,
                value -> save(() -> AiTranslationSettings.setReceiveEnabled(value)));
        sendStatus = ui.feature(functions, t("输入框翻译", "Composer"), () -> optionsPages.editTranslation(true), send,
                value -> save(() -> AiTranslationSettings.setSendEnabled(value)));
        captionStatus = ui.feature(functions, t("直播音频字幕", "LIVE captions"), optionsPages::editAudioCaptions, captions,
                value -> save(() -> AiTranslationSettings.setAudioCaptionsEnabled(value)));

        ui.header(this, t("显示与交互", "Display and interaction"));
        LinearLayout display = ui.card(this);
        navigation(display, t("评论外观", "Comment appearance"), displayPages::editCommentStyle);
        animatedTranslation = navigation(display, t("翻译动画", "Translation animation"), displayPages::editAnimationSettings);
        quickStatus = navigation(display, t("快捷功能", "Quick actions"), displayPages::editQuickActions);

        ui.header(this, t("模型与服务", "Models and services"));
        LinearLayout services = ui.card(this);
        modelCount = navigation(services, t("翻译模型", "Translation models"), () -> modelPages.editModels(false));
        speechCount = navigation(services, t("语音识别模型", "Speech models"), () -> modelPages.editModels(true));
        navigation(services, t("高级设置", "Advanced settings"), optionsPages::editAdvanced);

        ui.header(this, t("其他", "Other"));
        LinearLayout other = ui.card(this);
        navigation(other, t("功能状态", "Feature status"), () -> showFeatureStatus(FeatureStatus.snapshot()));
        navigation(other, t("用量统计", "Usage"), () -> new ApiUsagePage(this).show());
        navigation(other, t("备份与恢复", "Backup and restore"), maintenance::editBackup);
        navigation(other, t("关于", "About"), maintenance::editAbout).setText(BuildConfig.VERSION_NAME);
        refresh();
    }

    void showFeatureStatus(Map<FeatureStatus, FeatureStatus.Evidence> results) {
        new TranslationFeatureStatusPage(this).show(results);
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
        captionStatus.setText(captions.checked() ? optionsPages.captionLabel() : off);
        animatedTranslation.setText(AiTranslationSettings.animatedTranslationEnabled() ? displayPages.revealStyleLabel() : off);
        int enabled = (AiTranslationSettings.manualTranslationEnabled() ? 1 : 0)
                + (AiTranslationSettings.manualRetryEnabled() ? 1 : 0)
                + (AiTranslationSettings.retranslationEnabled() ? 1 : 0)
                + (AiTranslationSettings.copyTranslationEnabled() ? 1 : 0)
                + (AiTranslationSettings.replySuggestionEnabled() ? 1 : 0)
                + (AiTranslationSettings.backTranslationEnabled() ? 1 : 0)
                + (AiTranslationSettings.quickToneEnabled() ? 1 : 0)
                + (AiTranslationSettings.composerLanguageShortcutEnabled() ? 1 : 0);
        quickStatus.setText(String.format(Locale.ROOT, t("%d 项开启", "%d on"), enabled));
        String count = t("%d 个", "%d");
        modelCount.setText(String.format(Locale.ROOT, count, AiTranslationSettings.profiles().size()));
        speechCount.setText(String.format(Locale.ROOT, count, AiTranslationSettings.speechProfiles().size()));
        for (DetailPage page : details) page.refresh();
    }

    static void sync(Toggle toggle, boolean checked) {
        if (toggle.checked() != checked) toggle.setChecked(checked, false);
    }

    // Only attached pages take part in the root's existing settings listener.
    static class DetailPage extends LinearLayout {
        private final LiveTranslationSettingsPage owner;
        final List<Runnable> updates = new ArrayList<>();

        DetailPage(LiveTranslationSettingsPage owner) {
            super(owner.activity);
            this.owner = owner;
            setOrientation(VERTICAL);
            setPadding(0, 0, 0, owner.dp(4));
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            owner.details.add(this);
            refresh();
        }

        @Override protected void onDetachedFromWindow() {
            owner.details.remove(this);
            super.onDetachedFromWindow();
        }

        void refresh() {
            for (Runnable update : updates) update.run();
        }

        TextView option(LinearLayout card, String title, Runnable open, java.util.function.Supplier<String> value) {
            TextView label = owner.navigation(card, title, open);
            updates.add(() -> label.setText(value.get()));
            return label;
        }
    }

    TextView navigation(LinearLayout parent, String title, Runnable action) {
        return ui.navigation(parent, title, null, view -> action.run());
    }

    TextView note(LinearLayout parent, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(palette.textSecondary);
        view.setTextSize(13.5f);
        view.setTypeface(Fonts.regular(activity));
        view.setPadding(dp(20), dp(8), dp(20), dp(12));
        parent.addView(view, new LayoutParams(-1, -2));
        return view;
    }

    void choose(String title, String[] values, String[] labels, String selected, Consumer<String> pick) {
        choose(title, null, values, labels, selected, pick);
    }

    void choose(String title, String description, String[] values, String[] labels, String selected, Consumer<String> pick) {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, title);
        if (description != null) note(content, description);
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

    Function<String, String> numberSaver(int min, int max, String invalid, IntConsumer setter) {
        return text -> {
            int value;
            try { value = Integer.parseInt(text); }
            catch (NumberFormatException error) { return invalid; }
            if (value < min || value > max || !text.matches("[0-9]+")) return invalid;
            if (!save(() -> setter.accept(value))) return t("无法保存设置", "Could not save settings");
            return null;
        };
    }

    boolean save(Runnable action) {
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

    void toast(String value) { Toast.makeText(activity, value, Toast.LENGTH_LONG).show(); }

    static int index(String[] values, String value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) return i;
        }
        return -1;
    }

    static TextWatcher watcher(Runnable action) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { action.run(); }
        };
    }

    String t(String zh, String en) { return chinese ? zh : en; }
    int dp(float value) { return activity.dp(value); }
}
