package com.ssrtvb.tiktoklivetranslate.settings;

/** Language choices shared by settings and the live composer. */
public final class TranslationLanguages {
    static final String[] CODES = {"zh-Hans", "zh-Hant", "en", "ja", "ko", "es", "fr", "de", "pt", "ru", "ar"};
    private static final String[] NAMES = {"简体中文", "繁体中文", "English", "日本語", "한국어", "Español", "Français", "Deutsch", "Português", "Русский", "العربية"};

    private TranslationLanguages() { }

    static boolean isPreset(String code) {
        return java.util.Arrays.asList(CODES).contains(code);
    }

    public static String name(String code) {
        for (int index = 0; index < CODES.length; index++) {
            if (CODES[index].equals(code)) return NAMES[index];
        }
        return code;
    }
}
