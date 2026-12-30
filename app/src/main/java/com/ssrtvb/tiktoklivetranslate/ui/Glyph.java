package com.ssrtvb.tiktoklivetranslate.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Small icons drawn in code, sized on a 24-unit grid like TikTok's icons. */
public final class Glyph extends Drawable {
    public enum Kind { BACK, CHEVRON, CHEVRON_DOWN, CHEVRON_UP, SEARCH, INFO, PAUSE, PLAY, MINUS }

    private final Kind kind;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int size;

    public Glyph(Kind kind, int color, int sizePx) {
        this.kind = kind;
        this.size = sizePx;
        paint.setColor(color);
        paint.setStyle(kind == Kind.PLAY ? Paint.Style.FILL : Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override public int getIntrinsicWidth() { return size; }

    @Override public int getIntrinsicHeight() { return size; }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        float unit = Math.min(bounds.width(), bounds.height()) / 24f;
        canvas.save();
        canvas.translate(bounds.left + (bounds.width() - 24 * unit) / 2f, bounds.top + (bounds.height() - 24 * unit) / 2f);
        canvas.scale(unit, unit);
        path.reset();
        switch (kind) {
            case PAUSE:
                paint.setStrokeWidth(3.6f);
                path.moveTo(8f, 6.5f);
                path.lineTo(8f, 17.5f);
                path.moveTo(16f, 6.5f);
                path.lineTo(16f, 17.5f);
                break;
            case PLAY:
                path.moveTo(6.8f, 6.4f);
                path.quadTo(6.8f, 3.9f, 9f, 5.2f);
                path.lineTo(18.6f, 10.8f);
                path.quadTo(20.6f, 12f, 18.6f, 13.2f);
                path.lineTo(9f, 18.8f);
                path.quadTo(6.8f, 20.1f, 6.8f, 17.6f);
                path.close();
                break;
            case MINUS:
                paint.setStrokeWidth(2.6f);
                path.moveTo(5.5f, 12f);
                path.lineTo(18.5f, 12f);
                break;
            case BACK:
                paint.setStrokeWidth(2.2f);
                path.moveTo(20.5f, 12f);
                path.lineTo(3.5f, 12f);
                path.moveTo(10.5f, 4.5f);
                path.lineTo(3.2f, 12f);
                path.lineTo(10.5f, 19.5f);
                break;
            case CHEVRON:
            case CHEVRON_DOWN:
            case CHEVRON_UP:
                if (kind == Kind.CHEVRON_DOWN) canvas.rotate(90f, 12f, 12f);
                if (kind == Kind.CHEVRON_UP) canvas.rotate(-90f, 12f, 12f);
                paint.setStrokeWidth(1.9f);
                path.moveTo(9f, 5f);
                path.lineTo(16f, 12f);
                path.lineTo(9f, 19f);
                break;
            case SEARCH:
                paint.setStrokeWidth(2f);
                path.addCircle(10.5f, 10.5f, 6.5f, Path.Direction.CW);
                path.moveTo(15.5f, 15.5f);
                path.lineTo(20.5f, 20.5f);
                break;
            case INFO:
                paint.setStrokeWidth(2f);
                path.addCircle(12f, 12f, 8.5f, Path.Direction.CW);
                path.moveTo(12f, 11f);
                path.lineTo(12f, 16.5f);
                path.addCircle(12f, 7.8f, 0.5f, Path.Direction.CW);
                break;
        }
        canvas.drawPath(path, paint);
        canvas.restore();
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }

    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
