package com.ssrtvb.tiktoklivetranslate.settings;

import java.util.Locale;

/** Opaque colors for successful incoming translations; native text is never recolored. */
public final class TranslationAppearance {
    static final int DEFAULT_COLOR = 0xffbde6ff;

    private TranslationAppearance() { }

    /** Empty restores the original light blue; alpha values are intentionally unsupported. */
    public static String normalizeColor(String value) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty()) return "";
        if (!normalized.matches("#[0-9A-Fa-f]{6}")) {
            throw new IllegalArgumentException("Use a color in #RRGGBB format");
        }
        return normalized.toUpperCase(Locale.ROOT);
    }

    public static int resolveColor(String value) {
        String normalized = normalizeColor(value);
        return normalized.isEmpty() ? DEFAULT_COLOR
                : 0xff000000 | Integer.parseInt(normalized.substring(1), 16);
    }
}
