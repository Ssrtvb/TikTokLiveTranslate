package com.ssrtvb.tiktoklivetranslate.composer;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Rect;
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
import android.view.WindowInsets;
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
import com.ssrtvb.tiktoklivetranslate.translation.TranslationDispatcher;
import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage;
import com.ssrtvb.tiktoklivetranslate.settings.TranslationLanguages;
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
    private static final ReplyLanguage REPLY = new ReplyLanguage();
    private volatile String temporaryTarget;
    private String suggestedTarget;
    private final ComposerActions actions;
    private boolean reversing;
    private String draftOriginal;
    private String translatedBody;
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
    private boolean toolbarFits = true;
    private final ComposerDialogSpace dialogSpace = new ComposerDialogSpace();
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
        actions = new ComposerActions(context);
        translate = toolbar.translate;
        undo = toolbar.undo;
        lastText = input.getText().toString();
        translate.setOnClickListener(v -> translate());
        translate.setOnLongClickListener(v -> {
            if (!AiTranslationSettings.quickToneEnabled()) return false;
            chooseTone();
            return true;
        });
        toolbar.language.setOnClickListener(Safe.click("language picker", v -> chooseLanguage()));
        toolbar.suggestion.setOnClickListener(Safe.click("reply language suggestion", v -> chooseSuggestedLanguage()));
        toolbar.backTranslate.setOnClickListener(Safe.click("draft back translation", v -> backTranslate()));
        undo.setOnClickListener(v -> {
            EditText edit = this.input.get();
            if (edit == null) return;
            if (!sameContext(acceptedContext, draftContext(edit))) {
                invalidateDraft();
                return;
            }
            if (busy) cancel();
            String original = draft.undo(edit.getText().toString());
            if (original == null) return;
            RESTORATIONS.edited(restorationOwner);
            if (replace(edit, original, originalEmoji == null
                    ? LiveEmojiSpans.capture(edit.getText(), edit.getResources()) : originalEmoji)) {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            invalidateDraft();
        });
    }

    public static void clearRoomState() {
        REPLY.clear();
        RESTORATIONS.clear();
    }

    /** The native send operation can leave its old characters visible until dismissal. */
    public void sentDraft() {
        REPLY.clear();
        RESTORATIONS.clear();
        invalidateDraft();
        restoreOnNextLayout = false;
        cancel();
        temporaryTarget = null;
        suggestedTarget = null;
    }

    public void settingsChanged(boolean configurationChanged) {
        actions.close();
        if (configurationChanged || (busy && (reversing ? !AiTranslationSettings.backTranslationEnabled()
                : !effectiveTarget().equals(requestTarget) || temporaryTarget != null && !AiTranslationSettings.replySuggestionEnabled()))) {
            cancel();
        } else {
            refresh();
        }
    }

    /** These two narrow hooks bracket the host's own saved-draft initialization. */
    public void beginHostDraft() {
        actions.close();
        hostRestoring = true;
        if (busy) cancel();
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
        actions.close();
        retainForReopening();
        hostClosing = true;
        cancel();
    }

    public void finishHostClose() {
        actions.close();
        visible = false;
        restoreOnNextLayout = true;
        draft.invalidate();
        originalEmoji = null;
        undo.setVisibility(View.GONE);
        toolbar.showBackTranslation(false);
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
        int prefix = replyPrefixLength(edit.getText());
        draftOriginal = saved.original.substring(Math.min(prefix, saved.original.length()));
        translatedBody = current.substring(prefix);
        originalEmoji = saved.payload;
        acceptedContext = context;
        lastText = current;
        undo.setVisibility(View.VISIBLE);
        toolbar.showBackTranslation(AiTranslationSettings.backTranslationEnabled());
    }

    private boolean sameContext(String expected, String actual) {
        return expected == null ? actual == null : expected.equals(actual);
    }

    private void invalidateDraft() {
        actions.close();
        RESTORATIONS.edited(restorationOwner);
        draft.invalidate();
        originalEmoji = null;
        acceptedContext = null;
        undo.setVisibility(View.GONE);
        toolbar.showBackTranslation(false);
        draftOriginal = null;
        translatedBody = null;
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
        actions.close();
        EditText edit = input.get();
        if (removed || edit == null || !AiTranslationSettings.sendEnabled()
                || temporaryTarget == null && !AiTranslationSettings.composerLanguageShortcutEnabled()) return;
        if (languageDialog != null) languageDialog.dismiss();
        if (busy) cancel();
        Context context = edit.getContext();
        if (temporaryTarget != null) {
            REPLY.select(restorationOwner, draftContext(edit), null);
            temporaryTarget = null;
            refresh();
            return;
        }
        ComposerSheet sheet = new ComposerSheet(context, toolbar.isDark());
        Dialog dialog = sheet.dialog;
        dialog.setOnDismissListener(ignored -> { if (languageDialog == dialog) languageDialog = null; });
        languageDialog = dialog;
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
        if (actions.getParent() instanceof ViewGroup && actions.getParent() != host) {
            ((ViewGroup) actions.getParent()).removeView(actions);
        }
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
        actions.close();
        dialogSpace.release();
        LiveAudioCaptions.composerChanged(input.get(), null);
        ViewTreeObserver previous = observer.get();
        if (previous != null && previous.isAlive()) previous.removeOnPreDrawListener(this);
        observer.clear();
    }

    @Override public boolean onPreDraw() {
        EditText edit = input.get();
        FrameLayout host = root.get();
        visible = !removed && !hostClosing && host != null && LiveTranslation.visible(edit, true, visibleBounds);
        if (visible && AiTranslationSettings.sendEnabled()) {
            if (!hostClosing && !hostRestoring) {
                String identity = draftContext(edit);
                if (actions.isOpen() && !sameContext(requestContext, identity)) actions.close();
                updateReplySuggestion(identity);
                if (busy && (!sameContext(requestContext, identity)
                        || !reversing && !effectiveTarget().equals(requestTarget))) cancel();
                if (undo.getVisibility() == View.VISIBLE && !sameContext(acceptedContext, identity)) invalidateDraft();
                restoreRetained(edit);
            }
            toolbar.update(edit, busy, actions.isComparison());
            // getGlobalVisibleRect uses the root/window coordinate space. Keep the
            // input and decor positions in that space too, including offset dialogs.
            edit.getLocationInWindow(inputLocation);
            int anchorTop = toolbarAnchorTop(edit, host);
            host.getLocationInWindow(rootLocation);
            int y = anchorTop - rootLocation[1] - dp(edit.getContext(), 44) - dp(edit.getContext(), 4);
            WindowInsets insets = host.getRootWindowInsets();
            int safeTop = Math.max(host.getPaddingTop(), insets == null ? 0 : insets.getSystemWindowInsetTop());
            toolbarFits = y >= safeTop;
            if (!toolbarFits) dialogSpace.reserve(host, edit, safeTop - y);
            // Keep measuring during keyboard movement, without covering the native quote or input.
            toolbar.setVisibility(toolbarVisibility());
            boolean geometryChanged = !visibleBounds.equals(previousBounds)
                    || host.getWidth() != previousRootWidth
                    || toolbar.getMeasuredWidth() != previousToolbarWidth
                    || toolbar.getMeasuredHeight() != previousToolbarHeight
                    || edit.getWidth() != previousInputWidth
                    || anchorRight != previousAnchorRight
                    || anchorTop != previousAnchorTop;
            if (geometryChanged) {
                int x = Math.max(0, Math.min(host.getWidth() - toolbar.getMeasuredWidth(),
                        anchorRight - rootLocation[0] - toolbar.getMeasuredWidth()));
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
            actions.position(host, edit, toolbar, safeTop);
        } else {
            actions.close();
            dialogSpace.release();
            previousBounds.setEmpty();
            toolbar.setVisibility(View.GONE);
            toolbar.stop();
            if (busy) cancel();
        }
        View boundary = toolbar.isShown() && toolbar.getHeight() > 0 ? toolbar : edit;
        if (actions.isShown()) boundary = actions;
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

    private int toolbarVisibility() {
        if (!visible || !AiTranslationSettings.sendEnabled()) return View.GONE;
        return toolbarFits && !actions.isTonePicker() ? View.VISIBLE : View.INVISIBLE;
    }

    void refresh() {
        if (removed) return;
        if (languageDialog != null && (!AiTranslationSettings.sendEnabled()
                || !AiTranslationSettings.composerLanguageShortcutEnabled())) languageDialog.dismiss();
        EditText edit = input.get();
        if (edit != null) {
            toolbar.update(edit, busy, actions.isComparison());
            if (visible && !hostRestoring && !hostClosing) updateReplySuggestion(draftContext(edit));
            toolbar.setLanguage(effectiveTarget(), temporaryTarget != null);
            toolbar.showBackTranslation(undo.getVisibility() == View.VISIBLE && translatedBody != null
                    && AiTranslationSettings.backTranslationEnabled());
        }
        toolbar.setVisibility(toolbarVisibility());
    }

    private String effectiveTarget() {
        return temporaryTarget == null ? AiTranslationSettings.sendLanguage() : temporaryTarget;
    }

    void translate() { translate(""); }

    private void translate(String tone) {
        actions.close();
        EditText edit = input.get();
        if (edit == null || busy || removed || !LiveTranslation.visible(edit, true)
                || !AiTranslationSettings.sendEnabled()) return;
        AiTranslationSettings.Profile profile = AiTranslationSettings.active(true);
        if (profile == null || !profile.ready()) {
            toast(edit.getContext(), label(edit.getContext(), "请先在直播翻译设置中配置 AI 模型", "Configure an AI model in LIVE translation settings first"));
            return;
        }
        String displayed = edit.getText().toString();
        if (displayed.trim().isEmpty()) return;
        final String context = draftContext(edit);
        boolean again = undo.getVisibility() == View.VISIBLE && draftOriginal != null
                && draft.matches(displayed) && sameContext(acceptedContext, context);
        LiveEmojiSpans emoji = again && originalEmoji != null ? originalEmoji
                : LiveEmojiSpans.capture(edit.getText(), edit.getResources());
        // The native reply recipient can be a display name containing spaces. Its span,
        // not a guess at username syntax, defines the prefix that must stay untouched.
        final String prefix = displayed.substring(0, replyPrefixLength(edit.getText()));
        final String body = again ? draftOriginal : displayed.substring(prefix.length());
        final String original = prefix + body;
        if (!LiveTranslationPolicy.translatable(body)) return;
        translate.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        final long ticket = ++revision;
        final long room = epoch;
        final long history = HISTORY.generation();
        updateReplySuggestion(context);
        final String target = effectiveTarget();
        requestTarget = target;
        requestContext = context;
        DraftTranslation job = new DraftTranslation(profile, body, target, tone, ApiUsage.Source.DRAFT);
        final TranslationHistory.ContentKey key = job.key;
        boolean cached = HISTORY.find(key) != null;
        // The last accepted translation owns Undo until the replacement actually commits.
        reversing = false;
        busy = true;
        visible = true;
        refresh();
        TranslationDispatcher.Cancelable submitted = request(profile, key, target, true,
                () -> visible && revision == ticket && !removed && (job.available() && target.equals(effectiveTarget())),
                (value, error) -> {
                    EditText current = input.get();
                    if (removed || current == null || ticket != revision || room != epoch
                            || history != HISTORY.generation()) return;
                    busy = false;
                    pending = null;
                    refresh();
                    if (!LiveTranslation.visible(current, true) || !(job.available() && target.equals(effectiveTarget()))
                            || !sameContext(context, draftContext(current))) {
                        draft.cancelPending();
                        return;
                    }
                    if (error != null) {
                        toast(current.getContext(), failureMessage(current.getContext(), error, true));
                        return;
                    }
                    if (!displayed.contentEquals(current.getText()) || value == null || value.trim().isEmpty()) return;
                    String translated = prefix + value;
                    boolean inserted = replace(current, translated, emoji);
                    // Native watchers run synchronously during replacement and can leave
                    // the room or change settings. Such a completion cannot revive history.
                    if (removed || ticket != revision || room != epoch || history != HISTORY.generation()
                            || !(job.available() && target.equals(effectiveTarget())) || !LiveTranslation.visible(current, true)
                            || !sameContext(context, draftContext(current))) return;
                    if (inserted) {
                        FeatureStatus.COMPOSER.verified();
                        HISTORY.acceptDraft(key, value);
                        job.delivery.accept(cached);
                        if (original.equals(translated)) {
                            invalidateDraft();
                            return;
                        }
                        draft.begin(original);
                        draft.accept(original, original, translated);
                        draftOriginal = body;
                        originalEmoji = emoji;
                        lastText = translated;
                        acceptedContext = context;
                        RESTORATIONS.accept(restorationOwner, currentRoomId(), acceptedContext,
                                original, translated, emoji);
                        undo.setVisibility(View.VISIBLE);
                        translatedBody = value;
                        toolbar.showBackTranslation(AiTranslationSettings.backTranslationEnabled());
                    }
                    else {
                        toast(current.getContext(), label(current.getContext(), "无法插入译文，原文已保留", "Could not insert the translation; your draft is unchanged"));
                    }
                }, false, job.tone, job.source);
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
        reversing = false;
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
        if (actions.getParent() instanceof ViewGroup) ((ViewGroup) actions.getParent()).removeView(actions);
    }

    private void updateReplySuggestion(String identity) {
        if (hostClosing || hostRestoring) return;
        EditText edit = input.get();
        // A newly attached editor can draw before the host restores its text and quote.
        if (restoreOnNextLayout && AiTranslationSettings.replySuggestionEnabled()
                && (identity == null || edit == null || edit.length() == 0)) {
            if (temporaryTarget != null) toolbar.setLanguage(AiTranslationSettings.sendLanguage());
            temporaryTarget = suggestedTarget = null;
            toolbar.setSuggestion("", false);
            return;
        }
        REPLY.observe(restorationOwner, currentRoomId(), identity, AiTranslationSettings.replySuggestionEnabled());
        String target = REPLY.selection(restorationOwner);
        if (!sameContext(temporaryTarget, target)) {
            temporaryTarget = target;
            toolbar.setLanguage(effectiveTarget(), target != null);
        }
        suggestedTarget = REPLY.suggestion(restorationOwner, AiTranslationSettings.sendLanguage());
        boolean show = suggestedTarget != null && undo.getVisibility() != View.VISIBLE && !busy;
        toolbar.setSuggestion(show ? TranslationLanguages.name(suggestedTarget) : "", show);
    }

    private void chooseSuggestedLanguage() {
        actions.close();
        EditText edit = input.get();
        if (edit == null || removed || busy || !toolbar.suggestion.isShown()) return;
        String identity = draftContext(edit);
        String previous = suggestedTarget;
        updateReplySuggestion(identity);
        if (previous == null || !previous.equals(suggestedTarget)) return;
        REPLY.select(restorationOwner, identity, previous);
        refresh();
    }

    private void chooseTone() {
        EditText edit = input.get();
        if (edit == null || busy || removed || !visible) return;
        if (actions.isTonePicker()) {
            actions.close();
            return;
        }
        String identity = draftContext(edit);
        requestContext = identity;
        actions.tones(edit, tone -> {
            if (AiTranslationSettings.quickToneEnabled() && sameContext(identity, draftContext(edit))) {
                translate(tone);
            }
        });
    }

    private void backTranslate() {
        if (actions.isComparison()) {
            actions.close();
            return;
        }
        actions.close();
        EditText edit = input.get();
        if (edit == null || translatedBody == null || draftOriginal == null || busy || removed
                || !visible || !AiTranslationSettings.backTranslationEnabled()
                || !sameContext(acceptedContext, draftContext(edit))) return;
        AiTranslationSettings.Profile profile = AiTranslationSettings.active(true);
        if (profile == null || !profile.ready()) {
            toast(edit.getContext(), label(edit.getContext(), "请先配置翻译模型", "Configure a translation model first"));
            return;
        }
        String original = draftOriginal;
        String translated = translatedBody;
        DraftTranslation job = DraftTranslation.reverse(profile, original, translated);
        boolean cached = HISTORY.find(job.key) != null;
        long ticket = ++revision;
        requestContext = acceptedContext;
        requestTarget = job.target;
        reversing = busy = true;
        refresh();
        TranslationDispatcher.Cancelable submitted = request(profile, job.key, job.target, true,
                () -> visible && revision == ticket && !removed && job.available()
                        && AiTranslationSettings.backTranslationEnabled(), (value, error) -> {
                    if (ticket != revision || removed) return;
                    reversing = busy = false;
                    pending = null;
                    refresh();
                    if (!LiveTranslation.visible(edit, true) || !sameContext(requestContext, draftContext(edit))
                            || !draft.matches(edit.getText().toString())) return;
                    if (error != null || value == null) {
                        toast(edit.getContext(), failureMessage(edit.getContext(), error, true));
                        return;
                    }
                    HISTORY.acceptDraft(job.key, value);
                    actions.comparison(edit, original, value);
                    job.delivery.accept(cached);
                }, false, job.tone, job.source);
        if (busy && ticket == revision && !removed) pending = submitted;
        else submitted.cancel();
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
                    if (actions.getParent() == parent) parent.removeView(actions);
                }
            });
        }
    }
}
