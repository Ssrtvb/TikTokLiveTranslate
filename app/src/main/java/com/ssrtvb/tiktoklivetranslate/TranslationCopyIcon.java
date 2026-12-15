package com.ssrtvb.tiktoklivetranslate;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.text.style.ReplacementSpan;

/** A word joiner keeps the inline copy action with the preceding word or emoji. */
final class TranslationCopyIcon extends ReplacementSpan {
    static final String SUFFIX = "\u2060\ufffc";
    private static final Path BACK_PAGE = new Path();

    static {
        BACK_PAGE.moveTo(3.5f, 14f);
        BACK_PAGE.quadTo(1.5f, 14f, 1.5f, 12f);
        BACK_PAGE.lineTo(1.5f, 3.5f);
        BACK_PAGE.quadTo(1.5f, 1.5f, 3.5f, 1.5f);
        BACK_PAGE.lineTo(12f, 1.5f);
        BACK_PAGE.quadTo(14f, 1.5f, 14f, 3.5f);
    }

    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

    TranslationCopyIcon(int color, String description) {
        ink.setColor(color);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeWidth(1.85f);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setContentDescription(description);
    }

    @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt metrics) {
        if (metrics != null) paint.getFontMetricsInt(metrics);
        return Math.round(1.45f * paint.getTextSize());
    }

    @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x,
            int top, int baseline, int bottom, Paint paint) {
        float size = paint.getTextSize();
        float centerY = baseline + (paint.ascent() + paint.descent()) / 2;
        int saved = canvas.save();
        canvas.translate(x + (getSize(paint, text, start, end, null) - size) / 2, centerY - size / 2);
        canvas.scale(size / 20f, size / 20f);
        canvas.drawPath(BACK_PAGE, ink);
        canvas.drawRoundRect(6f, 6f, 18.5f, 18.5f, 2f, 2f, ink);
        canvas.restoreToCount(saved);
    }
}
