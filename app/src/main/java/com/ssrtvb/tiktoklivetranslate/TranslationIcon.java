package com.ssrtvb.tiktoklivetranslate;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

/** Inline actions share the original copy icon's baseline and tap area. */
abstract class TranslationIcon extends ReplacementSpan {
    // A word joiner keeps each action with the preceding word, emoji or icon.
    static final String SUFFIX = "\u2060\ufffc";
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

    TranslationIcon(int color, String description) {
        ink.setColor(color);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        ink.setStrokeWidth(1.85f);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setContentDescription(description);
    }

    final void appendTo(SpannableStringBuilder text) {
        text.append(SUFFIX);
        text.setSpan(this, text.length() - 1, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    @Override public final int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt metrics) {
        if (metrics != null) paint.getFontMetricsInt(metrics);
        return Math.round(1.45f * paint.getTextSize());
    }

    @Override public final void draw(Canvas canvas, CharSequence text, int start, int end, float x,
            int top, int baseline, int bottom, Paint paint) {
        float size = paint.getTextSize();
        float centerY = baseline + (paint.ascent() + paint.descent()) / 2;
        int saved = canvas.save();
        canvas.translate(x + (getSize(paint, text, start, end, null) - size) / 2, centerY - size / 2);
        canvas.scale(size / 20f, size / 20f);
        drawGlyph(canvas, ink);
        canvas.restoreToCount(saved);
    }

    abstract void drawGlyph(Canvas canvas, Paint ink);

    static final class Translate extends TranslationIcon {
        private static final Path GLYPH = new Path();

        static {
            // 文 and A, drawn as strokes to avoid depending on the host typeface.
            GLYPH.moveTo(1.5f, 4.2f);
            GLYPH.lineTo(12.5f, 4.2f);
            GLYPH.moveTo(7f, 1.5f);
            GLYPH.lineTo(7f, 4.2f);
            GLYPH.moveTo(10.5f, 4.2f);
            GLYPH.cubicTo(9.2f, 8.3f, 6.5f, 11.1f, 2f, 13.5f);
            GLYPH.moveTo(4f, 6.8f);
            GLYPH.cubicTo(5f, 8.9f, 7.2f, 11.2f, 9.4f, 12.3f);
            GLYPH.moveTo(10f, 18f);
            GLYPH.lineTo(14.3f, 7.5f);
            GLYPH.lineTo(18.5f, 18f);
            GLYPH.moveTo(11.5f, 14.5f);
            GLYPH.lineTo(17f, 14.5f);
        }

        Translate(int color, String description) { super(color, description); }

        @Override void drawGlyph(Canvas canvas, Paint ink) { canvas.drawPath(GLYPH, ink); }
    }

    static final class Retranslate extends TranslationIcon {
        private static final Path ARROW = new Path();

        static {
            ARROW.moveTo(17.5f, 8.3f);
            ARROW.cubicTo(16.1f, 2.7f, 9.3f, 0.6f, 5f, 4.8f);
            ARROW.lineTo(2.5f, 7.3f);
            ARROW.moveTo(2.5f, 2.8f);
            ARROW.lineTo(2.5f, 7.3f);
            ARROW.lineTo(7f, 7.3f);
        }

        Retranslate(int color, String description) { super(color, description); }

        @Override void drawGlyph(Canvas canvas, Paint ink) {
            canvas.drawPath(ARROW, ink);
            canvas.rotate(180f, 10f, 10f);
            canvas.drawPath(ARROW, ink);
        }
    }
}
