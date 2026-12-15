package com.ssrtvb.tiktoklivetranslate;

import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.method.MovementMethod;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Presentation-only LIVE translation. No comment model or send action is changed. */
final class LiveTranslation {
    interface Callback {
        void completed(String value, Throwable error);
        default void progressed(String value) { }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final TranslationDispatcher REQUESTS = new TranslationDispatcher();
    private static final TranslationDisplayRegistry DISPLAYS = new TranslationDisplayRegistry(10_000);
    private static final Map<TextView, WeakReference<Incoming>> ROWS = new WeakHashMap<>();
    private static final Map<EditText, WeakReference<Composer>> COMPOSERS = new WeakHashMap<>();
    private static final LinkedHashSet<Incoming> FRAMES = new LinkedHashSet<>();
    private static final int FRAME_MILLIS = 80;
    private static final int ROWS_PER_FRAME = 8;
    private static boolean frameScheduled;
    private static String configuration = "";
    private static boolean initialized;
    private static boolean ownCommentsEnabled;
    private static long epoch;

    private LiveTranslation() { }

    static void install(Application app, ClassLoader loader) {
        initialize(app);
        LiveTranslationHooks.install(app, loader);
    }

    static synchronized void initialize(Context context) {
        AiTranslationSettings.init(context);
        if (initialized) return;
        initialized = true;
        REQUESTS.setConcurrency(AiTranslationSettings.concurrency());
        DISPLAYS.setLimit(AiTranslationSettings.displayRecordLimit());
        ownCommentsEnabled = AiTranslationSettings.translateOwnCommentsEnabled();
        configuration = configuration();
        AiTranslationSettings.listen(() -> {
            if (Looper.myLooper() == Looper.getMainLooper()) settingsChanged();
            else MAIN.post(LiveTranslation::settingsChanged);
        });
    }

    private static String configuration() {
        AiTranslationSettings.Profile profile = AiTranslationSettings.active();
        return (profile == null ? "" : profile.fingerprint()) + ':'
                + AiTranslationSettings.receiveEnabled() + ':' + AiTranslationSettings.sendEnabled() + ':'
                + AiTranslationSettings.receiveLanguage() + ':' + AiTranslationSettings.sendLanguage() + ':'
                + AiTranslationSettings.excludedReceiveLanguages() + ':' + AiTranslationSettings.requestOptions().fingerprint();
    }

    private static void settingsChanged() {
        String next = configuration();
        boolean changed = !next.equals(configuration);
        boolean ownChanged = ownCommentsEnabled != AiTranslationSettings.translateOwnCommentsEnabled();
        ownCommentsEnabled = AiTranslationSettings.translateOwnCommentsEnabled();
        // A concurrency-only edit must not discard successful work or invalidate the composer.
        if (changed) {
            configuration = next;
            epoch++;
            REQUESTS.clear();
            for (Incoming row : rows()) row.remove();
            ROWS.clear();
            DISPLAYS.clear();
            for (Composer composer : composers()) composer.cancel();
        }
        // Invalidate old configuration work before changing the limit can start queued requests.
        REQUESTS.setConcurrency(AiTranslationSettings.concurrency());
        DISPLAYS.setLimit(AiTranslationSettings.displayRecordLimit());
        // Refreshing rows can enqueue requests, so it must see the new limit as well.
        if (changed || ownChanged) LiveTranslationHooks.refreshVisible();
        // A presentation edit reuses the accepted translation, without a new request.
        for (Incoming row : rows()) row.refreshAppearance();
        for (Composer composer : composers()) composer.refresh();
    }

    private static boolean configured(AiTranslationSettings.Profile profile, String target, boolean outgoing) {
        AiTranslationSettings.Profile active = AiTranslationSettings.active();
        return profile != null && active != null && profile.fingerprint().equals(active.fingerprint())
                && (outgoing ? AiTranslationSettings.sendEnabled() : AiTranslationSettings.receiveEnabled())
                && target.equals(outgoing ? AiTranslationSettings.sendLanguage() : AiTranslationSettings.receiveLanguage());
    }

    /** Only call on the UI thread. Worker predicates use the last frame's volatile visibility. */
    private static boolean visible(View view, boolean focused) {
        return visible(view, focused, new Rect());
    }

    private static boolean visible(View view, boolean focused, Rect bounds) {
        bounds.setEmpty();
        return view != null && view.isAttachedToWindow() && view.isShown()
                && (!focused || view.hasFocus()) && view.getGlobalVisibleRect(bounds);
    }

    static TranslationDispatcher.Cancelable translateTest(AiTranslationSettings.Profile profile,
            String text, String target, Callback callback) {
        AtomicBoolean active = new AtomicBoolean(true);
        TranslationDispatcher.Cancelable pending = request(profile, text, target, true, active::get, callback);
        return () -> { active.set(false); pending.cancel(); };
    }

    private static TranslationDispatcher.Cancelable request(AiTranslationSettings.Profile profile,
            String text, String target, boolean outgoing, java.util.function.BooleanSupplier valid,
            Callback callback) {
        AiTranslationSettings.RequestOptions options = AiTranslationSettings.requestOptions();
        String key = (profile == null ? "unconfigured" : profile.fingerprint()) + '\0'
                + options.fingerprint() + '\0' + target + '\0' + text;
        return REQUESTS.submit(key, outgoing, valid, options.timeoutMillis(), (remainingMillis, progress) -> {
            try { return AiTranslationClient.translate(profile, text, target, options, remainingMillis, progress::accept); }
            catch (AiTranslationClient.TranslationException failure) {
                AiTranslationSettings.Profile active = AiTranslationSettings.active();
                // Apply throttling even if the row was recycled and its callback was cancelled.
                if (failure.status == 429 && active != null && profile != null
                        && active.fingerprint().equals(profile.fingerprint())
                        && options.fingerprint().equals(AiTranslationSettings.requestOptions().fingerprint())) {
                    REQUESTS.pauseIncoming(Math.max(1000, failure.retryAfterMillis));
                }
                throw failure;
            }
        }, new TranslationDispatcher.Callback() {
            @Override public void completed(String value, Throwable error) { callback.completed(value, error); }
            @Override public void progressed(String value) { callback.progressed(value); }
        });
    }

    /** One bounded UI batch for all rows; provider tokens never post one task per fragment. */
    private static void frame(Incoming row) {
        synchronized (FRAMES) {
            if (row.removed) return;
            FRAMES.add(row);
            if (frameScheduled) return;
            frameScheduled = true;
            MAIN.postDelayed(LiveTranslation::drawFrames, FRAME_MILLIS);
        }
    }

    private static void drawFrames() {
        ArrayList<Incoming> batch = new ArrayList<>();
        synchronized (FRAMES) {
            Iterator<Incoming> rows = FRAMES.iterator();
            while (rows.hasNext() && batch.size() < ROWS_PER_FRAME) {
                batch.add(rows.next());
                rows.remove();
            }
            frameScheduled = !FRAMES.isEmpty();
            if (frameScheduled) MAIN.postDelayed(LiveTranslation::drawFrames, FRAME_MILLIS);
        }
        long now = SystemClock.uptimeMillis();
        for (Incoming row : batch) row.drawFrame(now);
    }

    /** Called after the host has rendered the original chat or pinned comment. */
    static void bindIncoming(TextView text, Object message, String original) {
        bindIncoming(text, message, original, 0, null);
    }

    static void bindIncoming(TextView text, Object message, String original, long currentRoomId) {
        bindIncoming(text, message, original, currentRoomId, null);
    }

    static void bindIncoming(TextView text, Object message, String original, long currentRoomId, LivePinnedComment pin) {
        bindIncoming(text, message, original, LiveCommentIdentity.isOwn(message), currentRoomId, pin);
    }

    static void bindIncoming(TextView text, Object message, String original, boolean ownComment) {
        bindIncoming(text, message, original, ownComment, 0, null);
    }

    static void unbindIncoming(TextView text) {
        WeakReference<Incoming> reference = ROWS.remove(text);
        Incoming row = reference == null ? null : reference.get();
        if (row != null) row.remove();
    }

    private static void bindIncoming(TextView text, Object message, String original, boolean ownComment,
            long currentRoomId, LivePinnedComment pin) {
        if (Looper.myLooper() != Looper.getMainLooper() || text == null) return;
        if (ownComment && !AiTranslationSettings.translateOwnCommentsEnabled()
                || pin != null && (!pin.current() || pin.view() != text || pin.message() != message)) {
            unbindIncoming(text);
            return;
        }
        WeakReference<Incoming> saved = ROWS.get(text);
        Incoming previous = saved == null ? null : saved.get();
        if (previous != null) {
            if (previous.message.get() == message && previous.ownComment == ownComment && previous.original.equals(original)
                    && (previous.pin == null) == (pin == null)
                    && previous.current() && (previous.displayed == null || previous.showingTranslation(text))) {
                // The registry resolves implicit and explicit room IDs before promoting a local
                // message. Detaching first would consume an animation that is still in progress.
                TranslationDisplayRegistry.Entry resolved = DISPLAYS.entry(message, currentRoomId,
                        previous.displayConfiguration, original);
                if (previous.displayEntry.sharesWith(resolved)) {
                    // A partial native refresh can reset touch handling without replacing
                    // the decorated text. Preserve the fold state and the new native delegate.
                    InlineMovement action = previous.inlineMovement;
                    if (action != null && text.getMovementMethod() != action) {
                        action.cancelGesture();
                        previous.installMovement(text, action.target, action.activate);
                    }
                    return;
                }
            }
            previous.remove();
            ROWS.remove(text);
        }
        AiTranslationSettings.Profile profile = AiTranslationSettings.active();
        if (!AiTranslationSettings.receiveEnabled() || profile == null || !profile.ready()) return;
        CharSequence rendered = pin == null ? text.getText() : pin.origin();
        if (rendered == null || !rendered.toString().contains(original)) return;
        LiveEmojiSpans emoji = LiveEmojiSpans.capture(rendered, text.getResources());
        if (!LiveTranslationPolicy.translatable(original)
                || LiveTranslationLanguagePolicy.isExcluded(original, AiTranslationSettings.excludedReceiveLanguages())) return;
        Incoming row = new Incoming(text, message, original, rendered, profile, epoch, ownComment, emoji, currentRoomId, pin);
        ROWS.put(text, new WeakReference<>(row));
        row.observe();
    }

    /** Called by the LIVE composer lifecycle hook; one toolbar per native input. */
    static void attachComposer(EditText input) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> attachComposer(input)); return; }
        if (input == null) return;
        WeakReference<Composer> saved = COMPOSERS.get(input);
        Composer existing = saved == null ? null : saved.get();
        if (existing != null && !existing.removed) return;
        View root = input.getRootView();
        if (!(root instanceof FrameLayout)) return;
        Composer composer = new Composer(input, (FrameLayout) root);
        COMPOSERS.put(input, new WeakReference<>(composer));
        composer.attach();
    }

    static void leaveRoom() {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(LiveTranslation::leaveRoom); return; }
        stopRuntime();
        clearDisplayHistory();
    }

    /** Release Views and pending work without forgetting which messages have already animated. */
    static void stopRuntime() {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(LiveTranslation::stopRuntime); return; }
        epoch++;
        REQUESTS.clear();
        for (Incoming row : rows()) row.remove();
        ROWS.clear();
        for (Composer composer : composers()) composer.remove();
        COMPOSERS.clear();
    }

    static void clearDisplayHistory() {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(LiveTranslation::clearDisplayHistory); return; }
        DISPLAYS.clear();
    }

    private static java.util.List<Incoming> rows() {
        java.util.List<Incoming> result = new ArrayList<>();
        for (WeakReference<Incoming> reference : ROWS.values()) {
            Incoming row = reference.get();
            if (row != null) result.add(row);
        }
        return result;
    }

    private static java.util.List<Composer> composers() {
        java.util.List<Composer> result = new ArrayList<>();
        for (WeakReference<Composer> reference : COMPOSERS.values()) {
            Composer composer = reference.get();
            if (composer != null) result.add(composer);
        }
        return result;
    }

    private static final class Incoming implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnPreDrawListener {
        final WeakReference<TextView> view;
        final WeakReference<Object> message;
        final LivePinnedComment pin;
        final String original;
        final CharSequence rendered;
        final LiveEmojiSpans emoji;
        final AiTranslationSettings.Profile profile;
        final String target;
        final long generation;
        final boolean ownComment;
        final String displayConfiguration;
        final long displayRoom;
        TranslationDisplayRegistry.Entry displayEntry;
        boolean displayAttached;
        CharSequence displayed;
        String translatedValue;
        String previewValue = "";
        String shownValue = "";
        String queuedProgress;
        long queuedTicket;
        boolean revealing;
        volatile boolean animated;
        volatile boolean afterComplete;
        int translatedColor;
        int displayedColor;
        int originalMaxLines = -1;
        int appliedMaxLines = -1;
        WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);
        final Rect visibleBounds = new Rect();
        TranslationDispatcher.Cancelable pending;
        volatile boolean visible;
        volatile long requestRevision;
        boolean attempted;
        boolean waiting;
        volatile boolean removed;
        boolean retryable;
        InlineMovement inlineMovement;
        boolean originalClickable;
        boolean originalLongClickable;
        boolean originalFocusable;
        boolean originalFocusableInTouchMode;

        Incoming(TextView view, Object message, String original, CharSequence rendered,
                AiTranslationSettings.Profile profile, long generation, boolean ownComment, LiveEmojiSpans emoji,
                long currentRoomId, LivePinnedComment pin) {
            this.view = new WeakReference<>(view);
            this.message = new WeakReference<>(message);
            this.pin = pin;
            this.original = original;
            // Copy spans: TikTok may reuse a mutable builder for another row later.
            this.rendered = rendered instanceof Spanned ? new android.text.SpannedString(rendered) : rendered.toString();
            this.emoji = emoji;
            this.profile = profile;
            this.target = AiTranslationSettings.receiveLanguage();
            this.generation = generation;
            this.ownComment = ownComment;
            this.displayConfiguration = configuration;
            this.displayRoom = currentRoomId;
            this.displayEntry = DISPLAYS.entry(message, currentRoomId, displayConfiguration, original);
            this.animated = AiTranslationSettings.animatedTranslationEnabled();
            this.afterComplete = AiTranslationSettings.revealAfterComplete();
        }

        void observe() {
            TextView text = view.get();
            if (text == null) return;
            text.addOnAttachStateChangeListener(this);
            watch(text);
            onPreDraw();
        }

        void watch(View text) {
            unwatch();
            ViewTreeObserver current = text.getViewTreeObserver();
            if (current.isAlive()) {
                current.addOnPreDrawListener(this);
                observer = new WeakReference<>(current);
            }
        }

        void unwatch() {
            ViewTreeObserver previous = observer.get();
            if (previous != null && previous.isAlive()) previous.removeOnPreDrawListener(this);
            observer.clear();
        }

        boolean current() {
            TextView text = view.get();
            if (removed || generation != epoch || !displayEntry.valid() || message.get() == null || text == null
                    || ownComment && !AiTranslationSettings.translateOwnCommentsEnabled()) return false;
            if (pin != null) {
                if (!pin.current()) return false;
                CharSequence origin = pin.origin();
                return displayed != null ? origin == displayed : android.text.TextUtils.equals(origin, rendered);
            }
            String value = text.getText().toString();
            return value.contentEquals(rendered) || displayed != null && value.contentEquals(displayed);
        }

        boolean showingTranslation(TextView text) {
            return pin != null ? pin.origin() == displayed : text.getText().toString().contentEquals(displayed);
        }

        void render(TextView text, CharSequence value) {
            if (pin != null) pin.render(text, value);
            else text.setText(value, TextView.BufferType.SPANNABLE);
        }

        @Override public boolean onPreDraw() {
            if (!current()) { remove(); return true; }
            TextView text = view.get();
            visible = LiveTranslation.visible(text, false, visibleBounds);
            if (visible && !displayAttached) {
                Object model = message.get();
                if (model == null) { remove(); return true; }
                // An invisible row can outlive its evicted history record. Rejoin the
                // registry before attaching so another View cannot animate a separate
                // record for this same message; also observe IDs assigned while hidden.
                displayEntry = DISPLAYS.entry(model, displayRoom, displayConfiguration, original);
                displayEntry.attach(this);
                displayAttached = true;
                String accepted = displayEntry.acceptedText();
                if (accepted == null && attempted && translatedValue != null) accepted = translatedValue;
                if (accepted != null) {
                    attempted = true;
                    waiting = false;
                    if (original.equals(accepted)) clearDisplay();
                    else showTranslation(accepted);
                }
            }
            if (visible && !attempted) {
                attempted = true;
                waiting = true;
                previewValue = shownValue = "";
                show(label(text.getContext(), "翻译中…", "Translating…"), 0xffd0d0d0);
                final long ticket = ++requestRevision;
                TranslationDispatcher.Cancelable submitted = request(profile, original, target, false,
                        () -> visible && !removed && requestRevision == ticket && configured(profile, target, false)
                                && (!ownComment || AiTranslationSettings.translateOwnCommentsEnabled()),
                        new Callback() {
                            @Override public void progressed(String value) { queueProgress(ticket, value); }
                            @Override public void completed(String value, Throwable error) {
                                if (Looper.myLooper() == Looper.getMainLooper()) complete(ticket, value, error);
                                else MAIN.post(() -> complete(ticket, value, error));
                            }
                        });
                if (waiting && requestRevision == ticket && !removed) pending = submitted;
                else submitted.cancel();
            } else if (!visible) {
                suspend();
            }
            return true;
        }

        void queueProgress(long ticket, String value) {
            synchronized (this) {
                if (removed || requestRevision != ticket) return;
                queuedProgress = value;
                queuedTicket = ticket;
            }
            if (animated && !afterComplete) frame(this);
        }

        void takeProgress() {
            synchronized (this) {
                if (queuedProgress != null && queuedTicket == requestRevision) previewValue = queuedProgress;
                queuedProgress = null;
            }
            if (!previewValue.isEmpty()) displayEntry.progress(previewValue);
        }

        void complete(long ticket, String value, Throwable error) {
            if (requestRevision != ticket || removed) return;
            pending = null;
            if (!current() || !configured(profile, target, false)) { remove(); return; }
            TextView text = view.get();
            if (!LiveTranslation.visible(text, false)) { suspend(); return; }
            takeProgress();
            waiting = false;
            // A sibling's retry can succeed before an older failure callback reaches this
            // View. The message's accepted result wins over that obsolete failure.
            if (error != null && displayEntry.acceptedText() != null) {
                value = displayEntry.acceptedText();
                error = null;
            }
            if (error != null) {
                if (animated && !afterComplete && !shownValue.isEmpty()) {
                    showFailure(label(text.getContext(), "译文未完成", "Incomplete translation"), ticket, shownValue);
                } else showFailure(incomingFailure(text.getContext(), error), ticket);
            } else if (original.equals(value)) {
                displayEntry.accept(value, SystemClock.uptimeMillis(), false, false, 0, "");
                clearDisplay();
                for (Incoming sibling : siblings()) {
                    sibling.waiting = false;
                    sibling.clearDisplay();
                }
            } else {
                showTranslation(value);
            }
        }

        void drawFrame(long now) {
            if (!current() || !configured(profile, target, false)) { remove(); return; }
            if (!LiveTranslation.visible(view.get(), false)) { suspend(); return; }
            takeProgress();
            if (!animated) {
                if (translatedValue != null) showAccepted();
                return;
            }
            if (waiting && !afterComplete && !previewValue.isEmpty()) {
                showPreview(displayEntry.display(now));
            } else if (revealing && translatedValue != null) {
                String value = displayEntry.display(now);
                if (!displayEntry.animating()) {
                    revealing = false;
                    showAccepted();
                } else {
                    showPreview(value);
                    frame(this);
                }
            }
        }

        void showPreview(String value) {
            shownValue = value;
            TextView text = view.get();
            if (text == null) return;
            translatedColor = TranslationAppearance.resolveColor(AiTranslationSettings.translationColor());
            if (value.isEmpty()) show(label(text.getContext(), "翻译中…", "Translating…"), 0xffd0d0d0);
            else show(value, translatedColor);
        }

        void showTranslation(String value) {
            translatedValue = value;
            long now = SystemClock.uptimeMillis();
            displayEntry.accept(value, now, animated, AiTranslationSettings.revealByCharacter(),
                    AiTranslationSettings.revealDurationMillis(), shownValue);
            if (!displayEntry.animating()) {
                showAccepted();
            } else {
                revealing = true;
                showPreview(displayEntry.display(now));
                frame(this);
            }
            // A retry can finish after another View of this message has already shown a
            // failure. All still-visible siblings reuse the same accepted text and clock.
            for (Incoming sibling : siblings()) {
                sibling.translatedValue = value;
                sibling.waiting = false;
                sibling.revealing = true; // drawFrame also publishes an already-consumed final value.
                frame(sibling);
            }
        }

        private java.util.List<Incoming> siblings() {
            java.util.List<Incoming> siblings = new ArrayList<>();
            for (Incoming row : rows()) {
                if (row != this && row.displayAttached && row.current()
                        && displayEntry.sharesWith(row.displayEntry)) siblings.add(row);
            }
            return siblings;
        }

        void showAccepted() {
            revealing = false;
            displayEntry.finish();
            shownValue = translatedValue;
            translatedColor = TranslationAppearance.resolveColor(AiTranslationSettings.translationColor());
            show(translatedValue, translatedColor, true);
        }

        void refreshAppearance() {
            if (!current()) { remove(); return; }
            boolean enabled = AiTranslationSettings.animatedTranslationEnabled();
            boolean changed = animated != enabled;
            boolean modeChanged = afterComplete != AiTranslationSettings.revealAfterComplete();
            animated = enabled;
            afterComplete = AiTranslationSettings.revealAfterComplete();
            if ((changed && !enabled) || (modeChanged && afterComplete && waiting)) {
                if (translatedValue != null) showAccepted();
                else if (waiting) {
                    shownValue = "";
                    TextView text = view.get();
                    show(label(text.getContext(), "翻译中…", "Translating…"), 0xffd0d0d0);
                }
            } else if ((changed || modeChanged) && waiting && enabled && !afterComplete) {
                frame(this);
            }
            if ((translatedValue == null && !(waiting && !shownValue.isEmpty())) || !current()) return;
            int color = TranslationAppearance.resolveColor(AiTranslationSettings.translationColor());
            if (color == translatedColor) return;
            translatedColor = color;
            if (revealing || waiting) showPreview(shownValue);
            else if (translatedValue != null) showAccepted();
        }

        void show(String value, int color) {
            show(value, color, false);
        }

        void show(String value, int color, boolean complete) {
            TextView text = view.get();
            if (text == null) return;
            if (displayed != null && displayedColor == color
                    && displayed.toString().equals(rendered + "\n" + value + (complete ? TranslationCopyIcon.SUFFIX : ""))) return;
            restoreMovement(text);
            if (displayed == null && pin == null) {
                originalMaxLines = text.getMaxLines();
                if (originalMaxLines > 0 && originalMaxLines < Integer.MAX_VALUE - 3) {
                    appliedMaxLines = originalMaxLines + 3;
                    text.setMaxLines(appliedMaxLines);
                }
            }
            // Measure only the text currently shown. Reserving three full lines here
            // leaves an empty block below short pending or animated translations.
            int start = rendered.length() + 1;
            SpannableStringBuilder result = new SpannableStringBuilder(rendered).append('\n').append(emoji.render(value));
            result.setSpan(new RelativeSizeSpan(.9f), start, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            result.setSpan(new ForegroundColorSpan(color), start, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            TranslationCopyIcon icon = null;
            if (complete) {
                icon = new TranslationCopyIcon(color, label(text.getContext(), "复制译文", "Copy translation"));
                result.append(TranslationCopyIcon.SUFFIX);
                result.setSpan(icon, result.length() - 1, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            displayed = result;
            displayedColor = color;
            render(text, result);
            if (icon != null) installMovement(text, icon, () -> copyTranslation(value));
        }

        void copyTranslation(String value) {
            TextView text = view.get();
            if (waiting || revealing || retryable || !displayAttached || !current()
                    || !value.equals(translatedValue) || !value.equals(displayEntry.acceptedText())
                    || !configured(profile, target, false) || !LiveTranslation.visible(text, false)) return;
            Context context = text.getContext();
            try {
                ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
                if (clipboard == null) return;
                clipboard.setPrimaryClip(ClipData.newPlainText(label(context, "译文", "Translation"), value));
            } catch (RuntimeException unavailable) {
                toast(context, label(context, "复制失败", "Couldn’t copy translation"));
                return;
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                toast(context, label(context, "已复制译文", "Translation copied"));
            }
        }

        void showFailure(String value, long ticket) {
            showFailure(value, ticket, null);
        }

        void showFailure(String value, long ticket, String preview) {
            TextView text = view.get();
            if (text == null) return;
            String retry = label(text.getContext(), "重试", "Retry");
            String heading = value + " · " + retry;
            show(preview == null ? heading : heading + "\n" + preview, 0xffffd180);
            retryable = true;
            SpannableStringBuilder result = new SpannableStringBuilder(displayed);
            ClickableSpan action = new ClickableSpan() {
                @Override public void onClick(View widget) {
                    if (!retryable || waiting || requestRevision != ticket || !current()
                            || !configured(profile, target, false) || !LiveTranslation.visible(text, false)) return;
                    retryable = false;
                    attempted = false;
                    onPreDraw();
                }
            };
            int retryEnd = rendered.length() + 1 + heading.length();
            result.setSpan(action, retryEnd - retry.length(), retryEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            displayed = result;
            render(text, result);
            installMovement(text, action, () -> action.onClick(text));
        }

        void installMovement(TextView text, Object target, Runnable action) {
            originalClickable = text.isClickable();
            originalLongClickable = text.isLongClickable();
            originalFocusable = text.isFocusable();
            originalFocusableInTouchMode = text.isFocusableInTouchMode();
            inlineMovement = new InlineMovement(text.getMovementMethod(), target, action);
            text.setMovementMethod(inlineMovement);
            // MovementMethod makes a TextView keyboard-focusable. A comment remains a comment;
            // only the appended action gets a new touch target.
            restoreFlags(text);
        }

        void restoreFlags(TextView text) {
            text.setClickable(originalClickable);
            text.setLongClickable(originalLongClickable);
            text.setFocusableInTouchMode(originalFocusableInTouchMode);
            text.setFocusable(originalFocusable);
        }

        void restoreMovement(TextView text) {
            retryable = false;
            if (inlineMovement == null) return;
            if (text.getMovementMethod() == inlineMovement) {
                text.setMovementMethod(inlineMovement.delegate);
                restoreFlags(text);
            }
            inlineMovement = null;
        }

        void clearDisplay() {
            TextView text = view.get();
            if (text != null) restoreMovement(text);
            if (text != null && displayed != null) {
                int restored = LiveTranslationPolicy.restoreMaxLines(text.getMaxLines(), appliedMaxLines, originalMaxLines);
                if (restored != text.getMaxLines()) text.setMaxLines(restored);
                if (showingTranslation(text)) {
                    if (pin != null) pin.render(text, rendered);
                    else text.setText(rendered);
                }
            }
            displayed = null;
            translatedValue = null;
            previewValue = shownValue = "";
            revealing = false;
            originalMaxLines = -1;
            appliedMaxLines = -1;
        }

        void suspend() {
            visible = false;
            if (inlineMovement != null) inlineMovement.cancelGesture();
            requestRevision++;
            if (pending != null) pending.cancel();
            pending = null;
            synchronized (this) { queuedProgress = null; }
            synchronized (FRAMES) { FRAMES.remove(this); }
            if (displayAttached) {
                displayEntry.detach(this);
                displayAttached = false;
            }
            if (revealing && translatedValue != null) {
                // Detaching the last owner consumes an accepted animation in the registry,
                // but a hidden native row must never receive the remaining translated text.
                // Re-entry either rejoins an active sibling or obtains the successful cache
                // result, whose consumed record causes it to be shown in full.
                attempted = false;
                clearDisplay();
            }
            if (waiting || retryable) {
                waiting = false;
                attempted = false;
                clearDisplay();
            }
        }

        void remove() {
            removed = true;
            suspend();
            clearDisplay();
            unwatch();
            TextView text = view.get();
            if (text != null) text.removeOnAttachStateChangeListener(this);
        }

        @Override public void onViewAttachedToWindow(View view) {
            if (removed) return;
            watch(view);
            onPreDraw();
        }

        @Override public void onViewDetachedFromWindow(View view) {
            unwatch();
            suspend();
        }
    }

    /** Native links and keys keep their delegate. Only a gesture starting on our action belongs to us. */
    private static final class InlineMovement implements MovementMethod {
        final MovementMethod delegate;
        final Object target;
        final Runnable activate;
        private Spanned pressedText;
        private boolean cancelled;
        private float downX, downY;
        private long downTime;
        private int slop;

        InlineMovement(MovementMethod delegate, Object target, Runnable activate) {
            this.delegate = delegate;
            this.target = target;
            this.activate = activate;
        }

        void cancelGesture() { pressedText = null; }

        @Override public boolean onTouchEvent(TextView widget, android.text.Spannable text, MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                pressedText = event.getPointerCount() == 1 && hits(widget, text, event.getX(), event.getY()) ? text : null;
                if (pressedText != null) {
                    cancelled = false;
                    downX = event.getX();
                    downY = event.getY();
                    downTime = event.getDownTime();
                    slop = ViewConfiguration.get(widget.getContext()).getScaledTouchSlop();
                    return true;
                }
            }
            if (pressedText == null) return delegate != null && delegate.onTouchEvent(widget, text, event);
            if (action == MotionEvent.ACTION_CANCEL) {
                cancelGesture();
                return true;
            }
            if (!cancelled) {
                // A new buffer may retain both the same characters and the same icon span.
                cancelled = text != pressedText || event.getPointerCount() != 1 || action == MotionEvent.ACTION_POINTER_DOWN
                        || action == MotionEvent.ACTION_POINTER_UP || event.getDownTime() != downTime
                        || event.getEventTime() - downTime >= ViewConfiguration.getLongPressTimeout()
                        || leftTapArea(widget, text, event);
            }
            if (action == MotionEvent.ACTION_UP) {
                cancelGesture();
                // TextView calls View.onTouchEvent first. Cancel its posted click so tapping
                // this action cannot also open the native reply UI on a clickable row.
                if (widget.isClickable()) {
                    widget.cancelPendingInputEvents();
                    widget.setPressed(false);
                }
                if (!cancelled && widget.getMovementMethod() == this && widget.getText() == text) activate.run();
            }
            return true;
        }

        private boolean leftTapArea(TextView widget, Spanned text, MotionEvent event) {
            // Even a sub-slop trip off the icon can be hidden in a batched MOVE.
            // Retry only needs to hit its label at the two endpoints.
            boolean copy = target instanceof TranslationCopyIcon;
            for (int i = 0; i < event.getHistorySize(); i++) {
                float x = event.getHistoricalX(i), y = event.getHistoricalY(i);
                if (outsideSlop(x, y) || (copy && !hits(widget, text, x, y))) return true;
            }
            float x = event.getX(), y = event.getY();
            return outsideSlop(x, y) || ((copy || event.getActionMasked() == MotionEvent.ACTION_UP)
                    && !hits(widget, text, x, y));
        }

        private boolean outsideSlop(float x, float y) {
            float dx = x - downX, dy = y - downY;
            return dx * dx + dy * dy > slop * slop;
        }

        private boolean hits(TextView view, Spanned text, float touchX, float touchY) {
            Layout layout = view.getLayout();
            int start = text.getSpanStart(target), end = text.getSpanEnd(target);
            if (layout == null || start < 0 || end <= start || end > layout.getText().length()) return false;
            float x = touchX - view.getTotalPaddingLeft() + view.getScrollX();
            float y = touchY - view.getTotalPaddingTop() + view.getScrollY();
            if (y < 0 || y >= layout.getHeight()) return false;
            int line = layout.getLineForVertical((int) y);
            if (start >= layout.getLineEnd(line) || end <= layout.getLineStart(line)
                    || x < layout.getLineLeft(line) || x >= layout.getLineRight(line)) return false;
            if (layout.getEllipsisCount(line) > 0) {
                int hidden = layout.getLineStart(line) + layout.getEllipsisStart(line);
                if (start < hidden + layout.getEllipsisCount(line) && end > hidden) return false;
            }
            // A cursor offset rounds the trailing half of an icon to the next character.
            // Use the laid-out selection instead, including RTL runs and wrapped labels.
            Path bounds = new Path();
            layout.getSelectionPath(start, end, bounds);
            Region region = new Region();
            region.setPath(bounds, new Region(0, layout.getLineTop(line), layout.getWidth(), layout.getLineBottom(line)));
            return region.contains((int) x, (int) y);
        }
        @Override public void initialize(TextView widget, android.text.Spannable text) { if (delegate != null) delegate.initialize(widget, text); }
        @Override public boolean onKeyDown(TextView widget, android.text.Spannable text, int keyCode, KeyEvent event) { return delegate != null && delegate.onKeyDown(widget, text, keyCode, event); }
        @Override public boolean onKeyUp(TextView widget, android.text.Spannable text, int keyCode, KeyEvent event) { return delegate != null && delegate.onKeyUp(widget, text, keyCode, event); }
        @Override public boolean onKeyOther(TextView widget, android.text.Spannable text, KeyEvent event) { return delegate != null && delegate.onKeyOther(widget, text, event); }
        @Override public void onTakeFocus(TextView widget, android.text.Spannable text, int direction) { if (delegate != null) delegate.onTakeFocus(widget, text, direction); }
        @Override public boolean onTrackballEvent(TextView widget, android.text.Spannable text, MotionEvent event) { return delegate != null && delegate.onTrackballEvent(widget, text, event); }
        @Override public boolean onGenericMotionEvent(TextView widget, android.text.Spannable text, MotionEvent event) { return delegate != null && delegate.onGenericMotionEvent(widget, text, event); }
        @Override public boolean canSelectArbitrarily() { return delegate != null && delegate.canSelectArbitrarily(); }
    }

    private static final class Composer implements ViewTreeObserver.OnPreDrawListener,
            View.OnAttachStateChangeListener, TextWatcher {
        final WeakReference<EditText> input;
        WeakReference<FrameLayout> root;
        WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);
        final ComposerToolbar toolbar;
        final TextView translate;
        final TextView undo;
        final LiveTranslationPolicy.Draft draft = new LiveTranslationPolicy.Draft();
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

        Composer(EditText input, FrameLayout root) {
            this.input = new WeakReference<>(input);
            this.root = new WeakReference<>(root);
            Context context = input.getContext();
            toolbar = new ComposerToolbar(context);
            translate = toolbar.translate;
            undo = toolbar.undo;
            translate.setOnClickListener(v -> translate());
            undo.setOnClickListener(v -> {
                EditText edit = this.input.get();
                if (edit == null) return;
                String original = draft.undo(edit.getText().toString());
                if (original == null) return;
                replace(edit, original);
                undo.setVisibility(View.GONE);
            });
        }

        void attach() {
            EditText edit = input.get();
            if (edit == null) return;
            edit.addTextChangedListener(this);
            edit.addOnAttachStateChangeListener(this);
            attachToolbar(edit);
        }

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
            if (visible && AiTranslationSettings.sendEnabled()) {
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
            if (edit != null) toolbar.update(edit, busy);
            toolbar.setVisibility(visible && AiTranslationSettings.sendEnabled() ? View.VISIBLE : View.GONE);
        }

        void translate() {
            EditText edit = input.get();
            if (edit == null || busy || removed || !LiveTranslation.visible(edit, true)
                    || !AiTranslationSettings.sendEnabled()) return;
            AiTranslationSettings.Profile profile = AiTranslationSettings.active();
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
            final String target = AiTranslationSettings.sendLanguage();
            draft.begin(original);
            undo.setVisibility(View.GONE);
            busy = true;
            visible = true;
            refresh();
            pending = request(profile, body, target, true,
                    () -> visible && revision == ticket && !removed && configured(profile, target, true),
                    (value, error) -> MAIN.post(() -> {
                        EditText current = input.get();
                        if (removed || current == null || ticket != revision || room != epoch) return;
                        busy = false;
                        pending = null;
                        refresh();
                        if (!LiveTranslation.visible(current, true) || !configured(profile, target, true)) {
                            draft.cancelPending();
                            return;
                        }
                        if (error != null) { toast(current.getContext(), failure(current.getContext(), error)); return; }
                        String translated = prefix + value;
                        if (!draft.accept(original, current.getText().toString(), translated)) return;
                        if (original.equals(translated)) {
                            draft.invalidate();
                            return;
                        }
                        if (replace(current, translated, emoji)) undo.setVisibility(View.VISIBLE);
                        else {
                            draft.invalidate();
                            toast(current.getContext(), label(current.getContext(), "无法插入译文，原文已保留", "Could not insert the translation; your draft is unchanged"));
                        }
                    }));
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
            finally { changing = false; }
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
            removed = true;
            visible = false;
            toolbar.stop();
            cancel();
            unwatch();
            EditText edit = input.get();
            if (edit != null) { edit.removeTextChangedListener(this); edit.removeOnAttachStateChangeListener(this); }
            if (toolbar.getParent() instanceof ViewGroup) ((ViewGroup) toolbar.getParent()).removeView(toolbar);
        }

        @Override public void afterTextChanged(Editable text) {
            if (changing) return;
            draft.invalidate();
            undo.setVisibility(View.GONE);
            if (busy) cancel();
        }
        @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
        @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
        @Override public void onViewAttachedToWindow(View view) {
            if (!removed && view instanceof EditText) attachToolbar((EditText) view);
        }
        @Override public void onViewDetachedFromWindow(View view) {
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

    static String label(Context context, String chinese, String english) {
        return "zh".equals(context.getResources().getConfiguration().getLocales().get(0).getLanguage()) ? chinese : english;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
    private static void toast(Context context, String text) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show(); }
    private static String incomingFailure(Context context, Throwable error) {
        if (error instanceof SocketTimeoutException) return label(context, "翻译超时", "Translation timed out");
        if (error instanceof java.util.concurrent.RejectedExecutionException) {
            return label(context, "翻译繁忙", "Translation busy");
        }
        if (error instanceof AiTranslationClient.TranslationException) {
            int status = ((AiTranslationClient.TranslationException) error).status;
            if (status == 429) return label(context, "翻译服务限流", "Translation rate limited");
            if (status == 401 || status == 403) return label(context, "翻译服务授权失败", "Translation authorization failed");
        }
        return label(context, "翻译失败", "Translation failed");
    }

    private static String failure(Context context, Throwable error) {
        if (error instanceof SocketTimeoutException) return label(context, "翻译超时，原文已保留", "Translation timed out; your draft is unchanged");
        if (error instanceof AiTranslationClient.TranslationException) {
            int status = ((AiTranslationClient.TranslationException) error).status;
            if (status == 429) return label(context, "AI 服务请求过多，请稍后重试", "AI service rate limit; try again later");
            if (status == 401 || status == 403) return label(context, "请检查 AI 密钥和访问权限", "Check the AI key and access permissions");
        }
        return label(context, "翻译失败，原文已保留", "Translation failed; your draft is unchanged");
    }
}
