package com.ssrtvb.tiktoklivetranslate.comment;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Paint;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.SpannedString;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LineHeightSpan;
import android.text.style.RelativeSizeSpan;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.compat.FeatureStatus;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;

import java.util.ArrayList;

import static com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation.label;

/** Owns the host text, layout limits and touch delegate while a translation is displayed. */
final class LiveCommentRenderer {
    private final LiveCommentRow row;
    private final CharSequence rendered;
    private final LiveEmojiSpans emoji;
    private int displayedColor;
    private int displayedActions = -1;
    private int originalMaxLines = -1;
    private int appliedMaxLines = -1;

    CharSequence displayed;
    int displayedSize;
    boolean manualIconDisplayed;
    boolean retryable;
    String failureValue;
    String failurePreview;
    TranslationAction action;

    LiveCommentRenderer(LiveCommentRow row, CharSequence rendered, LiveEmojiSpans emoji) {
        this.row = row;
        // Copy spans before the host can reuse its mutable builder for another row.
        this.rendered = rendered instanceof Spanned ? new SpannedString(rendered) : rendered.toString();
        this.emoji = emoji;
    }

    boolean ownsText(TextView text) {
        if (row.pin != null) {
            if (!row.pin.current()) return false;
            CharSequence origin = row.pin.origin();
            return displayed != null ? origin == displayed : android.text.TextUtils.equals(origin, rendered);
        }
        String value = text.getText().toString();
        return value.contentEquals(rendered) || displayed != null && value.contentEquals(displayed);
    }

    void afterLayout(TextView text) {
        if (displayed == null) return;
        if (row.pin != null) row.pin.afterLayout(text, displayed);
        else ensureDisplayEndVisible(text);
    }

    boolean showingTranslation(TextView text) {
        return row.pin != null ? row.pin.origin() == displayed : text.getText().toString().contentEquals(displayed);
    }

    private boolean render(TextView text, CharSequence value) {
        CharSequence previous = displayed;
        displayed = value;
        if (row.pin == null) {
            text.setText(value, TextView.BufferType.SPANNABLE);
            return true;
        }
        if (row.pin.render(value)) return true;
        // A failed setter can leave either the old display or the attempted one
        // in the native origin. Cleanup must recognize whichever we still own.
        if (!showingTranslation(text)) displayed = previous;
        row.remove();
        return false;
    }

    private void translationDisplayed() {
        (row.pin == null ? FeatureStatus.CHAT : FeatureStatus.PIN).verified();
    }

    void show(String value, int color) {
        show(value, color, false);
    }

    void showTranslate() {
        TextView text = row.view.get();
        if (text == null || displayed != null || row.removed || !AiTranslationSettings.manualTranslationEnabled()) return;
        TranslationIcon icon = new TranslationIcon.Translate(text.getCurrentTextColor(),
                label(text.getContext(), "翻译这条评论", "Translate this comment"));
        if (row.pin != null && row.pin.showAction(text, icon)) {
            displayed = row.pin.origin();
        } else {
            SpannableStringBuilder result = new SpannableStringBuilder(rendered);
            icon.appendTo(result);
            if (!render(text, result)) return;
        }
        installAction(text, icon, () -> row.requestManual(false));
        manualIconDisplayed = true;
    }

    private void ensureDisplayEndVisible(TextView text) {
        CharSequence value = text.getText();
        int current = text.getMaxLines();
        Layout layout = text.getLayout();
        if (layout == null || current <= 0 || current >= value.length()
                || layout.getLineCount() < current || !(value instanceof Spanned)) return;
        int end = value.length() - 1;
        boolean icon = value.charAt(end) == '\ufffc'
                && ((Spanned) value).getSpans(end, end + 1, TranslationIcon.class).length > 0;
        // With both result actions hidden, the appended text still needs to fit.
        // Measure only the currently rendered prefix so playback keeps its timing.
        if (!icon && !(displayedActions == 0 && !manualIconDisplayed
                && value.length() > rendered.length() + 1)) return;
        int line = layout.getLineForOffset(end);
        if (line < current) {
            int hidden = layout.getLineStart(line) + layout.getEllipsisStart(line);
            if (end < hidden || end >= hidden + layout.getEllipsisCount(line)) return;
        }
        // A partial bind can replace the host's limit. Remember the latest native
        // value and use the measured line count when the layout already has it.
        if (current != appliedMaxLines) originalMaxLines = current;
        appliedMaxLines = Math.max(current + 3, line + 1);
        text.setMaxLines(appliedMaxLines);
    }

    private void expandForTranslation(TextView text) {
        if (originalMaxLines != -1 || row.pin != null) return;
        int current = text.getMaxLines();
        if (current <= 0 || current >= Integer.MAX_VALUE - 3) return;
        originalMaxLines = current;
        appliedMaxLines = current + 3;
        text.setMaxLines(appliedMaxLines);
    }

    void show(String value, int color, boolean complete) {
        TextView text = row.view.get();
        if (text == null) return;
        int actions = complete ? (AiTranslationSettings.retranslationEnabled() ? 1 : 0)
                | (AiTranslationSettings.copyTranslationEnabled() ? 2 : 0) : 0;
        String suffix = (actions & 1) != 0 ? TranslationIcon.SUFFIX : "";
        if ((actions & 2) != 0) suffix += TranslationIcon.SUFFIX;
        if (displayed != null && displayedColor == color
                && displayedActions == actions
                && displayedSize == AiTranslationSettings.translationTextSizePercent()
                && displayed.toString().equals(rendered + "\n" + value + suffix)) return;
        restoreAction();
        expandForTranslation(text);
        // Measure only the text currently shown. Reserving three full lines here
        // leaves an empty block below short pending or animated translations.
        int start = rendered.length() + 1;
        SpannableStringBuilder result = new SpannableStringBuilder(rendered).append('\n').append(emoji.render(value));
        displayedSize = AiTranslationSettings.translationTextSizePercent();
        result.setSpan(new RelativeSizeSpan(displayedSize / 100f), start, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        result.setSpan(new ForegroundColorSpan(color), start, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        // A smaller translation replaces a full-height line reserved by native minLines.
        // Preserve that line's metrics without changing the host's minimum or padding.
        if (displayedSize < 100 && text.getMinLines() > 1) {
            Paint.FontMetricsInt nativeLine = text.getPaint().getFontMetricsInt();
            LineHeightSpan minimum = (body, from, to, spanTop, top, metrics) -> {
                metrics.ascent = Math.min(metrics.ascent, nativeLine.ascent);
                metrics.descent = Math.max(metrics.descent, nativeLine.descent);
                metrics.bottom = Math.max(metrics.bottom, nativeLine.bottom);
            };
            result.setSpan(minimum, start, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        displayedColor = color;
        displayedActions = actions;
        if (actions == 0) {
            if (render(text, result) && complete) translationDisplayed();
            return;
        }
        ArrayList<Object> targets = new ArrayList<>();
        ArrayList<Runnable> activates = new ArrayList<>();
        if ((actions & 1) != 0) {
            TranslationIcon retry = new TranslationIcon.Retranslate(color, label(text.getContext(), "重译", "Retranslate"));
            retry.appendTo(result);
            targets.add(retry);
            activates.add(() -> row.requestManual(true));
        }
        if ((actions & 2) != 0) {
            TranslationIcon copy = new TranslationCopyIcon(color, label(text.getContext(), "复制译文", "Copy translation"));
            copy.appendTo(result);
            targets.add(copy);
            activates.add(() -> copyTranslation(value));
        }
        if (!render(text, result)) return;
        if (complete) translationDisplayed();
        if (!targets.isEmpty()) {
            action = TranslationAction.attach(text, row.pin, targets.toArray(), activates.toArray(new Runnable[0]));
        }
    }

    private void copyTranslation(String value) {
        TextView text = row.view.get();
        if (action == null || !row.canCopy(text, value)) return;
        Context context = text.getContext();
        boolean copied = false;
        try {
            ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText(label(context, "译文", "Translation"), value));
                copied = true;
            }
        } catch (RuntimeException unavailable) { /* Clipboard access can be denied by the host. */ }
        if (copied) text.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        action.showBubble(TranslationCopyIcon.class, copied
                ? label(context, "已复制译文", "Translation copied")
                : label(context, "复制失败", "Couldn’t copy translation"));
    }

    void showFailure(String value, long ticket) {
        showFailure(value, ticket, null);
    }

    void showFailure(String value, long ticket, String preview) {
        TextView text = row.view.get();
        if (text == null) return;
        String retry = label(text.getContext(), "重试", "Retry");
        boolean canRetry = AiTranslationSettings.manualRetryEnabled();
        String heading = value + (canRetry ? " · " + retry : "");
        show(preview == null ? heading : heading + "\n" + preview, 0xffffd180);
        if (row.removed || displayed == null) return;
        retryable = true;
        failureValue = value;
        failurePreview = preview;
        if (!canRetry) return;
        SpannableStringBuilder result = new SpannableStringBuilder(displayed);
        ClickableSpan action = new ClickableSpan() {
            @Override public void onClick(View widget) {
                if (!AiTranslationSettings.manualRetryEnabled() || !retryable
                        || !(displayed instanceof Spanned) || ((Spanned) displayed).getSpanStart(this) < 0) return;
                row.retry(text, ticket);
            }
        };
        int retryEnd = rendered.length() + 1 + heading.length();
        result.setSpan(action, retryEnd - retry.length(), retryEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!render(text, result)) return;
        installAction(text, action, () -> action.onClick(text));
    }

    private void installAction(TextView text, Object target, Runnable activate) {
        if (action != null) action.restore();
        action = TranslationAction.attach(text, row.pin, new Object[]{target}, new Runnable[]{activate});
    }

    void restoreAction() {
        manualIconDisplayed = false;
        displayedActions = -1;
        retryable = false;
        failureValue = null;
        failurePreview = null;
        if (action == null) return;
        action.restore();
        action = null;
    }

    void clear() {
        TextView text = row.view.get();
        restoreAction();
        if (text != null && displayed != null) {
            int restored = LiveTranslationPolicy.restoreMaxLines(text.getMaxLines(), appliedMaxLines, originalMaxLines);
            if (restored != text.getMaxLines()) text.setMaxLines(restored);
            if (row.pin != null) row.pin.clear(rendered, showingTranslation(text));
            else if (showingTranslation(text)) text.setText(rendered);
        }
        displayed = null;
        originalMaxLines = -1;
        appliedMaxLines = -1;
    }
}
