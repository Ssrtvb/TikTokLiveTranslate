package com.ssrtvb.tiktoklivetranslate.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

/** The owning row handles clicks. The thumb widens on press and reverses smoothly on repeat taps. */
@android.annotation.SuppressLint("ViewConstructor")
public final class Toggle extends View {
    /** Strong ease-out, cubic-bezier(0.23, 1, 0.32, 1). */
    private static final Interpolator EASE = new PathInterpolator(0.23f, 1f, 0.32f, 1f);

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Palette palette;
    private ValueAnimator animator;
    private ValueAnimator pressAnimator;
    private boolean checked;
    private float progress;
    /** How far the thumb has widened under the finger. */
    private float pressed;

    public Toggle(Context context, Palette palette) {
        super(context);
        this.palette = palette;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public boolean checked() { return checked; }

    public void setChecked(boolean value, boolean animate) {
        if (animator != null) animator.cancel();
        checked = value;
        float target = value ? 1f : 0f;
        if (!animate || !isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) {
            progress = target;
            invalidate();
            return;
        }
        // Starts from where the thumb is now, so a quick second tap reverses it mid-way.
        float startProgress = progress;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(220);
        animator.setInterpolator(EASE);
        animator.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            progress = startProgress + (target - startProgress) * t;
            invalidate();
        });
        animator.start();
        press(false);
    }

    /** The finger went down on (true) or left (false) the row. */
    public void press(boolean down) {
        if (pressAnimator != null) pressAnimator.cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        pressAnimator = ValueAnimator.ofFloat(pressed, down ? 1f : 0f);
        pressAnimator.setDuration(down ? 120 : 200);
        pressAnimator.setInterpolator(EASE);
        pressAnimator.addUpdateListener(animation -> {
            pressed = (float) animation.getAnimatedValue();
            invalidate();
        });
        pressAnimator.start();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        float density = getResources().getDisplayMetrics().density;
        setMeasuredDimension(Math.round(44 * density), Math.round(26 * density));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float width = getWidth();
        float height = getHeight();
        paint.setColor(blend(palette.trackOff, palette.textPrimary, progress));
        rect.set(0, 0, width, height);
        canvas.drawRoundRect(rect, height / 2f, height / 2f, paint);
        float inset = height * 0.14f;
        float radius = height / 2f - inset;
        float travel = width - 2 * (inset + radius);
        float center = inset + radius + travel * progress;
        float widen = radius * 0.3f * pressed;
        float left = center - radius - (checked ? widen : 0f);
        float right = center + radius + (checked ? 0f : widen);
        paint.setColor(blend(palette.thumb, palette.background, progress));
        rect.set(left, height / 2f - radius, right, height / 2f + radius);
        canvas.drawRoundRect(rect, radius, radius, paint);
    }

    private static int blend(int from, int to, float amount) {
        amount = Math.max(0f, Math.min(1f, amount));
        int a = (int) (((from >>> 24) & 255) + (((to >>> 24) & 255) - ((from >>> 24) & 255)) * amount);
        int r = (int) (((from >> 16) & 255) + (((to >> 16) & 255) - ((from >> 16) & 255)) * amount);
        int g = (int) (((from >> 8) & 255) + (((to >> 8) & 255) - ((from >> 8) & 255)) * amount);
        int b = (int) ((from & 255) + ((to & 255) - (from & 255)) * amount);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
