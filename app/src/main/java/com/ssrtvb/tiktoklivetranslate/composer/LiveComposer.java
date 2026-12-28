package com.ssrtvb.tiktoklivetranslate.composer;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.CharacterStyle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.caption.LiveAudioCaptions;
import com.ssrtvb.tiktoklivetranslate.comment.LiveEmojiSpans;
import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslationPolicy;
import com.ssrtvb.tiktoklivetranslate.comment.TranslationHistory;
import com.ssrtvb.tiktoklivetranslate.compat.FeatureStatus;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.settings.SettingsSheet;
import com.ssrtvb.tiktoklivetranslate.translation.TranslationDispatcher;
import com.ssrtvb.tiktoklivetranslate.ui.Palette;
import com.ssrtvb.tiktoklivetranslate.util.Safe;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import static com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation.*;

/** Owns one native draft and its translation toolbar without changing the host send action. */
public final class LiveComposer implements ViewTreeObserver.OnPreDrawListener,
        View.OnAttachStateChangeListener, TextWatcher {
    private static final DraftRestorationStore<LiveEmojiSpans> RESTORATIONS = new DraftRestorationStore<>();
    final WeakReference<EditText> input;
    WeakReference<FrameLayout> root;
    WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);
    public final ComposerToolbar toolbar;
    public final TextView translate;
    public final TextView undo;
    final LiveTranslationPolicy.Draft draft = new LiveTranslationPolicy.Draft();
    private long restorationOwner = RESTORATIONS.newOwner();
    private LiveEmojiSpans originalEmoji;
    private String acceptedContext;
    private String lastText;
    private String requestTarget;
    private String requestContext;
    private boolean restoreOnNextLayout = true;
    private boolean hostRestoring;
    private boolean hostClosing;
    private Dialog languageDialog;
    final Rect visibleBounds = new Rect();
    final Rect previousBounds = new Rect();
    final Rect anchorBounds = new Rect();
    final int[] inputLocation = new int[2];
    final int[] rootLocation = new int[2];
    int previousRootWidth = -1;
    int previousToolbarWidth = -1;
    int previousToolbarHeight = -1;
    int previousInputWidth = -1;
    int previousAnchorTop = Integer.MIN_VALUE;
    int anchorRight, previousAnchorRight;
    int anchorNodesRemaining;
    volatile boolean visible;
    public volatile long revision;
    TranslationDispatcher.Cancelable pending;
    public boolean busy;
    boolean changing;
    public boolean removed;

    public LiveComposer(EditText input, FrameLayout root) {
        this.input = new WeakReference<>(input);
        this.root = new WeakReference<>(root);
        Context context = input.getContext();
        toolbar = new ComposerToolbar(context);
        translate = toolbar.translate;
        undo = toolbar.undo;
        lastText = input.getText().toString();
        translate.setOnClickListener(v -> translate());
        toolbar.language.setOnClickListener(Safe.click("language picker", v -> chooseLanguage()));
        undo.setOnClickListener(v -> {
            EditText edit = this.input.get();
            if (edit == null) return;
            if (!sameContext(acceptedContext, draftContext(edit))) {
                invalidateDraft();
                return;
            }
            String original = draft.undo(edit.getText().toString());
            if (original == null) return;
            RESTORATIONS.edited(restorationOwner);
            if (replace(edit, original, originalEmoji == null
                    ? LiveEmojiSpans.capture(edit.getText(), edit.getResources()) : originalEmoji)) {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            originalEmoji = null;
            acceptedContext = null;
            undo.setVisibility(View.GONE);
        });
    }

    public static void clearRoomState() {
        RESTORATIONS.clear();
    }

    /** The native send operation can leave its old characters visible until dismissal. */
    public void sentDraft() {
        RESTORATIONS.clear();
        invalidateDraft();
        restoreOnNextLayout = false;
        cancel();
    }

    public void settingsChanged(boolean configurationChanged) {
        if (configurationChanged || (busy && !AiTranslationSettings.sendLanguage().equals(requestTarget))) {
            cancel();
        } else {
            refresh();
        }
    }

    /** These two narrow hooks bracket the host's own saved-draft initialization. */
    public void beginHostDraft() {
        hostRestoring = true;
        // The host may reuse an older editor after a newer one has owned the draft.
        // Its explicit initialization is a new claim; old layout callbacks are not.
        restorationOwner = RESTORATIONS.newOwner();
    }

    public void restoreHostDraft() {
        hostRestoring = hostClosing = false;
        EditText edit = input.get();
        if (edit == null || removed) return;
        lastText = edit.getText().toString();
        draft.invalidate();
        undo.setVisibility(View.GONE);
        restoreOnNextLayout = true;
        restoreRetained(edit);
        refresh();
    }

    /** TikTok clears its Editable while dismissing after saving the draft elsewhere. */
    public void beginHostClose() {
        retainForReopening();
        hostClosing = true;
        cancel();
    }

    public void finishHostClose() {
        visible = false;
        restoreOnNextLayout = true;
        draft.invalidate();
        originalEmoji = null;
        undo.setVisibility(View.GONE);
        toolbar.setVisibility(View.GONE);
        toolbar.stop();
    }

    private void retainForReopening() {
        if (hostClosing) return;
        EditText edit = input.get();
        if (edit == null || undo.getVisibility() != View.VISIBLE) return;
        String context = draftContext(edit);
        RESTORATIONS.suspend(restorationOwner, currentRoomId(),
                context == null ? acceptedContext : context, edit.getText().toString());
    }

    private void restoreRetained(EditText edit) {
        if (!restoreOnNextLayout || edit == null || hostClosing || hostRestoring) return;
        String current = edit.getText().toString();
        // The real host initializes a recreated editor separately from onCreateView.
        // Its vZ hook calls restoreHostDraft; a user's first real edit clears the slot.
        if (current.isEmpty()) return;
        String context = draftContext(edit);
        if (context == null) return;
        restoreOnNextLayout = false;
        DraftRestorationStore.Entry<LiveEmojiSpans> saved =
                RESTORATIONS.restore(restorationOwner, currentRoomId(), context, current);
        if (saved == null) return;
        draft.begin(saved.original);
        if (!draft.accept(saved.original, saved.original, current)) return;
        originalEmoji = saved.payload;
        acceptedContext = context;
        lastText = current;
        undo.setVisibility(View.VISIBLE);
    }

    private boolean sameContext(String expected, String actual) {
        return expected == null ? actual == null : expected.equals(actual);
    }

    private void invalidateDraft() {
        RESTORATIONS.edited(restorationOwner);
        draft.invalidate();
        originalEmoji = null;
        acceptedContext = null;
        undo.setVisibility(View.GONE);
    }

    /** Reply identity includes the exact protected recipient and the native quote above it. */
    private String draftContext(EditText edit) {
        Editable text = edit.getText();
        int prefix = replyPrefixLength(text);
        if (prefix == 0) return "plain";
        Rect inputBounds = new Rect();
        if (!edit.getGlobalVisibleRect(inputBounds)) return null;
        List<String> quotes = new ArrayList<>();
        View branch = edit;
        int reach = dp(edit.getContext(), 128);
        int[] remaining = {48};
        for (int level = 0; level < 3 && branch.getParent() instanceof ViewGroup; level++) {
            ViewGroup parent = (ViewGroup) branch.getParent();
            if (parent == root.get() || parent.getHeight() > edit.getHeight() + reach) break;
            for (int child = 0; child < parent.getChildCount() && remaining[0] > 0; child++) {
                View sibling = parent.getChildAt(child);
                if (sibling != branch && sibling != toolbar) collectQuotes(sibling, inputBounds, reach, 2, remaining, quotes);
            }
            branch = parent;
        }
        if (quotes.isEmpty()) return null;
        return "reply" + (char) 0 + text.subSequence(0, prefix) + (char) 0
                + String.join(Character.toString((char) 0), quotes);
    }

    private void collectQuotes(View view, Rect inputBounds, int reach, int depth,
            int[] remaining, List<String> quotes) {
        if (remaining[0]-- <= 0 || !view.isShown() || view == toolbar) return;
        Rect bounds = new Rect();
        if (view instanceof TextView && !(view instanceof EditText)
                && ((TextView) view).length() > 0 && ((TextView) view).length() <= 8192
                && view.getGlobalVisibleRect(bounds) && bounds.bottom <= inputBounds.top
                && bounds.top >= inputBounds.top - reach && bounds.left < inputBounds.right
                && bounds.right > inputBounds.left) quotes.add(((TextView) view).getText().toString());
        if (depth <= 0 || !(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int child = 0; child < group.getChildCount() && remaining[0] > 0; child++) {
            collectQuotes(group.getChildAt(child), inputBounds, reach, depth - 1, remaining, quotes);
        }
    }

    private void chooseLanguage() {
        EditText edit = input.get();
        if (removed || edit == null || !AiTranslationSettings.sendEnabled()
                || !AiTranslationSettings.composerLanguageShortcutEnabled()) return;
        if (languageDialog != null) languageDialog.dismiss();
        if (busy) cancel();
        Context context = edit.getContext();
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(ignored -> { if (languageDialog == dialog) languageDialog = null; });
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setWindowAnimations(android.R.style.Animation_InputMethod);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.60f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        languageDialog = dialog;
        SettingsSheet sheet = new SettingsSheet(context, new Palette(toolbar.isDark()),
                context.getResources().getConfiguration().getLocales().get(0)) {
            @Override public void openSheet(View content) {
                dialog.setContentView(panel(content, 0));
                if (!dialog.isShowing()) dialog.show();
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            }

            @Override public void closeSheet() { dialog.dismiss(); }
        };
        sheet.chooseLanguage(true, save -> {
            if (removed || !AiTranslationSettings.sendEnabled()
                    || !AiTranslationSettings.composerLanguageShortcutEnabled()
                    || languageDialog != dialog || !dialog.isShowing()) return false;
            try { save.run(); return true; }
            catch (RuntimeException error) {
                toast(context, label(context, "无法保存设置", "Could not save settings"));
                return false;
            }
        });
    }

    public void attach() {
        EditText edit = input.get();
        if (edit == null) return;
        edit.addTextChangedListener(this);
        edit.addOnAttachStateChangeListener(this);
        attachToolbar(edit);
    }

    @android.annotation.SuppressLint("RtlHardcoded") // X/Y placement below uses absolute window coordinates.
    void attachToolbar(EditText edit) {
        View view = edit.getRootView();
        if (!(view instanceof FrameLayout) || removed) return;
        FrameLayout host = (FrameLayout) view;
        unwatch();
        root = new WeakReference<>(host);
        previousBounds.setEmpty();
        previousRootWidth = previousToolbarWidth = previousToolbarHeight = previousInputWidth = -1;
        previousAnchorTop = Integer.MIN_VALUE;
        if (toolbar.getParent() instanceof ViewGroup && toolbar.getParent() != host) {
            ((ViewGroup) toolbar.getParent()).removeView(toolbar);
        }
        if (toolbar.getParent() == null) {
            host.addView(toolbar, new FrameLayout.LayoutParams(-2, dp(edit.getContext(), 44), Gravity.TOP | Gravity.LEFT));
        }
        ViewTreeObserver current = host.getViewTreeObserver();
        if (current.isAlive()) {
            current.addOnPreDrawListener(this);
            observer = new WeakReference<>(current);
        }
        onPreDraw();
        refresh();
    }

    void unwatch() {
        LiveAudioCaptions.composerChanged(input.get(), null);
        ViewTreeObserver previous = observer.get();
        if (previous != null && previous.isAlive()) previous.removeOnPreDrawListener(this);
        observer.clear();
    }

    @Override public boolean onPreDraw() {
        EditText edit = input.get();
        FrameLayout host = root.get();
        visible = !removed && host != null && LiveTranslation.visible(edit, true, visibleBounds);
        if (visible && AiTranslationSettings.sendEnabled()) {
            if (!hostClosing && !hostRestoring) {
                if (busy && !sameContext(requestContext, draftContext(edit))) cancel();
                if (undo.getVisibility() == View.VISIBLE
                        && !sameContext(acceptedContext, draftContext(edit))) invalidateDraft();
                restoreRetained(edit);
            }
            toolbar.setVisibility(View.VISIBLE);
            toolbar.update(edit, busy);
            // getGlobalVisibleRect uses the root/window coordinate space. Keep the
            // input and decor positions in that space too, including offset dialogs.
            edit.getLocationInWindow(inputLocation);
            int anchorTop = toolbarAnchorTop(edit, host);
            boolean geometryChanged = !visibleBounds.equals(previousBounds)
                    || host.getWidth() != previousRootWidth
                    || toolbar.getMeasuredWidth() != previousToolbarWidth
                    || toolbar.getMeasuredHeight() != previousToolbarHeight
                    || edit.getWidth() != previousInputWidth
                    || anchorRight != previousAnchorRight
                    || anchorTop != previousAnchorTop;
            if (geometryChanged) {
                host.getLocationInWindow(rootLocation);
                int x = Math.max(0, Math.min(host.getWidth() - toolbar.getMeasuredWidth(),
                        anchorRight - rootLocation[0] - toolbar.getMeasuredWidth()));
                int y = Math.max(0, anchorTop - rootLocation[1] - toolbar.getHeight() - dp(edit.getContext(), 4));
                if (toolbar.getX() != x) toolbar.setX(x);
                if (toolbar.getY() != y) toolbar.setY(y);
                previousBounds.set(visibleBounds);
                previousRootWidth = host.getWidth();
                previousToolbarWidth = toolbar.getMeasuredWidth();
                previousToolbarHeight = toolbar.getMeasuredHeight();
                previousInputWidth = edit.getWidth();
                previousAnchorRight = anchorRight;
                previousAnchorTop = anchorTop;
            }
        } else {
            previousBounds.setEmpty();
            toolbar.setVisibility(View.GONE);
            toolbar.stop();
            if (busy) cancel();
        }
        View boundary = toolbar.isShown() && toolbar.getHeight() > 0 ? toolbar : edit;
        LiveAudioCaptions.composerChanged(edit, visible && edit.hasFocus() ? boundary : null);
        return true;
    }

    private int toolbarAnchorTop(EditText edit, FrameLayout host) {
        int top = inputLocation[1];
        anchorRight = inputLocation[0] + edit.getWidth();
        int reach = dp(edit.getContext(), 128);
        View branch = edit;
        anchorNodesRemaining = 48;
        // Native reply quotes sit beside the input's branch in a compact composer panel.
        // Inspect only that nearby hierarchy, never the room's comment tree or the decor.
        for (int level = 0; level < 3 && branch.getParent() instanceof ViewGroup; level++) {
            ViewGroup parent = (ViewGroup) branch.getParent();
            if (parent == host || parent.getHeight() > edit.getHeight() + reach) break;
            // The editable area is inset inside the full-width row with emoji and send
            // controls. Anchor outside that row, including its padding and side buttons.
            if (parent.getChildCount() > 1 && parent.getWidth() == host.getWidth()
                    && branch.getWidth() < parent.getWidth() && parent.getGlobalVisibleRect(anchorBounds)) {
                top = Math.min(top, anchorBounds.top);
                anchorRight = anchorBounds.right - dp(edit.getContext(), 12);
            }
            for (int child = 0; child < parent.getChildCount() && anchorNodesRemaining > 0; child++) {
                View sibling = parent.getChildAt(child);
                if (sibling != branch) top = aboveInputTextTop(sibling, 2, top, inputLocation[1], reach);
            }
            branch = parent;
        }
        return top;
    }

    private int aboveInputTextTop(View candidate, int depth, int top, int inputTop, int reach) {
        if (anchorNodesRemaining-- <= 0 || !candidate.isShown()) return top;
        if (candidate instanceof TextView && !(candidate instanceof EditText)
                && ((TextView) candidate).length() > 0 && candidate.getGlobalVisibleRect(anchorBounds)
                && anchorBounds.bottom <= inputTop && anchorBounds.top >= inputTop - reach
                && anchorBounds.left < visibleBounds.right && anchorBounds.right > visibleBounds.left) {
            top = Math.min(top, anchorBounds.top);
        }
        if (depth > 0 && candidate instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) candidate;
            for (int child = 0; child < group.getChildCount() && anchorNodesRemaining > 0; child++) {
                top = aboveInputTextTop(group.getChildAt(child), depth - 1, top, inputTop, reach);
            }
        }
        return top;
    }

    void refresh() {
        if (removed) return;
        if (languageDialog != null && (!AiTranslationSettings.sendEnabled()
                || !AiTranslationSettings.composerLanguageShortcutEnabled())) languageDialog.dismiss();
        EditText edit = input.get();
        if (edit != null) {
            toolbar.update(edit, busy);
            toolbar.setLanguage(AiTranslationSettings.sendLanguage());
        }
        toolbar.setVisibility(visible && AiTranslationSettings.sendEnabled() ? View.VISIBLE : View.GONE);
    }

    void translate() {
        EditText edit = input.get();
        if (edit == null || busy || removed || !LiveTranslation.visible(edit, true)
                || !AiTranslationSettings.sendEnabled()) return;
        AiTranslationSettings.Profile profile = AiTranslationSettings.active(true);
        if (profile == null || !profile.ready()) {
            toast(edit.getContext(), label(edit.getContext(), "请先在直播翻译设置中配置 AI 模型", "Configure an AI model in LIVE translation settings first"));
            return;
        }
        LiveEmojiSpans emoji = LiveEmojiSpans.capture(edit.getText(), edit.getResources());
        String original = edit.getText().toString();
        if (original.trim().isEmpty()) return;
        // The native reply recipient can be a display name containing spaces. Its span,
        // not a guess at username syntax, defines the prefix that must stay untouched.
        final String prefix = original.substring(0, replyPrefixLength(edit.getText()));
        final String body = original.substring(prefix.length());
        if (!LiveTranslationPolicy.translatable(body)) return;
        translate.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        final long ticket = ++revision;
        final long room = epoch;
        final long history = HISTORY.generation();
        final String target = AiTranslationSettings.sendLanguage();
        requestTarget = target;
        final String context = draftContext(edit);
        requestContext = context;
        final TranslationHistory.ContentKey key = contentKey(currentRoomId(), profile, target, body);
        draft.begin(original);
        undo.setVisibility(View.GONE);
        busy = true;
        visible = true;
        refresh();
        TranslationDispatcher.Cancelable submitted = request(profile, key, target, true,
                () -> visible && revision == ticket && !removed && configured(profile, target, true),
                (value, error) -> {
                    EditText current = input.get();
                    if (removed || current == null || ticket != revision || room != epoch
                            || history != HISTORY.generation()) return;
                    busy = false;
                    pending = null;
                    refresh();
                    if (!LiveTranslation.visible(current, true) || !configured(profile, target, true)
                            || !sameContext(context, draftContext(current))) {
                        draft.cancelPending();
                        return;
                    }
                    if (error != null) {
                        toast(current.getContext(), failureMessage(current.getContext(), error, true));
                        return;
                    }
                    String translated = prefix + value;
                    if (!draft.accept(original, current.getText().toString(), translated)) return;
                    if (original.equals(translated)) {
                        HISTORY.acceptDraft(key, value);
                        draft.invalidate();
                        return;
                    }
                    boolean inserted = replace(current, translated, emoji);
                    // Native watchers run synchronously during replacement and can leave
                    // the room or change settings. Such a completion cannot revive history.
                    if (removed || ticket != revision || room != epoch || history != HISTORY.generation()
                            || !configured(profile, target, true) || !LiveTranslation.visible(current, true)
                            || !sameContext(context, draftContext(current))) return;
                    if (inserted) {
                        FeatureStatus.COMPOSER.verified();
                        HISTORY.acceptDraft(key, value);
                        originalEmoji = emoji;
                        lastText = translated;
                        acceptedContext = context;
                        RESTORATIONS.accept(restorationOwner, currentRoomId(), acceptedContext,
                                original, translated, emoji);
                        undo.setVisibility(View.VISIBLE);
                    }
                    else {
                        draft.invalidate();
                        toast(current.getContext(), label(current.getContext(), "无法插入译文，原文已保留", "Could not insert the translation; your draft is unchanged"));
                    }
                }, false);
        if (busy && revision == ticket && !removed) pending = submitted;
        else submitted.cancel();
    }

    public boolean replace(EditText edit, String value, LiveEmojiSpans emoji) {
        String previous = edit.getText().toString();
        if (previous.equals(value)) return true;
        LiveEmojiSpans previousEmoji = LiveEmojiSpans.capture(edit.getText(), edit.getResources());
        int selectionStart = edit.getSelectionStart();
        int selectionEnd = edit.getSelectionEnd();
        changing = true;
        try {
            boolean accepted = replaceBody(edit.getText(), value, true);
            if (accepted) {
                emoji.apply(edit.getText());
                edit.setSelection(edit.length());
            }
            else {
                // A host watcher may normalize text after replacement. Restore only the
                // changed body, retaining the native Editable and recipient span throughout.
                if (!previous.contentEquals(edit.getText())) replaceBody(edit.getText(), previous, false);
                previousEmoji.apply(edit.getText());
                if (selectionStart >= 0 && selectionEnd >= 0) edit.setSelection(
                        Math.min(selectionStart, edit.length()), Math.min(selectionEnd, edit.length()));
            }
            return accepted;
        }
        finally {
            changing = false;
            lastText = edit.getText().toString();
        }
    }

    private boolean replaceBody(Editable text, String value, boolean filter) {
        String previous = text.toString();
        if (previous.equals(value)) return true;
        int start = 0;
        while (start < previous.length() && start < value.length()
                && previous.charAt(start) == value.charAt(start)) start++;
        if (start > 0 && start < previous.length() && Character.isLowSurrogate(previous.charAt(start))
                && Character.isHighSurrogate(previous.charAt(start - 1))) start--;
        int end = previous.length(), replacementEnd = value.length();
        while (end > start && replacementEnd > start
                && previous.charAt(end - 1) == value.charAt(replacementEnd - 1)) {
            end--;
            replacementEnd--;
        }
        if (end > start && end < previous.length() && Character.isLowSurrogate(previous.charAt(end))
                && Character.isHighSurrogate(previous.charAt(end - 1))) {
            end++;
            replacementEnd++;
        }
        for (CharacterStyle span : text.getSpans(0, text.length(), CharacterStyle.class)) {
            int from = text.getSpanStart(span), to = text.getSpanEnd(span);
            if (from < 0 || to <= from || text.charAt(from) != '@') continue;
            // Even replacing identical mention characters would remove an exclusive span
            // before TikTok's watcher runs. Never let a body edit overlap it.
            if (from < end && to > start) return false;
            if (start == to && (text.getSpanFlags(span) & Spanned.SPAN_POINT_MARK_MASK)
                    != Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) return false;
        }
        CharSequence replacement = value.substring(start, replacementEnd);
        String expected = replacement.toString();
        InputFilter[] filters = text.getFilters();
        if (filter) {
            try {
                for (InputFilter inputFilter : filters) {
                    CharSequence result = inputFilter.filter(replacement, 0, replacement.length(), text, start, end);
                    if (result != null) replacement = result;
                }
            } catch (RuntimeException rejected) { return false; }
            if (!expected.contentEquals(replacement)) return false;
        }
        // Evaluate the filter chain exactly once, before publishing any edit to native
        // watchers. A rejecting/truncating filter must never temporarily erase a reply.
        InputFilter[] unfiltered = new InputFilter[0];
        text.setFilters(unfiltered);
        try { text.replace(start, end, replacement); }
        finally {
            if (text.getFilters() == unfiltered) text.setFilters(filters);
        }
        return value.contentEquals(text);
    }

    private int replyPrefixLength(Editable text) {
        int end = 0;
        if (text.length() == 0 || text.charAt(0) != '@') return end;
        for (CharacterStyle span : text.getSpans(0, text.length(), CharacterStyle.class)) {
            if (text.getSpanStart(span) == 0 && (text.getSpanFlags(span) & Spanned.SPAN_POINT_MARK_MASK)
                    == Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) end = Math.max(end, text.getSpanEnd(span));
        }
        while (end > 0 && end < text.length() && Character.isWhitespace(text.charAt(end))) end++;
        return end;
    }

    void cancel() {
        revision++;
        if (pending != null) pending.cancel();
        pending = null;
        busy = false;
        draft.cancelPending();
        refresh();
    }

    public void remove() {
        retainForReopening();
        removed = true;
        visible = false;
        toolbar.stop();
        cancel();
        unwatch();
        EditText edit = input.get();
        if (edit != null) { edit.removeTextChangedListener(this); edit.removeOnAttachStateChangeListener(this); }
        if (toolbar.getParent() instanceof ViewGroup) ((ViewGroup) toolbar.getParent()).removeView(toolbar);
        if (languageDialog != null) languageDialog.dismiss();
    }

    @Override public void afterTextChanged(Editable text) {
        // The IME or host can publish the same characters again. Only a real text
        // change relinquishes this draft's pending result or accepted restoration.
        String value = text.toString();
        if (changing || hostRestoring || hostClosing) { lastText = value; return; }
        if (value.equals(lastText) || draft.matches(value)) { lastText = value; return; }
        lastText = value;
        restoreOnNextLayout = false;
        invalidateDraft();
        if (busy) cancel();
    }
    @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
    @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
    @Override public void onViewAttachedToWindow(View view) {
        if (!removed && view instanceof EditText) {
            restoreOnNextLayout = true;
            attachToolbar((EditText) view);
        }
    }
    @Override public void onViewDetachedFromWindow(View view) {
        retainForReopening();
        visible = false;
        cancel();
        unwatch();
        if (toolbar.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) toolbar.getParent();
            // Android may still be walking this root's children during window teardown.
            // Removing our decor sibling here would mutate that traversal's child array.
            MAIN.post(() -> {
                EditText edit = input.get();
                if (toolbar.getParent() == parent
                        && (removed || edit == null || !edit.isAttachedToWindow())) {
                    parent.removeView(toolbar);
                }
            });
        }
    }
}
