package com.ssrtvb.tiktoklivetranslate.comment;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

public final class TranslationCopyIcon extends TranslationIcon {
    private static final Path BACK_PAGE = new Path();

    static {
        BACK_PAGE.moveTo(3.5f, 14f);
        BACK_PAGE.quadTo(1.5f, 14f, 1.5f, 12f);
        BACK_PAGE.lineTo(1.5f, 3.5f);
        BACK_PAGE.quadTo(1.5f, 1.5f, 3.5f, 1.5f);
        BACK_PAGE.lineTo(12f, 1.5f);
        BACK_PAGE.quadTo(14f, 1.5f, 14f, 3.5f);
    }

    public TranslationCopyIcon(int color, String description) { super(color, description); }

    @Override void drawGlyph(Canvas canvas, Paint ink) {
        canvas.drawPath(BACK_PAGE, ink);
        canvas.drawRoundRect(6f, 6f, 18.5f, 18.5f, 2f, 2f, ink);
    }
}
