package com.ssrtvb.tiktoklivetranslate.settings;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.Profile;
import com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.DetailPage;

import java.util.List;

/** Each translation page edits the same text fallback. Speech has its own consent and profile. */
final class FallbackModelRow {
    private final LiveTranslationSettingsPage host;

    FallbackModelRow(LiveTranslationSettingsPage host) {
        this.host = host;
    }

    TextView addTo(DetailPage page, LinearLayout parent, boolean speech) {
        String title = speech ? host.t("备用语音模型", "Speech fallback") : host.t("备用翻译模型", "Translation fallback");
        String off = host.t("已关闭", "Off");
        return page.option(parent, title, () -> {
            List<Profile> profiles = speech ? AiTranslationSettings.speechProfiles() : AiTranslationSettings.profiles();
            if (profiles.isEmpty()) {
                host.modelPages.editModels(speech);
                return;
            }
            Profile selected = AiTranslationSettings.fallback(speech);
            String currentId = selected == null ? "" : selected.id;
            host.modelPages.chooseProfile(title, profiles, currentId, off, description(speech), id -> {
                if (speech && !id.isEmpty() && !id.equals(currentId)) {
                    confirmAudio(id);
                } else {
                    AiTranslationSettings.setFallback(speech, id);
                }
            });
        }, () -> {
            Profile selected = AiTranslationSettings.fallback(speech);
            return selected == null ? off : selected.name;
        });
    }

    private String description(boolean speech) {
        String rules = host.t("主模型连续两次出现临时故障时，改用备用模型 60 秒。主备相同时跳过切换，限流时按服务端要求等待。",
                "After two temporary failures, switch for 60 seconds. Identical models are skipped. Rate limits follow the service’s wait time.");
        if (speech) return rules;
        return host.t("评论、输入框、回译和字幕翻译共用此设置。\n",
                "Shared by comments, drafts, back translations and captions.\n") + rules;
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
