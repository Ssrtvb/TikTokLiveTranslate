package com.ssrtvb.tiktoklivetranslate.ui;

/** Colors for the module's monochrome settings surfaces. */
public final class Palette {
    public final boolean dark;
    public final int background;
    public final int card;
    public final int pressed;
    public final int textPrimary;
    public final int textSecondary;
    public final int textTertiary;
    public final int chevron;
    public final int field;
    public final int trackOff;
    final int thumb;
    /** A thin line, for outlined marks. */
    public final int hairline;

    public Palette(boolean dark) {
        this.dark = dark;
        if (dark) {
            background = 0xFF0A0A0B;
            card = 0xFF141518;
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
    }
}
