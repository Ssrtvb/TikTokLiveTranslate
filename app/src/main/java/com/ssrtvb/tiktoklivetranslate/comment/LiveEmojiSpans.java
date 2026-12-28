package com.ssrtvb.tiktoklivetranslate.comment;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;

import java.util.LinkedHashMap;
import java.util.Map;

/** Reuses host-rendered emoji artwork without moving spans or sharing mutable bounds. */
public final class LiveEmojiSpans {
    private final Map<String, Drawable> images = new LinkedHashMap<>();
    private final Resources resources;

    private LiveEmojiSpans(Resources resources) { this.resources = resources; }

    public static LiveEmojiSpans capture(CharSequence source, Resources resources) {
        LiveEmojiSpans captured = new LiveEmojiSpans(resources);
        if (!(source instanceof Spanned)) return captured;
        Spanned spans = (Spanned) source;
        for (ImageSpan span : spans.getSpans(0, source.length(), ImageSpan.class)) {
            int start = spans.getSpanStart(span), end = spans.getSpanEnd(span);
            if (start < 0 || end <= start || end > source.length() || end - start > 96) continue;
            String code = source.subSequence(start, end).toString();
            // Only the native renderer can establish new shortcode names. Plain bracketed
            // prose is never registered just because it happens to contain square brackets.
            LiveEmojiCodes.register(code);
            if (!LiveEmojiCodes.isCode(code) || captured.images.containsKey(code)) continue;
            Drawable image;
            try { image = copy(span.getDrawable(), resources); }
            catch (RuntimeException unavailable) { continue; }
            if (image != null) captured.images.put(code, image);
        }
        return captured;
    }

    public CharSequence render(String value) {
        if (images.isEmpty()) return value;
        SpannableStringBuilder result = new SpannableStringBuilder(value);
        apply(result);
        return result;
    }

    /** Preserve spans that TikTok's own watcher already restored while inserting the text. */
    public void apply(Spannable text) {
        if (images.isEmpty()) return;
        String value = text.toString();
        for (int start = 0; start < text.length();) {
            if (text.charAt(start) != '[') { start++; continue; }
            int end = LiveEmojiCodes.endAt(value, start);
            if (end == start) { start++; continue; }
            String code = text.subSequence(start, end).toString();
            Drawable template = images.get(code);
            if (template != null && !hasImage(text, start, end)) {
                try {
                    Drawable drawable = copy(template, resources);
                    if (drawable != null) text.setSpan(new EmojiImage(drawable), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } catch (RuntimeException unavailable) { /* Keep the shortcode if artwork is unavailable. */ }
            }
            start = end;
        }
    }

    private static boolean hasImage(Spanned text, int start, int end) {
        for (ImageSpan span : text.getSpans(start, end, ImageSpan.class)) {
            if (text.getSpanStart(span) == start && text.getSpanEnd(span) == end) return true;
        }
        return false;
    }

    private static Drawable copy(Drawable source, Resources resources) {
        if (source == null) return null;
        Rect bounds = new Rect(source.getBounds());
        Drawable.ConstantState state = source.getConstantState();
        if (state != null) {
            Drawable result = state.newDrawable(resources).mutate();
            if (result != source) {
                result.setBounds(bounds);
                return result;
            }
        }
        // Rendering an uncloneable host object could alter its animation or invalidate
        // the original row. Keep its protected shortcode instead of touching it.
        return null;
    }

    /** Font-relative size and centered baseline keep native artwork readable in the smaller translation. */
    private static final class EmojiImage extends ImageSpan {
        EmojiImage(Drawable drawable) { super(drawable); }

        @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt metrics) {
            Paint.FontMetricsInt font = paint.getFontMetricsInt();
            Drawable image = getDrawable();
            int height = Math.max(1, Math.round((font.descent - font.ascent) * .98f));
            int sourceWidth = image.getIntrinsicWidth() > 0 ? image.getIntrinsicWidth() : image.getBounds().width();
            int sourceHeight = image.getIntrinsicHeight() > 0 ? image.getIntrinsicHeight() : image.getBounds().height();
            int width = sourceWidth > 0 && sourceHeight > 0 ? Math.max(1, Math.round(height * (sourceWidth / (float) sourceHeight))) : height;
            image.setBounds(0, 0, width, height);
            if (metrics != null) {
                metrics.ascent = font.ascent;
                metrics.descent = font.descent;
                metrics.top = font.top;
                metrics.bottom = font.bottom;
            }
            return width;
        }

        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x,
                int top, int baseline, int bottom, Paint paint) {
            Drawable image = getDrawable();
            Paint.FontMetricsInt font = paint.getFontMetricsInt();
            float y = baseline + font.ascent + (font.descent - font.ascent - image.getBounds().height()) / 2f;
            int saved = canvas.save();
            try {
                image.setAlpha(paint.getAlpha());
                canvas.translate(x, y);
                image.draw(canvas);
            } finally {
                canvas.restoreToCount(saved);
            }
        }
    }
}
