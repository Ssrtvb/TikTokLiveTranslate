package com.ssrtvb.tiktoklivetranslate.settings;

import android.widget.LinearLayout;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.Profile;

import java.util.List;

/** A blank choice disables failover. Credentials stay in the existing model profiles. */
@android.annotation.SuppressLint("ViewConstructor") // Programmatic page bound to its settings host.
final class FallbackModelsPage extends LiveTranslationSettingsPage.DetailPage {
    private final LiveTranslationSettingsPage host;

    FallbackModelsPage(LiveTranslationSettingsPage host) {
        super(host);
        this.host = host;
        host.ui.header(this, host.t("故障切换", "Failover"));
        LinearLayout models = host.ui.card(this);
        addModel(models, false, host.t("文字翻译", "Text translation"));
        addModel(models, true, host.t("语音识别", "Speech recognition"));
        host.note(this, host.t("主模型连续两次临时失败后，使用备用模型 60 秒。限流时优先按服务端指定的时间等待。主备相同时跳过切换。",
                "After two temporary failures, use the fallback for 60 seconds. Rate limits follow the service’s wait time. Identical models are skipped."));
    }

    void show() { host.ui.openPage(host.t("备用模型", "Fallback models"), this); }

    private void addModel(LinearLayout parent, boolean speech, String title) {
        String off = host.t("已关闭", "Off");
        option(parent, title, () -> {
            List<Profile> profiles = speech ? AiTranslationSettings.speechProfiles() : AiTranslationSettings.profiles();
            if (profiles.isEmpty()) {
                host.modelPages.editModels(speech);
                return;
            }
            Profile selected = AiTranslationSettings.fallback(speech);
            host.modelPages.chooseProfile(title, profiles, selected == null ? "" : selected.id, off, id -> {
                if (speech && !id.isEmpty() && (selected == null || !id.equals(selected.id))) confirmAudio(id);
                else AiTranslationSettings.setFallback(speech, id);
            });
        }, () -> {
            Profile selected = AiTranslationSettings.fallback(speech);
            return selected == null ? off : selected.name;
        });
    }

    private void confirmAudio(String id) {
        LinearLayout sheet = host.ui.sheetColumn();
        host.ui.heading(sheet, host.t("启用备用语音识别？", "Enable speech fallback?"));
        host.note(sheet, host.t("主服务不可用时，直播音频片段会发送到所选备用语音服务。",
                "When the primary service is unavailable, live audio clips will be sent to the selected fallback service."));
        host.ui.button(sheet, host.t("启用", "Enable"), () -> {
            if (host.save(() -> AiTranslationSettings.setFallback(true, id))) host.ui.closeSheet();
        });
        host.ui.openSheet(sheet);
    }
}
