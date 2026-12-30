package com.ssrtvb.tiktoklivetranslate.settings;

import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.ModSettingsActivity;
import com.ssrtvb.tiktoklivetranslate.caption.CaptionLines;
import com.ssrtvb.tiktoklivetranslate.comment.TranslationCopyIcon;
import com.ssrtvb.tiktoklivetranslate.comment.TranslationIcon;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.CaptionOptions;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.CaptionStyle;
import com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.DetailPage;
import com.ssrtvb.tiktoklivetranslate.ui.Fonts;
import com.ssrtvb.tiktoklivetranslate.ui.Toggle;
import com.ssrtvb.tiktoklivetranslate.util.Safe;

import java.util.Locale;
import java.util.function.Function;
import java.util.function.IntConsumer;

import static com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.index;
import static com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage.sync;

/** Appearance previews, reveal animation and quick actions. */
final class TranslationDisplayPages {
    private final LiveTranslationSettingsPage host;
    private final ModSettingsActivity.TranslationUi ui;
    private final TranslationColorControls colors;

    TranslationDisplayPages(LiveTranslationSettingsPage host) {
        this.host = host;
        ui = host.ui;
        colors = new TranslationColorControls(host);
    }

    void editCaptionStyle() {
        ui.openPage(host.t("字幕外观", "Caption appearance"), new CaptionStylePage());
    }

    private class PreviewPage extends DetailPage {
        final LinearLayout preview = ui.column();
        private final GradientDrawable previewFade = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{host.palette.background, host.palette.background & 0x00ffffff});
        private final android.view.ViewTreeObserver.OnScrollChangedListener pin = this::pinPreview;

        PreviewPage() {
            super(host);
            preview.setPadding(host.dp(16), host.dp(6), host.dp(16), host.dp(10));
            preview.setBackgroundColor(host.palette.background);
            // Keep the preview above scrolling rows, without casting an elevation shadow.
            preview.setOutlineProvider(null);
            preview.setTranslationZ(host.dp(1));
            preview.setClickable(true);
            addView(preview, new LayoutParams(-1, -2));
            getOverlay().add(previewFade);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnScrollChangedListener(pin);
        }

        @Override protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnScrollChangedListener(pin);
            super.onDetachedFromWindow();
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            pinPreview();
        }

        // Let tall samples scroll away on small screens so controls remain reachable.
        private void pinPreview() {
            android.view.ViewParent parent = getParent();
            while (parent != null && !(parent instanceof android.widget.ScrollView)) parent = parent.getParent();
            if (parent == null) return;
            View viewport = (View) parent;
            int offset = viewport.getHeight() > 2 * preview.getHeight() + host.dp(56)
                    ? Math.max(0, viewport.getScrollY()) : 0;
            preview.setTranslationY(offset);
            int edge = preview.getBottom() + offset;
            int fadeHeight = host.dp(24);
            previewFade.setBounds(0, edge, getWidth(), edge + fadeHeight);
            previewFade.setAlpha(Math.round(255 * Math.min(1f, offset / (float) fadeHeight)));
        }
    }

    void editCommentStyle() {
        PreviewPage page = new PreviewPage();
        TextView sample = new TextView(host.activity);
        sample.setTextSize(16);
        sample.setTextColor(0xffffffff);
        sample.setLineSpacing(host.dp(3), 1f);
        sample.setPadding(host.dp(18), host.dp(18), host.dp(18), host.dp(18));
        GradientDrawable backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff354354, 0xff252433, 0xff433840});
        backdrop.setCornerRadius(host.dp(18));
        sample.setBackground(backdrop);
        page.preview.addView(sample, new LayoutParams(-1, -2));
        IntConsumer render = color -> {
            SpannableStringBuilder text = new SpannableStringBuilder("Alex  ");
            text.setSpan(new ForegroundColorSpan(0xffbec6d3), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int originalStart = text.length();
            text.append(host.t("How are you today?", "你今天过得怎么样？"));
            text.setSpan(new ForegroundColorSpan(0xffffffff), originalStart, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (AiTranslationSettings.manualTranslationEnabled())
                new TranslationIcon.Translate(0xffffffff, host.t("翻译这条评论", "Translate this comment")).appendTo(text);
            text.append('\n');
            int start = text.length();
            text.append(host.t("你今天过得怎么样？", "How are you today?"));
            text.setSpan(new RelativeSizeSpan(AiTranslationSettings.translationTextSizePercent() / 100f),
                    start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new ForegroundColorSpan(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (AiTranslationSettings.retranslationEnabled())
                new TranslationIcon.Retranslate(color, host.t("重译", "Retranslate")).appendTo(text);
            if (AiTranslationSettings.copyTranslationEnabled())
                new TranslationCopyIcon(color, host.t("复制译文", "Copy translation")).appendTo(text);
            sample.setText(text);
        };
        page.updates.add(() -> render.accept(TranslationAppearance.resolveColor(AiTranslationSettings.translationColor())));
        LinearLayout fields = ui.card(page);
        page.option(fields, host.t("译文字号", "Translation text size"), this::chooseTranslationTextSize,
                () -> AiTranslationSettings.translationTextSizePercent() + "%");
        ui.header(page, host.t("译文颜色", "Translation color"));
        EditText color = colors.addColorControls(ui.card(page), AiTranslationSettings.translationColor(), "", render,
                value -> {
                    if (!value.equals(AiTranslationSettings.translationColor())) {
                        host.save(() -> AiTranslationSettings.setTranslationColor(value));
                    }
                });
        LinearLayout reset = ui.card(page);
        ((LayoutParams) reset.getLayoutParams()).topMargin = host.dp(16);
        host.navigation(reset, host.t("恢复默认样式", "Reset style"), () -> {
            if (host.save(AiTranslationSettings::resetCommentStyle)) {
                color.setText("");
                host.toast(host.t("已恢复默认样式", "Style reset"));
            }
        });
        ui.openPage(host.t("评论外观", "Comment appearance"), page);
    }

    private final class CaptionStylePage extends PreviewPage {
        private final LinearLayout sample = ui.column();
        private final CaptionLines live = new CaptionLines(host.activity, true);
        private final CaptionLines older = new CaptionLines(host.activity, false);
        private final CaptionLines latest = new CaptionLines(host.activity, false);
        private final TextView liveTab, historyTab;
        private final LinearLayout liveFields, historyFields;
        private boolean history;

        CaptionStylePage() {
            LinearLayout tabs = new LinearLayout(host.activity);
            tabs.setBackground(ModSettingsActivity.rounded(host.palette.dark ? host.palette.card : 0xffe6e6e9, host.dp(12)));
            tabs.setPadding(host.dp(3), host.dp(3), host.dp(3), host.dp(3));
            preview.addView(tabs, new LayoutParams(-1, -2));
            liveTab = tab(tabs, host.t("实时字幕", "Live captions"), false);
            historyTab = tab(tabs, host.t("历史记录", "History"), true);
            LinearLayout scene = ui.column();
            GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xff52677c, 0xff817087, 0xffa78d80});
            gradient.setCornerRadius(host.dp(18));
            scene.setBackground(gradient);
            scene.setPadding(host.dp(12), host.dp(14), host.dp(12), host.dp(14));
            LayoutParams bounds = new LayoutParams(-1, -2);
            bounds.topMargin = host.dp(10);
            preview.addView(scene, bounds);
            scene.addView(sample, new LayoutParams(-1, -2));
            sample.addView(live);
            sample.addView(older);
            sample.addView(latest);
            older.setAlpha(CaptionLines.HISTORY_ALPHA);

            liveFields = styleFields(false);
            historyFields = styleFields(true);
            ui.header(this, host.t("重置", "Reset"));
            LinearLayout reset = ui.card(this);
            host.navigation(reset, host.t("恢复默认样式", "Reset style"), () -> {
                if (host.save(() -> AiTranslationSettings.resetCaptionStyle(history))) {
                    host.toast(history ? host.t("已恢复历史记录样式", "History style reset") : host.t("已恢复实时字幕样式", "Live style reset"));
                }
            });
        }

        private LinearLayout styleFields(boolean expanded) {
            LinearLayout group = ui.column();
            addView(group, new LayoutParams(-1, -2));
            java.util.function.Supplier<CaptionStyle> style = () -> AiTranslationSettings.captions().style(expanded);
            String prefix = style.get().prefix;
            String mode = AiTranslationSettings.captions().mode;
            boolean transcript = CaptionOptions.ORIGINAL.equals(mode);
            LinearLayout fields = ui.card(group);
            if (CaptionOptions.BOTH.equals(mode)) {
                number(fields, host.t("原文字号", "Transcript size"), prefix + "source_size", 10, 24, " sp",
                        new int[]{10, 12, 13, 14, 16, 18, 20, 24}, () -> style.get().sourceSize);
                color(fields, host.t("原文颜色", "Transcript color"), prefix + "source_color", CaptionStyle.SOURCE_COLOR,
                        () -> style.get().sourceColor);
            }
            number(fields, transcript ? host.t("字幕字号", "Caption size") : host.t("译文字号", "Translation size"),
                    prefix + "target_size", 10, 30, " sp", new int[]{12, 14, 15, 16, 17, 18, 20, 22, 24, 30},
                    () -> style.get().targetSize);
            color(fields, transcript ? host.t("字幕颜色", "Caption color") : host.t("译文颜色", "Translation color"),
                    prefix + "target_color", CaptionStyle.TARGET_COLOR, () -> style.get().targetColor);
            Toggle medium = ui.toggle(fields, transcript ? host.t("字幕加粗", "Bold captions") : host.t("译文加粗", "Bold translations"),
                    null, () -> style.get().medium,
                    value -> host.save(() -> AiTranslationSettings.setCaptionOption(prefix + "medium", value)));
            Toggle shadow = ui.toggle(fields, host.t("文字阴影", "Text shadow"), null, () -> style.get().shadow,
                    value -> host.save(() -> AiTranslationSettings.setCaptionOption(prefix + "shadow", value)));
            updates.add(() -> {
                sync(medium, style.get().medium);
                sync(shadow, style.get().shadow);
            });
            ui.header(group, host.t("显示", "Display"));
            LinearLayout display = ui.card(group);
            number(display, host.t("背景不透明度", "Background opacity"), prefix + "opacity", 0, 100, "%",
                    new int[]{0, 15, 30, 50, 55, 70, 78, 85, 100}, () -> style.get().opacity);
            if (expanded) {
                number(display, host.t("历史字幕数量", "Caption history"), "limit", 50, 1000, host.t(" 条", " lines"),
                        new int[]{50, 100, 200, 500, 1000}, () -> AiTranslationSettings.captions().limit);
            } else {
                number(display, host.t("字幕消失时间", "Hide captions after"), "seconds", 1, 60, host.t(" 秒", " s"),
                        new int[]{2, 3, 5, 8, 10, 15}, () -> AiTranslationSettings.captions().seconds);
            }
            return group;
        }

        private TextView tab(LinearLayout tabs, String title, boolean expanded) {
            TextView tab = new TextView(host.activity);
            tab.setText(title);
            tab.setTextSize(14);
            tab.setGravity(Gravity.CENTER);
            tab.setMinHeight(host.dp(38));
            tab.setOnClickListener(Safe.click("settings", v -> selectStyle(expanded)));
            tabs.addView(tab, new LayoutParams(0, -2, 1));
            return tab;
        }

        private void selectStyle(boolean expanded) {
            history = expanded;
            liveFields.setVisibility(history ? View.GONE : View.VISIBLE);
            historyFields.setVisibility(history ? View.VISIBLE : View.GONE);
            for (TextView tab : new TextView[]{liveTab, historyTab}) {
                boolean selected = (tab == historyTab) == expanded;
                tab.setSelected(selected);
                tab.setBackground(selected ? ModSettingsActivity.rounded(host.palette.dark ? host.palette.trackOff : host.palette.card, host.dp(10)) : null);
                tab.setTextColor(selected ? host.palette.textPrimary : host.palette.textSecondary);
                tab.setTypeface(selected ? Fonts.semibold(host.activity) : Fonts.regular(host.activity));
            }
            CaptionOptions options = AiTranslationSettings.captions();
            sample.setBackground(CaptionLines.background(host.activity, options.style(history).opacity));
            sample.setPadding(0, history ? host.dp(10) : 0, 0, 0);
            live.setVisibility(history ? View.GONE : View.VISIBLE);
            older.setVisibility(history ? View.VISIBLE : View.GONE);
            latest.setVisibility(history ? View.VISIBLE : View.GONE);
            if (history) {
                older.bind(options, "Emma", CaptionLines.GUESTS[0], host.t("Hi, everyone!", "大家好！"),
                        host.t("大家好！", "Hi, everyone!"), false);
            }
            (history ? latest : live).bind(options, "Alex", CaptionLines.HOST,
                    host.t("Welcome to my stream!", "欢迎来到我的直播间！"),
                    host.t("欢迎来到我的直播间！", "Welcome to my stream!"), false);
        }

        @Override void refresh() {
            super.refresh();
            selectStyle(history);
        }

        private void number(LinearLayout fields, String title, String key, int min, int max, String unit,
                            int[] choices, java.util.function.IntSupplier current) {
            option(fields, title, () -> {
                String[] values = new String[choices.length + 1];
                String[] names = new String[values.length];
                for (int i = 0; i < choices.length; i++) {
                    values[i] = Integer.toString(choices[i]);
                    names[i] = String.format(Locale.getDefault(), "%d%s", choices[i], unit);
                }
                values[choices.length] = "custom";
                names[choices.length] = host.t("自定义", "Custom");
                String value = Integer.toString(current.getAsInt());
                String range = min + "–" + max;
                Function<String, String> accept = host.numberSaver(min, max,
                        host.t("请输入整数 ", "Enter an integer from ") + range,
                        number -> AiTranslationSettings.setCaptionOption(key, number));
                host.choose(title, values, names, index(values, value) < 0 ? "custom" : value, choice -> {
                    if (choice.equals("custom")) ui.input(title + " (" + range + ")", value, InputType.TYPE_CLASS_NUMBER, accept);
                    else accept.apply(choice);
                });
            }, () -> String.format(Locale.getDefault(), "%d%s", current.getAsInt(), unit));
        }

        private void color(LinearLayout fields, String title, String key, String fallback,
                           java.util.function.Supplier<String> current) {
            option(fields, title, () -> colors.editCaptionColor(title, key, current.get(), fallback), current);
        }
    }

    private void chooseTranslationTextSize() {
        String[] values = {"60", "75", "90", "100", "110", "125", "150", "custom"};
        String[] labels = {"60%", "75%", "90%" + host.t("（默认）", " (default)"), "100%", "110%", "125%", "150%", host.t("自定义", "Custom")};
        String current = Integer.toString(AiTranslationSettings.translationTextSizePercent());
        Function<String, String> saveSize = host.numberSaver(60, 150,
                host.t("请输入 60–150 之间的整数", "Enter a whole number from 60 to 150"),
                AiTranslationSettings::setTranslationTextSizePercent);
        host.choose(host.t("译文字号", "Translation text size"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) { saveSize.apply(value); return; }
                    ui.input(host.t("自定义译文字号（60–150%）", "Custom translation text size (60–150%)"), current,
                            InputType.TYPE_CLASS_NUMBER, saveSize);
                });
    }

    void editAnimationSettings() {
        DetailPage page = new DetailPage(host);
        page.setPadding(0, host.dp(8), 0, 0);
        LinearLayout master = ui.card(page);
        LinearLayout options = ui.column();
        Toggle enabled = ui.toggle(master, host.t("启用翻译动画", "Enable gradual reveal"),
                host.t("让评论和字幕译文逐字或逐段出现。", "Reveal translated comments and captions character by character or in small chunks."),
                AiTranslationSettings::animatedTranslationEnabled,
                value -> host.save(() -> AiTranslationSettings.setAnimatedTranslationEnabled(value)));
        page.updates.add(() -> {
            sync(enabled, AiTranslationSettings.animatedTranslationEnabled());
            options.setVisibility(enabled.checked() ? View.VISIBLE : View.GONE);
        });
        page.addView(options, new LayoutParams(-1, -2));
        ui.header(options, host.t("动画设置", "Animation settings"));
        LinearLayout fields = ui.card(options);
        String timing = host.t("显示时机", "When to reveal");
        page.option(fields, timing, () -> host.choose(timing, new String[]{"live", "complete"},
                new String[]{host.t("边接收边显示", "As text arrives"), host.t("完整返回后播放", "After the complete result")},
                AiTranslationSettings.revealAfterComplete() ? "complete" : "live",
                value -> host.save(() -> AiTranslationSettings.setRevealAfterComplete("complete".equals(value)))),
                this::revealTimingLabel);
        page.option(fields, host.t("播放时长", "Playback duration"), this::chooseRevealDuration,
                () -> revealDurationLabel(AiTranslationSettings.revealDurationMillis()));
        String style = host.t("显示方式", "Reveal style");
        page.option(fields, style, () -> host.choose(style, new String[]{"character", "chunks"},
                new String[]{host.t("逐字", "Character by character"), host.t("小段（默认）", "Small chunks (default)")},
                AiTranslationSettings.revealByCharacter() ? "character" : "chunks",
                value -> host.save(() -> AiTranslationSettings.setRevealByCharacter("character".equals(value)))),
                this::revealStyleLabel);
        ui.openPage(host.t("翻译动画", "Translation animation"), page);
    }

    private String revealTimingLabel() {
        return AiTranslationSettings.revealAfterComplete()
                ? host.t("完整返回后播放", "After the complete result") : host.t("边接收边显示", "As text arrives");
    }

    private String revealDurationLabel(int millis) { return millis + host.t(" 毫秒", " ms"); }

    String revealStyleLabel() {
        return AiTranslationSettings.revealByCharacter()
                ? host.t("逐字", "Character by character") : host.t("小段", "Small chunks");
    }

    private void chooseRevealDuration() {
        String[] values = {"300", "600", "1200", "custom"};
        String[] labels = {revealDurationLabel(300), revealDurationLabel(600) + host.t("（默认）", " (default)"),
                revealDurationLabel(1200), host.t("自定义", "Custom")};
        String current = Integer.toString(AiTranslationSettings.revealDurationMillis());
        Function<String, String> saveDuration = host.numberSaver(
                AiTranslationSettings.MIN_REVEAL_DURATION_MILLIS, AiTranslationSettings.MAX_REVEAL_DURATION_MILLIS,
                host.t("请输入 100–5000 之间的整数毫秒数", "Enter a whole number from 100 to 5000 ms"),
                AiTranslationSettings::setRevealDurationMillis);
        host.choose(host.t("播放时长", "Playback duration"), values, labels,
                index(values, current) < 0 ? "custom" : current, value -> {
                    if (!"custom".equals(value)) {
                        saveDuration.apply(value);
                        return;
                    }
                    ui.input(host.t("自定义播放时长（100–5000 毫秒）", "Custom playback duration (100–5000 ms)"),
                            Integer.toString(AiTranslationSettings.revealDurationMillis()), InputType.TYPE_CLASS_NUMBER, saveDuration);
                });
    }

    void editQuickActions() {
        ui.openPage(host.t("快捷功能", "Quick actions"), new QuickActionsPage());
    }

    private final class QuickActionsPage extends DetailPage {
        private final Toggle manualTranslation;
        private final Toggle manualRetry;
        private final Toggle retranslation;
        private final Toggle copyTranslation;
        private final Toggle composerLanguageShortcut, replySuggestion, backTranslation, quickTone;

        QuickActionsPage() {
            super(host);
            ui.header(this, host.t("评论操作", "Comment actions"));
            LinearLayout fields = ui.card(this);
            manualTranslation = ui.toggle(fields, host.t("手动翻译", "Manual translation"),
                    host.t("在未译评论末尾显示翻译图标。", "Show a translate icon after untranslated comments."),
                    AiTranslationSettings::manualTranslationEnabled,
                    value -> {
                        if (!value && "manual".equals(AiTranslationSettings.commentScope())) {
                            refresh();
                            ui.showInfo(host.t("手动翻译", "Manual translation"),
                                    host.t("请先在评论翻译中更改「仅手动翻译」范围。", "Change the manual-only comment scope first."));
                        } else host.save(() -> AiTranslationSettings.setManualTranslationEnabled(value));
                    });
            manualRetry = ui.toggle(fields, host.t("手动重试", "Manual retry"),
                    host.t("评论翻译失败时，点击「重试」再次翻译。", "Show Retry when a comment translation fails."),
                    AiTranslationSettings::manualRetryEnabled,
                    value -> host.save(() -> AiTranslationSettings.setManualRetryEnabled(value)));
            retranslation = ui.toggle(fields, host.t("重新翻译", "Retranslate"),
                    host.t("在完整译文末尾显示重译图标。", "Show a retranslate icon after complete translations."),
                    AiTranslationSettings::retranslationEnabled,
                    value -> host.save(() -> AiTranslationSettings.setRetranslationEnabled(value)));
            copyTranslation = ui.toggle(fields, host.t("复制译文", "Copy translations"),
                    host.t("在完整译文末尾显示复制图标。", "Show a copy icon after complete translations."),
                    AiTranslationSettings::copyTranslationEnabled,
                    value -> host.save(() -> AiTranslationSettings.setCopyTranslationEnabled(value)));
            ui.header(this, host.t("输入框操作", "Composer actions"));
            LinearLayout composer = ui.card(this);
            composerLanguageShortcut = ui.toggle(composer, host.t("快捷切换目标语言", "Quick language switching"),
                    host.t("在输入框工具条显示目标语言入口。", "Show the target language in the composer toolbar."),
                    AiTranslationSettings::composerLanguageShortcutEnabled,
                    value -> host.save(() -> AiTranslationSettings.setComposerLanguageShortcutEnabled(value)));
            replySuggestion = ui.toggle(composer, host.t("回复语言建议", "Reply language suggestions"),
                    host.t("按原评论语言推荐本次回复的目标语言。", "Suggest a language for this reply based on the comment."),
                    AiTranslationSettings::replySuggestionEnabled,
                    value -> host.save(() -> AiTranslationSettings.setReplySuggestionEnabled(value)));
            backTranslation = ui.toggle(composer, host.t("草稿回译", "Back-translation"),
                    host.t("翻译后可回译，核对原意。", "Translate the result back to check its meaning."),
                    AiTranslationSettings::backTranslationEnabled,
                    value -> host.save(() -> AiTranslationSettings.setBackTranslationEnabled(value)));
            quickTone = ui.toggle(composer, host.t("快捷翻译语气", "Translation tone"),
                    host.t("长按翻译，选择本次语气。", "Hold Translate to choose a tone for this draft."),
                    AiTranslationSettings::quickToneEnabled,
                    value -> host.save(() -> AiTranslationSettings.setQuickToneEnabled(value)));
        }

        @Override void refresh() {
            sync(manualTranslation, AiTranslationSettings.manualTranslationEnabled());
            sync(manualRetry, AiTranslationSettings.manualRetryEnabled());
            sync(retranslation, AiTranslationSettings.retranslationEnabled());
            sync(copyTranslation, AiTranslationSettings.copyTranslationEnabled());
            sync(replySuggestion, AiTranslationSettings.replySuggestionEnabled());
            sync(backTranslation, AiTranslationSettings.backTranslationEnabled());
            sync(quickTone, AiTranslationSettings.quickToneEnabled());
            sync(composerLanguageShortcut, AiTranslationSettings.composerLanguageShortcutEnabled());
        }
    }
}
