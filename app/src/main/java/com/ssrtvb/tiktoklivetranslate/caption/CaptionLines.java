package com.ssrtvb.tiktoklivetranslate.caption;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.CaptionOptions;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.CaptionStyle;

/** The room and the appearance preview render a caption with the same typography and spacing. */
@android.annotation.SuppressLint("ViewConstructor")
public final class CaptionLines extends LinearLayout {
    public static final int HOST = 0xff85cfff;
    public static final int[] GUESTS = {0xffffabc8, 0xff83e4bb, 0xffc5aaff, 0xffffc18c, 0xfff3de89};
    public static final float HISTORY_ALPHA = .85f;
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final float density;
    public final TextView name, source, target;
    private final WaitingDots dots;
    private final boolean live;

    public CaptionLines(Context context, boolean live) {
        super(context);
        this.live = live;
        density = getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        setPadding(dp(14), dp(live ? 8 : 2), dp(live ? 14 : 20), dp(live ? 9 : 10));
        name = line();
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, 0, 0, dp(3));
        source = line();
        target = line();
        dots = new WaitingDots(context);
        dots.setContentDescription("正在翻译");
        dots.setVisibility(GONE);
        addView(dots, new LayoutParams(dp(26), dp(20)));
    }

    public static GradientDrawable background(Context context, int opacity) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(18 * context.getResources().getDisplayMetrics().density);
        background.setColor(0xff0e0e10);
        background.setAlpha(Math.round(opacity * 2.55f));
        return background;
    }

    private int dp(int value) { return Math.round(density * value); }

    private TextView line() {
        TextView text = new TextView(getContext());
        text.setIncludeFontPadding(false);
        text.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
        text.setGravity(live ? Gravity.CENTER : Gravity.START);
        text.setLineSpacing(1.5f * density, 1f);
        addView(text, new LayoutParams(-1, -2));
        return text;
    }

    void status(CaptionOptions options, String title) {
        CaptionStyle appearance = live ? options.live : options.history;
        name.setVisibility(GONE);
        target.setVisibility(GONE);
        dots.setVisibility(GONE);
        style(source, title, 13, Color.parseColor(appearance.sourceColor), false, appearance.shadow);
    }

    public void bind(CaptionOptions options, String speaker, int speakerColor, String original,
              String translation, boolean waiting) {
        CaptionStyle appearance = live ? options.live : options.history;
        boolean single = CaptionOptions.ORIGINAL.equals(options.mode);
        boolean showSource = !CaptionOptions.TRANSLATED.equals(options.mode);
        style(name, speaker, 12, speakerColor, true, appearance.shadow);
        style(source, showSource ? original : null, single ? appearance.targetSize : appearance.sourceSize,
                Color.parseColor(single ? appearance.targetColor : appearance.sourceColor), single && appearance.medium, appearance.shadow);
        target.setPadding(0, showSource ? dp(3) : 0, 0, 0);
        style(target, single ? null : translation, appearance.targetSize, Color.parseColor(appearance.targetColor),
                appearance.medium, appearance.shadow);
        dots.setVisibility(waiting && !single && !live ? VISIBLE : GONE);
    }

    private void style(TextView view, String value, int size, int color, boolean medium, boolean shadow) {
        if (TextUtils.isEmpty(value)) {
            if (view.length() > 0) view.setText(null);
            view.setVisibility(GONE);
            return;
        }
        view.setVisibility(VISIBLE);
        if (!TextUtils.equals(value, view.getText())) view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(medium ? MEDIUM : Typeface.DEFAULT);
        view.setShadowLayer(shadow ? density * 1.5f : 0, 0, density, 0xcc000000);
    }

    // Only attached, visible pending rows draw frames. Recycled rows keep no timer or animator.
    static final class WaitingDots extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density = getResources().getDisplayMetrics().density;
        WaitingDots(Context context) {
            super(context);
            paint.setColor(0xffe2e6eb);
        }

        @Override protected void onDraw(Canvas canvas) {
            boolean animate = ValueAnimator.areAnimatorsEnabled();
            double phase = SystemClock.uptimeMillis() % 1050 * (2 * Math.PI / 1050);
            for (int i = 0; i < 3; i++) {
                float glow = animate ? (float) (1 + Math.cos(phase - i * 1.25)) / 2 : .6f;
                paint.setAlpha(90 + (int) (155 * glow));
                canvas.drawCircle(getWidth() / 2f + density * 8 * (i - 1),
                        getHeight() / 2f + density * (2 - glow), density * 1.9f, paint);
            }
            if (animate && isShown()) postInvalidateOnAnimation();
        }
    }
}
