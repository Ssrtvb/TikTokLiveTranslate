package com.ssrtvb.tiktoklivetranslate.composer;

import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.comment.TranslationHistory;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage;
import com.ssrtvb.tiktoklivetranslate.translation.LiveTranslationLanguagePolicy;

/** Immutable request parameters, including cache boundaries for one-shot instructions. */
final class DraftTranslation {
    final AiTranslationSettings.Profile profile;
    final String target, tone;
    final ApiUsage.Source source;
    final ApiUsage.Delivery delivery;
    final TranslationHistory.ContentKey key;

    DraftTranslation(AiTranslationSettings.Profile profile, String body, String target, String tone,
                     ApiUsage.Source source) {
        this.profile = profile;
        this.target = target;
        this.tone = tone;
        this.source = source;
        // Ordinary drafts and comments intentionally share results when their prompts match.
        String instruction = source == ApiUsage.Source.BACK_TRANSLATION ? "back" : tone.isEmpty() ? "" : "tone:" + tone;
        key = LiveTranslation.contentKey(LiveTranslation.currentRoomId(), profile, target, body, instruction);
        delivery = ApiUsage.delivery(source);
    }

    static DraftTranslation reverse(AiTranslationSettings.Profile profile, String original, String translated) {
        String detected = LiveTranslationLanguagePolicy.detectedLanguage(original);
        String language = detected.isEmpty() ? AiTranslationSettings.receiveLanguage() : detected;
        return new DraftTranslation(profile, translated, language, "", ApiUsage.Source.BACK_TRANSLATION);
    }

    boolean available() {
        AiTranslationSettings.Profile active = AiTranslationSettings.active(true);
        return AiTranslationSettings.sendEnabled() && active != null && active.fingerprint().equals(profile.fingerprint());
    }
}
