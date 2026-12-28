package com.ssrtvb.tiktoklivetranslate;

import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.SeekBar;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.settings.TranslationAppearance;
import com.ssrtvb.tiktoklivetranslate.ui.Fonts;
import com.ssrtvb.tiktoklivetranslate.util.Safe;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationSettingsPage.watcher;

/** Shared HEX editor, presets and RGB sliders for comments and captions. */
final class TranslationColorControls {
    private final LiveTranslationSettingsPage host;
    private final ModSettingsActivity.TranslationUi ui;

    TranslationColorControls(LiveTranslationSettingsPage host) {
        this.host = host;
        ui = host.ui;
    }

    void editCaptionColor(String title, String key, String current, String fallback) {
        LinearLayout page = ui.column();
        page.setPadding(0, host.dp(8), 0, 0);
        TextView preview = host.note(page, host.t("字幕预览：欢迎来到我的直播间！", "Caption preview: Welcome to my stream!"));
        preview.setTextSize(16);
        preview.setPadding(host.dp(16), host.dp(16), host.dp(16), host.dp(16));
        android.graphics.drawable.GradientDrawable surface = new android.graphics.drawable.GradientDrawable();
        surface.setColor(0xFF24262A);
        surface.setCornerRadius(host.dp(14));
        preview.setBackground(surface);
        LayoutParams previewParams = (LayoutParams) preview.getLayoutParams();
        previewParams.setMargins(host.dp(16), host.dp(4), host.dp(16), host.dp(12));
        preview.setLayoutParams(previewParams);
        LinearLayout fields = ui.card(page);
        ui.header(fields, title);
        // Captions store the resolved HEX, but the picker represents Default with an empty override.
        String override = current.equals(fallback) ? "" : current;
        EditText hex = addColorControls(fields, override, fallback, preview::setTextColor, null);
        ui.button(page, host.t("保存", "Save"), () -> {
            String normalized;
            try { normalized = TranslationAppearance.normalizeColor(hex.getText().toString()); }
            catch (IllegalArgumentException error) {
                hex.setError(host.t("请输入 #RRGGBB 格式的颜色", "Enter a color in #RRGGBB format"));
                hex.requestFocus();
                return;
            }
            String value = normalized.isEmpty() ? fallback : normalized;
            if (host.save(() -> AiTranslationSettings.setCaptionOption(key, value))) ui.closePage();
        });
        ui.openPage(title, page);
    }

    EditText addColorControls(LinearLayout fields, String current, String fallback,
                                      IntConsumer preview, Consumer<String> autoSave) {
        EditText hex = ui.field(fields, host.t("自定义 HEX 颜色", "Custom HEX color"), current, false, false);
        hex.setHint("#RRGGBB");
        // Let an eight-digit pasted color remain visible so validation can reject it,
        // rather than silently truncating it into a different, apparently valid color.
        hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        ColorPicker picker = new ColorPicker(color -> hex.setText(String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF)));
        fields.addView(picker, new LayoutParams(-1, -2));
        LinearLayout choices = ui.column();
        fields.addView(choices, new LayoutParams(-1, -2));
        choices.setPadding(host.dp(6), host.dp(6), host.dp(6), host.dp(6));
        String[] colors = {"", "#76E4BC", "#FFD166", "#FF9FC9", "#FFFFFF", "#C4B5FD"};
        String[] names = {fallback.isEmpty() ? host.t("默认（浅蓝）", "Default (light blue)") : host.t("默认", "Default"), host.t("薄荷绿", "Mint green"),
                host.t("暖黄", "Warm yellow"), host.t("粉色", "Pink"), host.t("白色", "White"), host.t("淡紫", "Lavender")};
        TextView[] presets = new TextView[colors.length];
        for (int start = 0; start < colors.length; start += 3) {
            LinearLayout row = new LinearLayout(host.activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            choices.addView(row, new LayoutParams(-1, -2));
            for (int index = start; index < Math.min(start + 3, colors.length); index++) {
                String color = colors[index];
                TextView preset = colorPreset(names[index], TranslationAppearance.resolveColor(color.isEmpty() ? fallback : color), () -> hex.setText(color));
                LayoutParams params = new LayoutParams(0, -1, 1);
                params.setMargins(host.dp(4), host.dp(4), host.dp(4), host.dp(4));
                row.addView(preset, params);
                presets[index] = preset;
            }
        }
        Runnable refreshPreview = () -> {
            String normalized;
            try { normalized = TranslationAppearance.normalizeColor(hex.getText().toString()); }
            catch (IllegalArgumentException error) {
                if (autoSave != null) hex.setError(host.t("请输入 #RRGGBB 格式的颜色", "Enter a color in #RRGGBB format"));
                return;
            }
            hex.setError(null);
            int color = TranslationAppearance.resolveColor(normalized.isEmpty() ? fallback : normalized);
            preview.accept(color);
            if (autoSave != null && !picker.tracking) autoSave.accept(normalized);
            picker.setColor(color);
            for (int i = 0; i < colors.length; i++) {
                TextView preset = presets[i];
                boolean selected = normalized.equals(colors[i]);
                if (preset.getBackground() == null || preset.isSelected() != selected) {
                    preset.setSelected(selected);
                    android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
                    shape.setColor(selected ? host.palette.pressed : host.palette.card);
                    shape.setCornerRadius(host.dp(10));
                    shape.setStroke(host.dp(selected ? 2 : 1), selected ? host.palette.textPrimary : host.palette.hairline);
                    preset.setBackground(new android.graphics.drawable.RippleDrawable(
                            android.content.res.ColorStateList.valueOf(host.palette.pressed), shape, null));
                }
            }
        };
        if (autoSave != null) picker.onRelease = refreshPreview;
        hex.addTextChangedListener(watcher(refreshPreview));
        refreshPreview.run();
        return hex;
    }

    private TextView colorPreset(String name, int color, Runnable pick) {
        TextView view = new TextView(host.activity);
        view.setText(name);
        view.setTextColor(host.palette.textPrimary);
        view.setTextSize(12);
        view.setTypeface(Fonts.regular(host.activity));
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(host.dp(48));
        view.setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(8));
        android.graphics.drawable.GradientDrawable swatch = new android.graphics.drawable.GradientDrawable();
        swatch.setColor(color);
        swatch.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        swatch.setStroke(host.dp(1), 0x55333333);
        swatch.setBounds(0, 0, host.dp(14), host.dp(14));
        view.setCompoundDrawables(null, swatch, null, null);
        view.setCompoundDrawablePadding(host.dp(4));
        view.setFocusable(true);
        view.setOnClickListener(Safe.click("settings", ignored -> pick.run()));
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.RadioButton");
                ModSettingsActivity.setAccessibilityChecked(info, host.isSelected());
            }
        });
        return view;
    }

    /** Native sliders keep touch, keyboard and screen-reader color selection available. */
    private final class ColorPicker extends LinearLayout {
        private final SeekBar[] channels = new SeekBar[3];
        private final android.graphics.drawable.GradientDrawable[] tracks = new android.graphics.drawable.GradientDrawable[3];
        private final TextView[] values = new TextView[3];
        private final Consumer<Integer> picked;
        private boolean updating, tracking;
        private Runnable onRelease;

        ColorPicker(Consumer<Integer> picked) {
            super(host.activity);
            this.picked = picked;
            setOrientation(VERTICAL);
            setPadding(host.dp(18), host.dp(2), host.dp(18), host.dp(6));
            String[] names = {host.t("红色 R", "Red R"), host.t("绿色 G", "Green G"), host.t("蓝色 B", "Blue B")};
            for (int i = 0; i < channels.length; i++) {
                LinearLayout row = new LinearLayout(host.activity);
                row.setGravity(Gravity.CENTER_VERTICAL);
                addView(row, new LayoutParams(-1, host.dp(48)));
                TextView name = new TextView(host.activity);
                name.setText(names[i]);
                name.setTextColor(host.palette.textSecondary);
                name.setTextSize(13);
                name.setTypeface(Fonts.regular(host.activity));
                name.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(name, new LayoutParams(host.dp(58), -2));
                SeekBar channel = new SeekBar(host.activity);
                channel.setMax(255);
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    channel.setMinHeight(host.dp(6));
                    channel.setMaxHeight(host.dp(6));
                }
                channel.setMinimumHeight(host.dp(48));
                channel.setContentDescription(names[i]);
                channel.setThumbTintList(android.content.res.ColorStateList.valueOf(host.palette.textPrimary));
                android.graphics.drawable.GradientDrawable track = new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{android.graphics.Color.BLACK, android.graphics.Color.WHITE});
                track.setCornerRadius(host.dp(3));
                track.setSize(host.dp(220), host.dp(6));
                channel.setProgressDrawable(track);
                channel.setProgressTintList(null);
                channel.setProgressBackgroundTintList(null);
                tracks[i] = track;
                row.addView(channel, new LayoutParams(0, host.dp(48), 1));
                TextView value = new TextView(host.activity);
                value.setTextColor(host.palette.textSecondary);
                value.setTextSize(13);
                value.setTypeface(Fonts.regular(host.activity));
                value.setGravity(Gravity.END);
                value.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(value, new LayoutParams(host.dp(34), -2));
                channels[i] = channel;
                values[i] = value;
                channel.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        if (!updating && fromUser) ColorPicker.this.picked.accept(currentColor());
                    }
                    @Override public void onStartTrackingTouch(SeekBar seekBar) {
                        tracking = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    @Override public void onStopTrackingTouch(SeekBar seekBar) {
                        tracking = false;
                        getParent().requestDisallowInterceptTouchEvent(false);
                        if (onRelease != null) onRelease.run();
                    }
                });
            }
        }

        private int currentColor() {
            return android.graphics.Color.rgb(channels[0].getProgress(), channels[1].getProgress(), channels[2].getProgress());
        }

        void setColor(int color) {
            updating = true;
            try {
                for (int i = 0; i < channels.length; i++) {
                    int shift = (2 - i) * 8;
                    int value = color >> shift & 255;
                    channels[i].setProgress(value);
                    values[i].setText(String.format(Locale.ROOT, "%d", value));
                    int minimum = color & ~(255 << shift);
                    int maximum = minimum | (255 << shift);
                    // Replacing the drawable during a drag resets its bounds to the
                    // full touch-target height. Keep its laid-out track and recolor it.
                    tracks[i].setColors(new int[]{minimum, maximum});
                }
            } finally { updating = false; }
        }
    }
}
