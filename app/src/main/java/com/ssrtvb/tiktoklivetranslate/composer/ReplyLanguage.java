package com.ssrtvb.tiktoklivetranslate.composer;

import com.ssrtvb.tiktoklivetranslate.translation.LiveTranslationLanguagePolicy;

import java.util.Objects;

/** One unsent reply, shared only across recreations of its native editor. */
final class ReplyLanguage {
    private long room, owner;
    private String context, suggestion, selected;

    void observe(long token, long roomId, String identity, boolean enabled) {
        if (token < owner) return;
        if (!enabled || roomId <= 0 || identity == null || !identity.startsWith("reply\0")) {
            clear();
            owner = token;
            return;
        }
        owner = token;
        if (room == roomId && identity.equals(context)) return;
        room = roomId;
        context = identity;
        selected = null;
        suggestion = detect(identity);
    }

    String suggestion(long token, String target) {
        if (owner != token || selected != null || suggestion == null || suggestion.isEmpty()) return null;
        String canonical = LiveTranslationLanguagePolicy.canonical(target);
        if (suggestion.equalsIgnoreCase(canonical) || suggestion.equalsIgnoreCase(target)) return null;
        if (suggestion.startsWith("zh") && canonical.startsWith("zh")
                && ("zh".equals(canonical) || "zh".equals(suggestion))) return null;
        return suggestion;
    }

    String selection(long token) { return token == owner ? selected : null; }

    void select(long token, String identity, String language) {
        if (token == owner && context != null && Objects.equals(identity, context)) selected = language;
    }

    void clear() {
        owner = room = 0;
        selected = context = suggestion = null;
    }

    // The protected recipient and quote come from the host, never from the editable draft body.
    private static String detect(String identity) {
        String[] parts = identity.split("\0");
        if (parts.length < 3) return "";
        String name = parts[1].trim().replaceFirst("^@", "");
        for (int i = 2; i < parts.length; i++) {
            String line = parts[i].split("[\\r\\n]", 2)[0].trim();
            if (line.startsWith("@")) line = line.substring(1);
            if (!name.isEmpty() && line.startsWith(name)) {
                line = line.substring(name.length()).replaceFirst("^[\\s:：]+", "");
            }
            if (line.isEmpty()) continue;
            if (line.codePoints().filter(Character::isLetter).limit(2).count() < 2) return "";
            return LiveTranslationLanguagePolicy.detectedLanguage(line);
        }
        return "";
    }
}
