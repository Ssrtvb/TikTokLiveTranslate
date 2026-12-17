package com.ssrtvb.tiktoklivetranslate;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.CharacterStyle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslation.*;

/** Owns one native draft and its translation toolbar without changing the host send action. */
final class LiveComposer implements ViewTreeObserver.OnPreDrawListener,
        View.OnAttachStateChangeListener, TextWatcher {
    private static final DraftRestorationStore<LiveEmojiSpans> RESTORATIONS = new DraftRestorationStore<>();
    private static final String[] LANGUAGE_CODES = TranslationLanguages.CODES;
    private static final String[] LANGUAGE_NAMES = TranslationLanguages.NAMES;
    private static long targetRoom;
    private static String temporaryTarget;
    final WeakReference<EditText> input;
    WeakReference<FrameLayout> root;
    WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);
    final ComposerToolbar toolbar;
    final TextView translate;
    final TextView undo;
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
    int anchorNodesRemaining;
    volatile boolean visible;
    volatile long revision;
    TranslationDispatcher.Cancelable pending;
    boolean busy;
    boolean changing;
    boolean removed;

    LiveComposer(EditText input, FrameLayout root) {
        this.input = new WeakReference<>(input);
        this.root = new WeakReference<>(root);
        Context context = input.getContext();
        toolbar = new ComposerToolbar(context);
        translate = toolbar.translate;
        undo = toolbar.undo;
        lastText = input.getText().toString();
        translate.setOnClickListener(v -> translate());
        toolbar.language.setOnClickListener(v -> chooseLanguage());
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
            replace(edit, original, originalEmoji == null
                    ? LiveEmojiSpans.capture(edit.getText(), edit.getResources()) : originalEmoji);
            originalEmoji = null;
            acceptedContext = null;
            undo.setVisibility(View.GONE);
        });
    }

    static void clearRoomState() {
        RESTORATIONS.clear();
        targetRoom = 0;
        temporaryTarget = null;
    }

    /** The native send operation can leave its old characters visible until dismissal. */
    void sentDraft() {
        RESTORATIONS.clear();
        invalidateDraft();
        restoreOnNextLayout = false;
        cancel();
    }

    static void settingsChanged() {
        temporaryTarget = null;
        targetRoom = currentRoomId();
    }

    static String targetLanguage() {
        long room = currentRoomId();
        if (targetRoom != room) {
            targetRoom = room;
            temporaryTarget = null;
        }
        return temporaryTarget == null ? AiTranslationSettings.sendLanguage() : temporaryTarget;
    }

    void setTemporaryTarget(String code) {
        if (code != null && !java.util.Arrays.asList(LANGUAGE_CODES).contains(code)) return;
        targetRoom = currentRoomId();
        temporaryTarget = code;
        if (busy) cancel();
        refresh();
        EditText edit = input.get();
        if (edit != null) edit.invalidate();
    }

    /** These two narrow hooks bracket the host's own saved-draft initialization. */
    void beginHostDraft() {
        hostRestoring = true;
        // The host may reuse an older editor after a newer one has owned the draft.
        // Its explicit initialization is a new claim; old layout callbacks are not.
        restorationOwner = RESTORATIONS.newOwner();
    }

    void restoreHostDraft() {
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
    void beginHostClose() {
        retainForReopening();
        hostClosing = true;
        cancel();
    }

    void finishHostClose() {
        visible = false;
        restoreOnNextLayout = true;
        draft.invalidate();
        originalEmoji = null;
        undo.setVisibility(View.GONE);
        toolbar.setVisibility(View.GONE);
        toolbar.stop();
    }

    private boolean configuredForDraft(AiTranslationSettings.Profile profile, String target) {
        AiTranslationSettings.Profile selected = AiTranslationSettings.active(true);
        return selected != null && selected.fingerprint().equals(profile.fingerprint())
                && AiTranslationSettings.sendEnabled() && target.equals(targetLanguage());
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
        if (removed || edit == null || !AiTranslationSettings.sendEnabled()) return;
        if (languageDialog != null) languageDialog.dismiss();
        if (busy) cancel();
        Context context = edit.getContext();
        Palette palette = Palette.settings(toolbar.isDark(), false, 0);
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(context, 18), dp(context, 20), dp(context, 18), dp(context, 20));
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(palette.card);
        surface.setCornerRadii(new float[]{dp(context, 20), dp(context, 20), dp(context, 20), dp(context, 20), 0, 0, 0, 0});
        panel.setBackground(surface);
        TextView title = new TextView(context);
        title.setText(label(context, "翻译成", "Translate into"));
        title.setTextSize(20);
        title.setTextColor(palette.textPrimary);
        title.setPadding(dp(context, 10), 0, dp(context, 10), dp(context, 14));
        panel.addView(title, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout choices = new LinearLayout(context);
        choices.setOrientation(LinearLayout.VERTICAL);
        String active = targetLanguage();
        addLanguageChoice(choices, label(context, "默认", "Default") + " · "
                + TranslationLanguages.name(AiTranslationSettings.sendLanguage()), null,
                temporaryTarget == null, palette);
        for (int index = 0; index < LANGUAGE_CODES.length; index++) {
            addLanguageChoice(choices, LANGUAGE_NAMES[index], LANGUAGE_CODES[index],
                    temporaryTarget != null && active.equals(LANGUAGE_CODES[index]), palette);
        }
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(false);
        scroll.addView(choices, new ScrollView.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, Math.min(dp(context, 440),
                context.getResources().getDisplayMetrics().heightPixels / 2)));
        Dialog dialog = new Dialog(context);
        languageDialog = dialog;
        dialog.setContentView(panel);
        dialog.setOnDismissListener(ignored -> { if (languageDialog == dialog) languageDialog = null; });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        if (window != null) window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void addLanguageChoice(LinearLayout parent, String name, String code, boolean selected, Palette palette) {
        Context context = parent.getContext();
        TextView row = new TextView(context);
        row.setText(String.format(java.util.Locale.ROOT, "%s%s", name, selected ? "   ✓" : ""));
        row.setTextSize(16);
        row.setTextColor(palette.textPrimary);
        row.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinHeight(dp(context, 48));
        row.setFocusable(true);
        row.setContentDescription(name);
        row.setSelected(selected);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(palette.pressed), null, null));
        row.setOnClickListener(ignored -> {
            setTemporaryTarget(code);
            if (languageDialog != null) languageDialog.dismiss();
        });
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.RadioButton");
                info.setCheckable(true);
                info.setChecked(selected);
            }
        });
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    void attach() {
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
        ViewTreeObserver previous = observer.get();
        if (previous != null && previous.isAlive()) previous.removeOnPreDrawListener(this);
        observer.clear();
    }

    @Override public boolean onPreDraw() {
        EditText edit = input.get();
        FrameLayout host = root.get();
        visible = !removed && host != null && LiveTranslation.visible(edit, true, visibleBounds);
        if (busy && !targetLanguage().equals(requestTarget)) cancel();
        if (visible && AiTranslationSettings.sendEnabled()) {
            if (!hostClosing && !hostRestoring) {
                if (busy && !sameContext(requestContext, draftContext(edit))) cancel();
                if (undo.getVisibility() == View.VISIBLE
                        && !sameContext(acceptedContext, draftContext(edit))) invalidateDraft();
                restoreRetained(edit);
            }
            toolbar.setVisibility(View.VISIBLE);
            toolbar.update(edit, busy);
            toolbar.setLanguage(targetLanguage());
            // getGlobalVisibleRect uses the root/window coordinate space. Keep the
            // input and decor positions in that space too, including offset dialogs.
            edit.getLocationInWindow(inputLocation);
            int anchorTop = toolbarAnchorTop(edit, host);
            boolean geometryChanged = !visibleBounds.equals(previousBounds)
                    || host.getWidth() != previousRootWidth
                    || toolbar.getMeasuredWidth() != previousToolbarWidth
                    || toolbar.getMeasuredHeight() != previousToolbarHeight
                    || edit.getWidth() != previousInputWidth
                    || anchorTop != previousAnchorTop;
            if (geometryChanged) {
                host.getLocationInWindow(rootLocation);
                int x = Math.max(0, Math.min(host.getWidth() - toolbar.getMeasuredWidth(),
                        inputLocation[0] - rootLocation[0] + edit.getWidth() - toolbar.getMeasuredWidth()));
                int y = Math.max(0, anchorTop - rootLocation[1] - toolbar.getHeight() - dp(edit.getContext(), 4));
                if (toolbar.getX() != x) toolbar.setX(x);
                if (toolbar.getY() != y) toolbar.setY(y);
                previousBounds.set(visibleBounds);
                previousRootWidth = host.getWidth();
                previousToolbarWidth = toolbar.getMeasuredWidth();
                previousToolbarHeight = toolbar.getMeasuredHeight();
                previousInputWidth = edit.getWidth();
                previousAnchorTop = anchorTop;
            }
        } else {
            previousBounds.setEmpty();
            toolbar.setVisibility(View.GONE);
            toolbar.stop();
            if (busy) cancel();
        }
        return true;
    }

    private int toolbarAnchorTop(EditText edit, FrameLayout host) {
        int top = inputLocation[1];
        int reach = dp(edit.getContext(), 128);
        View branch = edit;
        anchorNodesRemaining = 48;
        // Native reply quotes sit beside the input's branch in a compact composer panel.
        // Inspect only that nearby hierarchy, never the room's comment tree or the decor.
        for (int level = 0; level < 3 && branch.getParent() instanceof ViewGroup; level++) {
            ViewGroup parent = (ViewGroup) branch.getParent();
            if (parent == host || parent.getHeight() > edit.getHeight() + reach) break;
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
        EditText edit = input.get();
        if (edit != null) {
            toolbar.update(edit, busy);
            toolbar.setLanguage(targetLanguage());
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
        final long ticket = ++revision;
        final long room = epoch;
        final long history = HISTORY.generation();
        final String target = targetLanguage();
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
                () -> visible && revision == ticket && !removed && configuredForDraft(profile, target),
                (value, error) -> {
                    EditText current = input.get();
                    if (removed || current == null || ticket != revision || room != epoch
                            || history != HISTORY.generation()) return;
                    busy = false;
                    pending = null;
                    refresh();
                    if (!LiveTranslation.visible(current, true) || !configuredForDraft(profile, target)
                            || !sameContext(context, draftContext(current))) {
                        draft.cancelPending();
                        return;
                    }
                    if (error != null) { toast(current.getContext(), failure(current.getContext(), error)); return; }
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
                            || !configuredForDraft(profile, target) || !LiveTranslation.visible(current, true)
                            || !sameContext(context, draftContext(current))) return;
                    if (inserted) {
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

    boolean replace(EditText edit, String value) {
        return replace(edit, value, LiveEmojiSpans.capture(edit.getText(), edit.getResources()));
    }

    boolean replace(EditText edit, String value, LiveEmojiSpans emoji) {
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

    void remove() {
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
