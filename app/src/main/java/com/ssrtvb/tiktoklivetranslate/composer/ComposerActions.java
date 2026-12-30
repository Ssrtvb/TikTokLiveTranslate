package com.ssrtvb.tiktoklivetranslate.composer;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.ui.Glyph;
import com.ssrtvb.tiktoklivetranslate.ui.LiveTheme;

import java.util.function.Consumer;

/** Inline tools share the native editor window and never take the keyboard's focus. */
final class ComposerActions extends FrameLayout {
    private static final int MAX_COMPARISON_DP = 160;
    private final ComposerDialogSpace extraSpace = new ComposerDialogSpace();
    private LiveTheme theme;
    private LinearLayout comparisonRows;
    private int comparisonWidth;
    private int heightLimit;

    ComposerActions(Context context) {
        super(context);
        setVisibility(GONE);
        setClickable(true);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        setElevation(dp(3));
    }

    boolean isOpen() { return getChildCount() != 0; }
    boolean isComparison() { return comparisonRows != null; }
    boolean isTonePicker() { return isOpen() && !isComparison(); }

    void close() {
        if (!isOpen()) return;
        setVisibility(GONE);
        extraSpace.release();
        comparisonRows = null;
        removeAllViews();
    }

    void tones(EditText edit, Consumer<String> onPick) {
        open(edit);
        GradientDrawable surface = rounded(theme.background);
        surface.setStroke(hairline(), theme.border);
        setBackground(new InsetDrawable(surface, 0, dp(6), 0, dp(6)));
        setPadding(dp(2), 0, dp(2), 0);
        LinearLayout bar = horizontal();
        addView(bar, new LayoutParams(-1, -1));
        // Only the choices scroll on very narrow screens or with large fonts. Close stays reachable.
        HorizontalScrollView scroll = new HorizontalScrollView(getContext());
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        bar.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout choices = horizontal();
        scroll.addView(choices, new LayoutParams(-2, -1));
        for (Tone tone : Tone.values()) {
            TextView option = button(label(tone.zh, tone.en));
            option.setContentDescription(label(tone.description, tone.instruction));
            option.setOnClickListener(view -> {
                if (!view.isShown() || !isTonePicker()) return;
                close();
                onPick.accept(tone.instruction);
            });
            choices.addView(option, new LinearLayout.LayoutParams(-2, -1, 1));
        }
        TextView dismiss = button("×");
        dismiss.setTextSize(20);
        dismiss.setContentDescription(label("收起", "Close"));
        dismiss.setTextColor(accent());
        dismiss.setOnClickListener(view -> close());
        bar.addView(dismiss, new LinearLayout.LayoutParams(dp(44), -1));
    }

    void comparison(EditText edit, String original, String back) {
        open(edit);
        float radius = dp(16);
        GradientDrawable surface = rounded(theme.background);
        surface.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        surface.setStroke(hairline(), theme.border);
        setBackground(surface);
        setPadding(dp(12), 0, dp(6), 0);
        comparisonWidth = dp(ComposerToolbar.COMPARISON_MIN_WIDTH_DP);
        heightLimit = dp(MAX_COMPARISON_DP);
        ScrollView scroll = new ScrollView(getContext());
        scroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        comparisonRows = new LinearLayout(getContext());
        comparisonRows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(comparisonRows, new LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, -2));

        LinearLayout source = section(label("原句", "Original"), text(original), false);
        source.setPaddingRelative(0, dp(10), dp(6), 0);
        TextView result = text(back);
        result.setMinimumHeight(dp(44));
        result.setGravity(Gravity.CENTER_VERTICAL);
        result.setPaddingRelative(0, dp(4), dp(4), dp(4));
        LinearLayout line = section(label("回译", "Back"), result, true);
        TextView toggle = button(label("对照", "Compare"));
        toggle.setTextSize(12);
        toggle.setTextColor(muted());
        line.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
        View.OnClickListener expand = view -> {
            if (!view.isShown()) return;
            extraSpace.release();
            scroll.scrollTo(0, 0);
            showOriginal(source, result, toggle, source.getVisibility() != VISIBLE);
        };
        toggle.setOnClickListener(expand);
        result.setOnClickListener(expand);
        showOriginal(source, result, toggle, false);
    }

    private void showOriginal(View source, TextView result, TextView toggle, boolean expanded) {
        source.setVisibility(expanded ? VISIBLE : GONE);
        result.setMaxLines(expanded ? Integer.MAX_VALUE : 2);
        result.setEllipsize(expanded ? null : TextUtils.TruncateAt.END);
        toggle.setText(expanded ? label("收起", "Collapse") : label("对照", "Compare"));
        Glyph.Kind arrow = expanded ? Glyph.Kind.CHEVRON_UP : Glyph.Kind.CHEVRON_DOWN;
        toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, new Glyph(arrow, muted(), dp(14)), null);
    }

    private LinearLayout section(String title, TextView body, boolean highlight) {
        LinearLayout line = new LinearLayout(getContext());
        line.setBaselineAligned(false);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(title);
        name.setTextColor(highlight ? accent() : muted());
        name.setPaddingRelative(0, 0, dp(8), 0);
        line.addView(name, new LinearLayout.LayoutParams(-2, -2));
        if (highlight) body.setTextColor(accent());
        line.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
        comparisonRows.addView(line, new LinearLayout.LayoutParams(-1, -2));
        return line;
    }

    @android.annotation.SuppressLint("RtlHardcoded") // The toolbar is positioned in window coordinates.
    private void open(EditText edit) {
        close();
        theme = LiveTheme.forInput(edit, getContext());
        if (getParent() == null) {
            FrameLayout host = (FrameLayout) edit.getRootView();
            host.addView(this, new LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT));
        }
        setVisibility(INVISIBLE);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int available = MeasureSpec.getSize(widthSpec);
        int width = isComparison() ? Math.min(comparisonWidth, available) : Math.min(dp(314), available - dp(24));
        int height = isComparison() ? MeasureSpec.makeMeasureSpec(heightLimit, MeasureSpec.AT_MOST)
                : MeasureSpec.makeMeasureSpec(dp(44), MeasureSpec.EXACTLY);
        super.onMeasure(MeasureSpec.makeMeasureSpec(Math.max(1, width), MeasureSpec.EXACTLY), height);
    }

    void position(FrameLayout host, EditText edit, ComposerToolbar toolbar, int safeTop) {
        if (!isOpen() || getHeight() == 0) return;
        int top = Math.round(toolbar.getY());
        int left = Math.round(toolbar.getX());
        if (isComparison()) {
            int available = Math.max(0, top - safeTop);
            int desired = Math.min(dp(MAX_COMPARISON_DP), comparisonRows.getMeasuredHeight());
            if (desired > available) extraSpace.reserve(host, edit, desired - available);
            int limit = Math.max(1, Math.min(dp(MAX_COMPARISON_DP), available));
            if (heightLimit != limit || comparisonWidth != toolbar.getWidth()) {
                heightLimit = limit;
                comparisonWidth = toolbar.getWidth();
                requestLayout();
            }
            top -= getHeight();
        } else {
            int right = Math.min(host.getWidth() - dp(12), left + toolbar.getWidth());
            left = Math.max(dp(12), right - getWidth());
        }
        if (getX() != left) setX(left);
        if (getY() != top) setY(top);
        setVisibility(top >= safeTop ? VISIBLE : INVISIBLE);
    }

    private LinearLayout horizontal() {
        LinearLayout line = new LinearLayout(getContext());
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setBaselineAligned(false);
        GradientDrawable divider = new GradientDrawable();
        divider.setColor(theme.border);
        divider.setSize(hairline(), dp(14));
        line.setDividerDrawable(divider);
        line.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        line.setDividerPadding(dp(15));
        return line;
    }

    private TextView button(String title) {
        TextView button = text(title);
        button.setMinWidth(dp(44));
        button.setMinimumHeight(dp(44));
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(theme.dark ? 0x25ffffff : 0x15000000),
                null, rounded(Color.WHITE)));
        button.setPadding(dp(4), 0, dp(4), 0);
        return button;
    }

    private TextView text(String value) {
        TextView text = new TextView(getContext());
        text.setTextSize(13);
        text.setIncludeFontPadding(false);
        text.setTextColor(theme.primary);
        text.setText(value);
        return text;
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(16));
        return shape;
    }

    private int hairline() { return Math.max(1, dp(1) / 2); }
    private int accent() { return theme.dark ? 0xff79b8ff : 0xff1465c4; }
    private int muted() { return theme.dark ? 0xffb8bbc3 : 0xff676c77; }
    private int dp(int value) { return LiveTranslation.dp(getContext(), value); }
    private String label(String zh, String en) { return LiveTranslation.label(getContext(), zh, en); }

    private enum Tone {
        NATURAL("自然", "Natural", "自然口语", "Natural and conversational"),
        POLITE("礼貌", "Polite", "礼貌正式", "Polite and formal"),
        FUNNY("幽默", "Funny", "幽默调侃", "Playfully humorous"),
        CUTE("可爱", "Cute", "可爱亲切", "Cute and friendly"),
        DIRECT("简短", "Direct", "简短直接", "Short and direct");

        final String zh, en, description, instruction;

        Tone(String zh, String en, String description, String instruction) {
            this.zh = zh;
            this.en = en;
            this.description = description;
            this.instruction = instruction;
        }
    }
}
