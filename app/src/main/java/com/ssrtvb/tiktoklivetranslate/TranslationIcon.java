package com.ssrtvb.tiktoklivetranslate;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.os.SystemClock;
import android.text.NoCopySpan;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;
import android.text.style.UpdateAppearance;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/** Inline actions share the original copy icon's baseline and tap area. */
abstract class TranslationIcon extends ReplacementSpan {
    // A word joiner keeps each action with the preceding word, emoji or icon.
    static final String SUFFIX = "\u2060\ufffc";
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Redraw redraw;
    private long releasedAt, busySince, confirmedUntil;
    private boolean pressed;

    // An editor may cache hardware text blocks even after text selection is disabled.
    // Mark just the icon range dirty without touching the text or its layout spans.
    private final class Redraw extends WeakReference<TextView> implements Runnable, UpdateAppearance, NoCopySpan {
        boolean scheduled;

        Redraw(TextView view) { super(view); }

        @Override public void run() {
            scheduled = false;
            TextView view = get();
            if (view == null || redraw != this) return;
            CharSequence value = view.getText();
            if (value instanceof Spannable) {
                Spannable text = (Spannable) value;
                int at = text.getSpanStart(TranslationIcon.this);
                if (at < 0) return;
                if (text.getSpanStart(this) >= 0) text.removeSpan(this);
                else text.setSpan(this, at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            view.invalidate();
        }
    }

    private void redraw(TextView view) {
        if (redraw == null || redraw.get() != view) redraw = new Redraw(view);
        if (!redraw.scheduled) redraw.run();
    }

    final void press(TextView view, boolean down) {
        if (pressed == down) return;
        pressed = down;
        releasedAt = down ? 0 : SystemClock.uptimeMillis();
        redraw(view);
    }

    final void busy(TextView view, boolean waiting) {
        if (waiting == (busySince != 0)) return;
        busySince = waiting ? SystemClock.uptimeMillis() : 0;
        confirmedUntil = 0;
        redraw(view);
    }

    final void confirm(TextView view) {
        confirmedUntil = SystemClock.uptimeMillis() + 900;
        redraw(view);
        view.postDelayed(redraw, 910);
    }

    final void reset() {
        TextView view = redraw == null ? null : redraw.get();
        if (view != null) {
            view.removeCallbacks(redraw);
            if (view.getText() instanceof Spannable) ((Spannable) view.getText()).removeSpan(redraw);
        }
        redraw = null;
        pressed = false;
        releasedAt = busySince = confirmedUntil = 0;
    }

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
        TextView view = redraw == null ? null : redraw.get();
        long now = SystemClock.uptimeMillis();
        boolean motion = view != null && ValueAnimator.areAnimatorsEnabled();
        boolean rebound = motion && now - releasedAt < 130;
        if (motion && (pressed || rebound)) {
            float scale = pressed ? .84f : .84f + .16f * (now - releasedAt) / 130f;
            canvas.scale(scale, scale, 10, 10);
        }
        if (busySince != 0) {
            if (motion) canvas.rotate(-360f * ((now - busySince) % 900) / 900f, 10, 10);
            if (this instanceof Translate || !motion) canvas.drawArc(3, 3, 17, 17, -90, 270, false, ink);
            else drawGlyph(canvas, ink);
        } else if (now < confirmedUntil) {
            canvas.drawLine(3, 10, 8, 15, ink);
            canvas.drawLine(8, 15, 17, 5, ink);
        } else drawGlyph(canvas, ink);
        canvas.restoreToCount(saved);
        // Only the visible span schedules redraws. No per-frame text replacement or layout.
        if (motion && (busySince != 0 || rebound) && !redraw.scheduled) {
            redraw.scheduled = true;
            view.postOnAnimation(redraw);
        }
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
