package com.ssrtvb.tiktoklivetranslate;

import android.animation.LayoutTransition;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.LinearInterpolator;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A compact composer surface with full-height touch targets and independent artwork. */
final class ComposerToolbar extends LinearLayout {
    final TextView translate;
    final TextView undo;
    final TextView language;
    private final LineIcon translationIcon;
    private final LineIcon undoIcon;
    private final LineIcon languageIcon;
    private final LineIcon progressIcon;
    private ValueAnimator progress;
    private boolean busy;
    private boolean styled;
    private boolean dark;

    ComposerToolbar(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBaselineAligned(false);
        setShowDividers(SHOW_DIVIDER_MIDDLE);
        setDividerPadding(dp(15));
        setPadding(dp(2), 0, dp(2), 0);
        setMinimumHeight(dp(44));
        translationIcon = new LineIcon(Glyph.TRANSLATE);
        undoIcon = new LineIcon(Glyph.UNDO);
        languageIcon = new LineIcon(Glyph.LANGUAGE);
        progressIcon = new LineIcon(Glyph.PROGRESS);
        translate = button();
        undo = button();
        language = button();
        language.setEllipsize(android.text.TextUtils.TruncateAt.END);
        language.setMinWidth(dp(56));
        language.setMaxWidth(dp(160));
        addView(translate, new LayoutParams(-2, dp(44)));
        addView(undo, new LayoutParams(-2, dp(44)));
        addView(language, new LayoutParams(-2, dp(44)));
        undo.setVisibility(GONE);
        update(null, false);
        // Animate only our controls. The native editor and its caret stay under TikTok's control.
        LayoutTransition changes = new LayoutTransition();
        changes.setAnimateParentHierarchy(false);
        // The toolbar is right-aligned as its width changes. Keep the language button
        // stationary rather than sliding it a second time inside the resized toolbar.
        changes.disableTransitionType(LayoutTransition.CHANGE_APPEARING);
        changes.disableTransitionType(LayoutTransition.CHANGE_DISAPPEARING);
        changes.setDuration(160);
        changes.setStartDelay(LayoutTransition.APPEARING, 0);
        setLayoutTransition(changes);
    }

    void update(EditText input, boolean busy) {
        Context context = input == null ? getContext() : input.getContext();
        language.setVisibility(AiTranslationSettings.composerLanguageShortcutEnabled() ? VISIBLE : GONE);
        String idle = LiveTranslation.label(context, "翻译", "Translate");
        if (!idle.contentEquals(translate.getText())) {
            translate.setText(idle);
            translate.setContentDescription(idle);
            undo.setText(LiveTranslation.label(context, "原文", "Original"));
            undo.setContentDescription(LiveTranslation.label(context, "恢复原文", "Original"));
        }
        boolean useDark = inputDark(input, context);
        boolean appearanceChanged = !styled || dark != useDark;
        if (appearanceChanged) {
            dark = useDark;
            styled = true;
            int primary = dark ? 0xfff2f3f5 : 0xff25272d;
            int secondary = dark ? 0xffb8bbc3 : 0xff70747e;
            int ripple = dark ? 0x20ffffff : 0x14000000;
            int hairline = Math.max(1, dp(1) / 2);
            GradientDrawable fill = rounded(dark ? 0xf52a2b30 : 0xfafafafb);
            fill.setStroke(hairline, dark ? 0x29ffffff : 0x1a000000);
            setBackground(inset(fill));
            GradientDrawable divider = new GradientDrawable();
            divider.setSize(hairline, dp(14));
            divider.setColor(dark ? 0x38ffffff : 0x29000000);
            setDividerDrawable(divider);
            // InsetDrawable reports its insets as padding. Keep those visual-only so the
            // 44dp children stay inside the 44dp toolbar instead of being pushed down.
            setPadding(dp(2), 0, dp(2), 0);
            for (TextView action : new TextView[]{translate, undo, language}) {
                action.setBackground(inset(new RippleDrawable(ColorStateList.valueOf(ripple), null,
                        rounded(Color.WHITE))));
                action.setPadding(dp(10), 0, dp(10), 0);
                action.setTextColor(primary);
            }
            translate.setTextColor(new ColorStateList(new int[][]{
                    new int[]{-android.R.attr.state_enabled}, new int[]{}}, new int[]{secondary, primary}));
            translationIcon.color(primary);
            undoIcon.color(primary);
            languageIcon.color(primary);
            progressIcon.color(secondary);
            undo.setCompoundDrawablesRelative(undoIcon, null, null, null);
            language.setCompoundDrawablesRelative(languageIcon, null, null, null);
        }
        if (this.busy != busy || appearanceChanged) {
            this.busy = busy;
            // Swap equally sized artwork so the label stays centered beside its icon.
            String loading = LiveTranslation.label(context, "翻译中…", "Translating…");
            if (Build.VERSION.SDK_INT >= 30) translate.setStateDescription(busy ? loading : null);
            else translate.setContentDescription(busy ? loading : idle);
            translate.setEnabled(!busy);
            translate.setCompoundDrawablesRelative(busy ? progressIcon : translationIcon, null, null, null);
        }
        syncProgress();
    }

    void setLanguage(String target) {
        Context context = getContext();
        String name = TranslationLanguages.name(target);
        if (!name.contentEquals(language.getText())) {
            boolean animate = language.length() > 0 && language.isShown() && ValueAnimator.areAnimatorsEnabled();
            language.setText(name);
            if (animate) {
                language.setAlpha(.4f);
                language.animate().alpha(1f).setDuration(160).start();
            }
        }
        language.setContentDescription(LiveTranslation.label(context, "发送目标语言：", "Outgoing translation language: ")
                + name);
    }

    boolean isDark() { return dark; }

    void stop() {
        if (progress != null) {
            progress.cancel();
            progress = null;
        }
        progressIcon.rotation = 0f;
        progressIcon.invalidateSelf();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncProgress();
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncProgress();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncProgress();
    }

    private void syncProgress() {
        // Visibility callbacks can arrive while the LinearLayout constructor is running.
        if (progressIcon == null) return;
        if (!busy || !isAttachedToWindow() || !isShown() || getWindowVisibility() != VISIBLE
                || !ValueAnimator.areAnimatorsEnabled()) {
            if (progress != null) stop();
            return;
        }
        if (progress != null) return;
        progress = ValueAnimator.ofFloat(0f, 360f);
        progress.setDuration(900);
        progress.setRepeatCount(ValueAnimator.INFINITE);
        progress.setInterpolator(new LinearInterpolator());
        progress.addUpdateListener(animation -> {
            progressIcon.rotation = (float) animation.getAnimatedValue();
            progressIcon.invalidateSelf();
        });
        progress.start();
    }

    private TextView button() {
        TextView button = new TextView(getContext());
        button.setTextSize(13);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setIncludeFontPadding(false);
        button.setCompoundDrawablePadding(dp(4));
        button.setMinHeight(dp(44));
        button.setClickable(true);
        button.setFocusable(true);
        button.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return button;
    }

    private boolean inputDark(EditText input, Context context) {
        View current = input;
        for (int depth = 0; current != null && depth <= 3; depth++) {
            Drawable background = current.getBackground();
            Integer color = null;
            if (background != null && background.getAlpha() == 255) {
                if (background instanceof ColorDrawable) color = ((ColorDrawable) background).getColor();
                else if (background instanceof GradientDrawable) {
                    ColorStateList solid = ((GradientDrawable) background).getColor();
                    if (solid != null) color = solid.getColorForState(current.getDrawableState(), solid.getDefaultColor());
                }
            }
            if (color != null && Color.alpha(color) == 255) return luminance(color) < .5;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        if (input != null && Color.alpha(input.getCurrentTextColor()) >= 192) {
            return luminance(input.getCurrentTextColor()) > .5;
        }
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private static double luminance(int color) {
        return .2126 * linear(Color.red(color)) + .7152 * linear(Color.green(color)) + .0722 * linear(Color.blue(color));
    }

    private static double linear(int value) {
        double channel = value / 255.0;
        return channel <= .04045 ? channel / 12.92 : Math.pow((channel + .055) / 1.055, 2.4);
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(16));
        return shape;
    }

    private Drawable inset(Drawable drawable) { return new InsetDrawable(drawable, 0, dp(6), 0, dp(6)); }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private enum Glyph { TRANSLATE, UNDO, LANGUAGE, PROGRESS }

    /** Small line icons use their own state; no host drawable is read or changed. */
    private final class LineIcon extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF arc = new RectF(2.8f, 2.8f, 15.2f, 15.2f);
        private final Glyph kind;
        private int color;
        private int alpha = 255;
        float rotation;

        LineIcon(Glyph kind) {
            this.kind = kind;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            setBounds(0, 0, dp(16), dp(16));
        }

        void color(int value) { color = value; invalidateSelf(); }

        @Override public void draw(Canvas canvas) {
            paint.setColor(color);
            paint.setAlpha(Color.alpha(color) * alpha / 255);
            int saved = canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(getBounds().width() / 18f, getBounds().height() / 18f);
            if (kind == Glyph.PROGRESS) {
                canvas.rotate(rotation - 90f, 9f, 9f);
                canvas.drawArc(arc, 0f, 270f, false, paint);
            } else if (kind == Glyph.LANGUAGE) {
                canvas.drawCircle(9f, 9f, 7f, paint);
                canvas.drawOval(6f, 2f, 12f, 16f, paint);
                canvas.drawLine(2f, 9f, 16f, 9f, paint);
            } else {
                path.reset();
                if (kind == Glyph.UNDO) {
                    path.moveTo(6.4f, 4.5f); path.lineTo(2.8f, 7.6f); path.lineTo(6.4f, 10.7f);
                    path.moveTo(2.8f, 7.6f); path.lineTo(10f, 7.6f);
                    path.cubicTo(15.6f, 7.6f, 15.6f, 14.3f, 10.4f, 14.3f); path.lineTo(8.6f, 14.3f);
                } else {
                    path.moveTo(2f, 5f); path.lineTo(10.4f, 5f);
                    path.moveTo(6.3f, 2.5f); path.lineTo(6.3f, 5f);
                    path.moveTo(8.7f, 5f); path.quadTo(7.8f, 10.7f, 2.8f, 12f);
                    path.moveTo(4.3f, 5.2f); path.quadTo(5.2f, 9.2f, 9.9f, 11.7f);
                    path.moveTo(10.4f, 15.1f); path.lineTo(13.1f, 8.8f); path.lineTo(15.9f, 15.1f);
                    path.moveTo(11.4f, 12.6f); path.lineTo(14.9f, 12.6f);
                }
                canvas.drawPath(path, paint);
            }
            canvas.restoreToCount(saved);
        }

        @Override public void setAlpha(int value) { alpha = Math.max(0, Math.min(255, value)); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return dp(16); }
        @Override public int getIntrinsicHeight() { return dp(16); }
    }
}
