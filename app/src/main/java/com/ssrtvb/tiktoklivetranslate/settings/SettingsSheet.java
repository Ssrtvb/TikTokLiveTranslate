package com.ssrtvb.tiktoklivetranslate.settings;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.ModSettingsActivity;
import com.ssrtvb.tiktoklivetranslate.ui.Fonts;
import com.ssrtvb.tiktoklivetranslate.ui.Palette;
import com.ssrtvb.tiktoklivetranslate.util.Safe;

import java.util.Locale;
import java.util.function.Function;

/** The same settings controls can be hosted by the settings page or a live input window. */
public abstract class SettingsSheet {
    private final Context context;
    private final Palette colors;
    private final boolean chinese;

    public SettingsSheet(Context context, Palette colors, Locale locale) {
        this.context = context;
        this.colors = colors;
        chinese = "zh".equals(locale.getLanguage());
    }

    public abstract void openSheet(View content);
    public abstract void closeSheet();
    protected int verticalInsets() { return 0; }

    public void chooseLanguage(boolean outgoing, Function<Runnable, Boolean> save) {
        String current = outgoing ? AiTranslationSettings.sendLanguage() : AiTranslationSettings.receiveLanguage();
        Function<String, Boolean> select = code -> save.apply(() -> {
            if (outgoing) AiTranslationSettings.setSendLanguage(code);
            else AiTranslationSettings.setReceiveLanguage(code);
        });
        LinearLayout content = sheetColumn();
        heading(content, t("目标语言", "Target language"));
        LinearLayout list = sheetColumn();
        for (String code : TranslationLanguages.CODES) {
            choice(list, languageLabel(code), code.equals(current), () -> {
                if (select.apply(code)) closeSheet();
            });
        }
        choice(list, t("自定义", "Custom"), !TranslationLanguages.isPreset(current), () ->
                input(t("自定义目标语言", "Custom target language"), current, InputType.TYPE_CLASS_TEXT, text -> {
                    if (text.length() > 64 || !text.matches("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*")) {
                        return t("请输入语言代码，例如 it、zh-Hant", "Enter a language code such as it or zh-Hant");
                    }
                    return select.apply(text) ? null : t("无法保存设置", "Could not save settings");
                }));
        content.addView(capped(list));
        openSheet(content);
    }

    public LinearLayout panel(View content, int bottomInset) {
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colors.card);
        float radius = dp(24);
        shape.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        panel.setBackground(shape);
        panel.setClickable(true);
        panelPadding(panel, bottomInset);
        View grab = new View(context);
        grab.setBackground(ModSettingsActivity.rounded(colors.textTertiary, dp(2)));
        grab.setAlpha(0.6f);
        LinearLayout.LayoutParams grabParams = new LinearLayout.LayoutParams(dp(32), dp(4));
        grabParams.gravity = Gravity.CENTER_HORIZONTAL;
        grabParams.bottomMargin = dp(12);
        panel.addView(grab, grabParams);
        panel.addView(content);
        return panel;
    }

    public void panelPadding(View panel, int bottomInset) {
        panel.setPadding(0, dp(10), 0, dp(8) + bottomInset);
    }

    protected void heading(LinearLayout content, String title) {
        TextView heading = new TextView(context);
        heading.setText(title);
        heading.setTextColor(colors.textPrimary);
        heading.setTextSize(17);
        heading.setTypeface(Fonts.bold(context));
        heading.setPadding(dp(20), 0, dp(20), dp(6));
        content.addView(heading);
    }

    protected View capped(View body) {
        ScrollView scroll = new ScrollView(context) {
            @Override protected void onMeasure(int width, int height) {
                int cap = (int) (getResources().getDisplayMetrics().heightPixels * 0.5f);
                int screen = getResources().getDisplayMetrics().heightPixels;
                cap = Math.min(cap, Math.max(dp(64), screen - verticalInsets() - dp(240)));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
            }
        };
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    public LinearLayout row(LinearLayout card) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean sheet = card instanceof SheetColumn;
        row.setMinimumHeight(dp(sheet ? 50 : 54));
        if (sheet) row.setPadding(dp(20), dp(9), dp(20), dp(9));
        else row.setPadding(dp(18), dp(11), dp(16), dp(11));
        row.setClipToPadding(false);
        // The card clips the press wash to its rounded corners.
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.pressed), null,
                new ColorDrawable(0xFFFFFFFF)));
        row.setClickable(true);
        row.setFocusable(true);
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    public LinearLayout texts(LinearLayout row, String title, String description) {
        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextColor(colors.textPrimary);
        titleView.setTextSize(16);
        titleView.setTypeface(Fonts.semibold(context));
        texts.addView(titleView);
        if (description != null) {
            TextView descriptionView = new TextView(context);
            descriptionView.setText(description);
            descriptionView.setTextColor(colors.textSecondary);
            descriptionView.setTextSize(13.5f);
            descriptionView.setLineSpacing(0, 1.08f);
            descriptionView.setTypeface(Fonts.regular(context));
            descriptionView.setPadding(0, dp(2), 0, 0);
            texts.addView(descriptionView);
        }
        texts.setContentDescription(description == null ? title : title + ". " + description);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        return texts;
    }

    private GradientDrawable radio(boolean on) {
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setSize(dp(22), dp(22));
        if (on) {
            circle.setColor(colors.background);
            circle.setStroke(dp(6.5f), colors.textPrimary);
        } else {
            circle.setColor(0);
            circle.setStroke(dp(2), colors.textTertiary);
        }
        return circle;
    }

    protected void choice(LinearLayout parent, String title, boolean selected, Runnable pick) {
        LinearLayout row = row(parent);
        texts(row, title, null);
        ImageView mark = new ImageView(context);
        mark.setImageDrawable(radio(selected));
        row.addView(mark, new LinearLayout.LayoutParams(dp(22), dp(22)));
        row.setSelected(selected);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.RadioButton");
                ModSettingsActivity.setAccessibilityChecked(info, selected);
            }
        });
        row.setOnClickListener(Safe.click("settings", view -> {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            pick.run();
        }));
    }

    protected void input(String title, String value, int type, Function<String, String> save) {
        LinearLayout content = sheetColumn();
        heading(content, title);
        EditText input = field(content, null, value, false, false);
        input.setInputType(type | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        button(content, t("保存", "Save"), () -> {
            String error = save.apply(input.getText().toString().trim());
            if (error == null) {
                input.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                closeSheet();
            } else input.setError(error);
        });
        openSheet(content);
    }

    protected EditText field(LinearLayout parent, String title, String value, boolean password, boolean multiline) {
        LinearLayout row = row(parent);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.START);
        row.setClickable(false);
        row.setFocusable(false);
        row.setBackground(null);
        if (title != null) {
            TextView label = new TextView(context);
            label.setText(title);
            label.setTextSize(13.5f);
            label.setTextColor(colors.textSecondary);
            label.setTypeface(Fonts.regular(context));
            row.addView(label);
        }
        EditText field = new EditText(context);
        field.setBackground(null);
        field.setPadding(0, dp(6), 0, dp(6));
        field.setTextSize(16);
        field.setTextColor(colors.textPrimary);
        field.setHintTextColor(colors.textTertiary);
        field.setTypeface(Fonts.regular(context));
        field.setInputType(InputType.TYPE_CLASS_TEXT | (password ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setSingleLine(!multiline);
        if (multiline) { field.setMinLines(2); field.setMaxLines(6); }
        field.setText(value);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(multiline ? 8192 : password ? 8192 : 2048)});
        if (password) field.setSaveEnabled(false);
        row.addView(field, new LinearLayout.LayoutParams(-1, -2));
        return field;
    }

    protected void button(LinearLayout parent, String text, Runnable action) {
        TextView button = new TextView(context);
        button.setText(text);
        button.setTextColor(colors.background);
        button.setTextSize(16);
        button.setTypeface(Fonts.semibold(context));
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, dp(13), 0, dp(13));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colors.textPrimary);
        shape.setCornerRadius(dp(14));
        button.setBackground(shape);
        button.setOnClickListener(Safe.click("settings", view -> action.run()));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(16), dp(12), dp(16), 0);
        parent.addView(button, params);
    }

    protected String languageLabel(String value) {
        if ("zh-Hans".equals(value)) return t("简体中文", "Chinese (Simplified)");
        if ("zh-Hant".equals(value)) return t("繁体中文", "Chinese (Traditional)");
        return TranslationLanguages.name(value);
    }

    @android.annotation.SuppressLint("ViewConstructor")
    private static final class SheetColumn extends LinearLayout {
        SheetColumn(Context context) {
            super(context);
            setOrientation(VERTICAL);
        }
    }

    protected LinearLayout sheetColumn() { return new SheetColumn(context); }

    public LinearLayout column() {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private String t(String zh, String en) { return chinese ? zh : en; }
    private int dp(float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }
}
