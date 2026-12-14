package com.ssrtvb.tiktoklivetranslate;

/** Colors for the module's monochrome settings surfaces. */
final class Palette {
    final boolean dark;
    /** The settings screen's monochrome look: flat toggles without shadow or check mark. */
    final boolean mono;
    final int background;
    final int card;
    final int pressed;
    final int textPrimary;
    final int textSecondary;
    final int textTertiary;
    final int chevron;
    final int field;
    final int trackOn;
    final int trackOff;
    final int thumb;
    /** A thin line, for outlined marks. */
    final int hairline;

    /**
     * The settings screen, monochrome: one quiet card per group on a near-black page, dot-matrix
     * titles. "On" is the text color itself, so the only hue on the screen is the user's own
     * accent, and only when they chose one ({@code accent != 0}).
     */
    private Palette(boolean dark, boolean amoled, int accent) {
        this.dark = dark;
        mono = true;
        if (dark) {
            background = amoled ? 0xFF000000 : 0xFF0A0A0B;
            card = amoled ? 0xFF0F1012 : 0xFF141518;
            pressed = 0xFF1E1F23;
            textPrimary = 0xFFEDEEF0;
            textSecondary = 0xFF8A8F98;
            textTertiary = 0xFF5E636D;
            chevron = 0xFF5E636D;
            field = card;
            trackOff = 0xFF26282D;
            thumb = 0xFF6B717C;
            hairline = 0x14FFFFFF;
        } else {
            background = 0xFFF2F2F4;
            card = 0xFFFFFFFF;
            pressed = 0xFFEBEBED;
            textPrimary = 0xFF0D0D0F;
            textSecondary = 0xFF6B6F78;
            textTertiary = 0xFF9DA1A9;
            chevron = 0xFF9DA1A9;
            field = card;
            trackOff = 0xFFDCDDE1;
            thumb = 0xFFFFFFFF;
            hairline = 0x14000000;
        }
        trackOn = accent != 0 ? accent : textPrimary;
    }

    /**
     * The settings screen palette. {@code accent} is the user's own color, or 0 for none; a grey
     * or near-black choice counts as none, since "on" would then look like "off".
     */
    static Palette settings(boolean dark, boolean amoled, int accent) {
        if (accent != 0) {
            float[] hsv = new float[3];
            android.graphics.Color.colorToHSV(accent, hsv);
            if (hsv[1] < 0.25f || hsv[2] < 0.35f) accent = 0;
        }
        return new Palette(dark, amoled, accent);
    }
}
