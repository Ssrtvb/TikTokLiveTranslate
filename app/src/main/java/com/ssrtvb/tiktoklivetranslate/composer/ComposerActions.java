package com.ssrtvb.tiktoklivetranslate.composer;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.ui.LiveTheme;

import java.util.function.Consumer;

/** Inline tools share the native editor window and never take the keyboard's focus. */
final class ComposerActions extends FrameLayout {
    private static final String[][] TONES = {
            {"自然口语", "Natural and conversational"}, {"礼貌正式", "Polite and formal"},
            {"幽默调侃", "Playfully humorous"}, {"可爱亲切", "Cute and friendly"},
            {"简短直接", "Short and direct"}
    };
    private final ComposerDialogSpace extraSpace = new ComposerDialogSpace();
    private LiveTheme theme;
    private LinearLayout rows;
    private boolean comparing;
    private int heightLimit;

    ComposerActions(Context context) {
        super(context);
        setVisibility(GONE);
        setClickable(true);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        setElevation(dp(3));
    }

    boolean isOpen() { return rows != null; }
    boolean isComparison() { return isOpen() && comparing; }

    void close() {
        if (!isOpen()) return;
        setVisibility(GONE);
        extraSpace.release();
        rows = null;
        removeAllViews();
    }

    void tones(EditText edit, Consumer<String> onPick) {
        open(edit, false);
        boolean chinese = "zh".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
        int columns = chinese ? 3 : 2;
        LinearLayout line = null;
        for (int i = 0; i < TONES.length; i++) {
            if (i % columns == 0) line = row();
            String[] tone = TONES[i];
            TextView option = button(label(tone[0], tone[1]));
            option.setOnClickListener(view -> {
                if (!view.isShown() || comparing) return;
                close();
                onPick.accept(tone[1]);
            });
            line.addView(option, new LinearLayout.LayoutParams(0, -1, 1));
        }
        TextView collapse = button(label("收起", "Close"));
        collapse.setTextColor(accent());
        collapse.setOnClickListener(view -> close());
        line.addView(collapse, new LinearLayout.LayoutParams(0, -1, 1));
    }

    void comparison(EditText edit, String original, String translated, String back) {
        open(edit, true);
        section(label("原文", "Original"), original, false);
        section(label("译文", "Translation"), translated, false);
        section(label("回译", "Back"), back, true);
    }

    @android.annotation.SuppressLint("RtlHardcoded") // The toolbar is positioned in window coordinates.
    private void open(EditText edit, boolean comparison) {
        close();
        comparing = comparison;
        theme = LiveTheme.forInput(edit, getContext());
        heightLimit = dp(196);
        GradientDrawable surface = rounded(theme.background, 16);
        surface.setStroke(Math.max(1, dp(1) / 2), theme.border);
        setBackground(surface);
        setPadding(dp(6), dp(5), dp(6), dp(5));
        ScrollView scroll = new ScrollView(getContext());
        scroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        rows = new LinearLayout(getContext());
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows, new LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, -2));
        if (getParent() == null) {
            FrameLayout host = (FrameLayout) edit.getRootView();
            host.addView(this, new LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT));
        }
        setVisibility(INVISIBLE);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = Math.min(dp(352), MeasureSpec.getSize(widthSpec) - dp(24));
        super.onMeasure(MeasureSpec.makeMeasureSpec(Math.max(1, width), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(heightLimit, MeasureSpec.AT_MOST));
    }

    void position(FrameLayout host, EditText edit, ComposerToolbar toolbar, int safeTop) {
        if (!isOpen() || getHeight() == 0) return;
        int bottom = Math.round(toolbar.getY());
        int available = Math.max(0, bottom - safeTop);
        int desired = Math.min(dp(196), rows.getMeasuredHeight() + getPaddingTop() + getPaddingBottom());
        // A wrap-content reply window may initially contain only the quote and toolbar.
        if (desired > available) extraSpace.reserve(host, edit, desired - available);
        int limit = Math.max(1, Math.min(dp(196), available));
        if (heightLimit != limit) {
            heightLimit = limit;
            requestLayout();
        }
        if (getHeight() > available || !toolbar.isShown()) {
            setVisibility(INVISIBLE);
            return;
        }
        int right = Math.round(toolbar.getX()) + toolbar.getWidth();
        int left = Math.max(dp(12), Math.min(right - getWidth(), host.getWidth() - getWidth() - dp(12)));
        int top = bottom - getHeight();
        if (getX() != left) setX(left);
        if (getY() != top) setY(top);
        setVisibility(VISIBLE);
    }

    private LinearLayout row() {
        LinearLayout line = new LinearLayout(getContext());
        line.setBaselineAligned(false);
        rows.addView(line, new LinearLayout.LayoutParams(-1, -2));
        return line;
    }

    private void section(String title, String value, boolean highlight) {
        LinearLayout line = row();
        line.setPadding(dp(8), dp(5), dp(8), dp(5));
        TextView name = text(title);
        name.setTextColor(highlight ? accent() : theme.dark ? 0xffb8bbc3 : 0xff676c77);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setPaddingRelative(0, 0, dp(10), 0);
        line.addView(name, new LinearLayout.LayoutParams(-2, -2));
        TextView body = text(value);
        if (highlight) body.setTextColor(accent());
        line.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private TextView button(String title) {
        TextView button = text(title);
        button.setMinHeight(dp(44));
        button.setGravity(Gravity.CENTER);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(theme.dark ? 0x25ffffff : 0x15000000),
                null, rounded(Color.WHITE, 12)));
        button.setPadding(dp(4), dp(6), dp(4), dp(6));
        return button;
    }

    private TextView text(String value) {
        TextView text = new TextView(getContext());
        text.setTextSize(13);
        text.setTextColor(theme.primary);
        text.setText(value);
        return text;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int accent() { return theme.dark ? 0xff79b8ff : 0xff1465c4; }
    private int dp(int value) { return LiveTranslation.dp(getContext(), value); }
    private String label(String zh, String en) { return LiveTranslation.label(getContext(), zh, en); }
}
