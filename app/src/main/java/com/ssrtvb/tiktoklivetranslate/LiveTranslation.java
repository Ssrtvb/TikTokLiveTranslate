package com.ssrtvb.tiktoklivetranslate;

import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LineHeightSpan;
import android.text.style.RelativeSizeSpan;
import android.view.HapticFeedbackConstants;
import android.view.View;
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

    static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final TranslationDispatcher REQUESTS = new TranslationDispatcher();
    static final TranslationHistory HISTORY = new TranslationHistory(AiTranslationSettings.DEFAULT_DISPLAY_RECORD_LIMIT);
    private static final TranslationRequests WORK = new TranslationRequests(REQUESTS, MAIN::post);
    private static final LiveTranslationRoomHistory ROOM_HISTORY = new LiveTranslationRoomHistory();
    private static final Map<TextView, WeakReference<Incoming>> ROWS = new WeakHashMap<>();
    private static final Map<EditText, WeakReference<LiveComposer>> COMPOSERS = new WeakHashMap<>();
    private static final LinkedHashSet<Incoming> FRAMES = new LinkedHashSet<>();
    private static final int FRAME_MILLIS = 80;
    private static final int ROWS_PER_FRAME = 8;
    private static boolean frameScheduled;
    private static String configuration = "";
    private static boolean initialized;
    private static boolean ownCommentsEnabled;
    static volatile long epoch;
    private static boolean clearHistoryOnExit;
    private static boolean trimmingHistory;

    private LiveTranslation() { }

    static void install(Application app, ClassLoader loader) {
        initialize(app);
        LiveTranslationHooks.install(app, loader);
        LiveAudioCaptions.install();
    }

    static synchronized void initialize(Context context) {
        AiTranslationSettings.init(context);
        if (initialized) return;
        initialized = true;
        REQUESTS.setConcurrency(AiTranslationSettings.concurrency());
        HISTORY.setLimit(AiTranslationSettings.displayRecordLimit());
        ownCommentsEnabled = AiTranslationSettings.translateOwnCommentsEnabled();
        clearHistoryOnExit = AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit();
        configuration = configuration();
        AiTranslationSettings.listen(() -> {
            if (Looper.myLooper() == Looper.getMainLooper()) settingsChanged();
            else MAIN.post(LiveTranslation::settingsChanged);
        });
    }

    private static String configuration() {
        AiTranslationSettings.Profile profile = AiTranslationSettings.active(false);
        AiTranslationSettings.Profile sending = AiTranslationSettings.active(true);
        return (profile == null ? "" : profile.fingerprint()) + ':'
                + (sending == null ? "" : sending.fingerprint()) + ':'
                + AiTranslationSettings.receiveEnabled() + ':' + AiTranslationSettings.sendEnabled() + ':'
                + AiTranslationSettings.receiveLanguage() + ':'
                + AiTranslationSettings.excludedReceiveLanguages() + ':' + AiTranslationSettings.requestOptions().fingerprint();
    }

    private static void settingsChanged() {
        LiveAudioCaptions.settingsChanged();
        String next = configuration();
        boolean changed = !next.equals(configuration);
        boolean ownChanged = ownCommentsEnabled != AiTranslationSettings.translateOwnCommentsEnabled();
        ownCommentsEnabled = AiTranslationSettings.translateOwnCommentsEnabled();
        // A concurrency-only edit must not discard successful work or invalidate the composer.
        if (changed) {
            configuration = next;
            epoch++;
            WORK.clear();
            for (Incoming row : rows()) row.remove();
            ROWS.clear();
            HISTORY.clear();
        }
        // Draft keys already include their target. Changing it only invalidates pending drafts.
        for (LiveComposer composer : composers()) composer.settingsChanged(changed);
        // Invalidate old configuration work before changing the limit can start queued requests.
        REQUESTS.setConcurrency(AiTranslationSettings.concurrency());
        HISTORY.setLimit(AiTranslationSettings.displayRecordLimit());
        boolean clearOnExit = AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit();
        if (clearOnExit && !clearHistoryOnExit) HISTORY.retainRoom(ROOM_HISTORY.lastRoomId());
        clearHistoryOnExit = clearOnExit;
        trimHistory();
        // Refreshing rows can enqueue requests, so it must see the new limit as well.
        if (changed || ownChanged) LiveTranslationHooks.refreshVisible();
        // A presentation edit reuses the accepted translation, without a new request.
        for (Incoming row : rows()) {
            if (!AiTranslationSettings.autoRetryEnabled() || row.retries > AiTranslationSettings.autoRetryCount()) {
                row.cancelScheduledRetry();
            }
            row.refreshAppearance();
        }
    }

    static boolean configured(AiTranslationSettings.Profile profile, String target, boolean outgoing) {
        return configured(profile, target, outgoing, false);
    }

    private static boolean configured(AiTranslationSettings.Profile profile, String target, boolean outgoing, boolean manual) {
        AiTranslationSettings.Profile active = AiTranslationSettings.active(outgoing);
        return profile != null && active != null && profile.fingerprint().equals(active.fingerprint())
                && (outgoing ? AiTranslationSettings.sendEnabled() : manual || AiTranslationSettings.receiveEnabled())
                && target.equals(outgoing ? AiTranslationSettings.sendLanguage() : AiTranslationSettings.receiveLanguage());
    }

    /** Only call on the UI thread. Worker predicates use the last frame's volatile visibility. */
    static boolean visible(View view, boolean focused) {
        return visible(view, focused, new Rect());
    }

    static boolean visible(View view, boolean focused, Rect bounds) {
        bounds.setEmpty();
        return view != null && view.isAttachedToWindow() && view.isShown()
                && (!focused || view.hasFocus()) && view.getGlobalVisibleRect(bounds);
    }

    static TranslationDispatcher.Cancelable speechTest(AiTranslationSettings.Profile profile, Callback callback) {
        return REQUESTS.submit("speech-test:" + profile.fingerprint(), true, () -> true,
                LiveSpeechClient.TIMEOUT_MILLIS, remaining -> {
                    byte[] sample = android.util.Base64.decode(BuildConfig.SPEECH_SAMPLE, android.util.Base64.DEFAULT);
                    String text = LiveSpeechClient.transcribe(profile, sample, (int) remaining);
                    if (text.isEmpty()) throw new LiveSpeechClient.EmptyTranscript();
                    return text;
                }, callback::completed);
    }

    static TranslationDispatcher.Cancelable translateTest(AiTranslationSettings.Profile profile,
            String text, String target, Callback callback) {
        AtomicBoolean active = new AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicReference<TranslationDispatcher.Cancelable> pending =
                new java.util.concurrent.atomic.AtomicReference<>();
        Runnable start = () -> {
            if (!active.get()) return;
            TranslationDispatcher.Cancelable submitted = request(profile,
                    contentKey(0, profile, target, text), target, true, active::get, callback, true);
            pending.set(submitted);
            if (!active.get()) submitted.cancel();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) start.run(); else MAIN.post(start);
        return () -> {
            active.set(false);
            Runnable cancel = () -> {
                TranslationDispatcher.Cancelable submitted = pending.getAndSet(null);
                if (submitted != null) submitted.cancel();
            };
            if (Looper.myLooper() == Looper.getMainLooper()) cancel.run(); else MAIN.post(cancel);
        };
    }

    private static String requestConfiguration(AiTranslationSettings.Profile profile, String target) {
        return (profile == null ? "unconfigured" : profile.fingerprint()) + '\0'
                + AiTranslationSettings.requestOptions().fingerprint() + '\0' + target;
    }

    static TranslationHistory.ContentKey contentKey(long room, AiTranslationSettings.Profile profile,
            String target, String original) {
        return new TranslationHistory.ContentKey(room, requestConfiguration(profile, target), original);
    }

    static TranslationDispatcher.Cancelable request(AiTranslationSettings.Profile profile,
            TranslationHistory.ContentKey key, String target, boolean outgoing,
            java.util.function.BooleanSupplier valid, Callback callback, boolean isolated) {
        AiTranslationSettings.RequestOptions options = AiTranslationSettings.requestOptions();
        long runtime = epoch;
        long history = HISTORY.generation();
        java.util.function.BooleanSupplier current = () -> runtime == epoch && valid.getAsBoolean();
        TranslationDispatcher.Callback delivered = new TranslationDispatcher.Callback() {
            @Override public void completed(String value, Throwable error) {
                if (runtime != epoch || history != HISTORY.generation() || !valid.getAsBoolean()) return;
                // A fresh manual translation may have replaced this content while an
                // older shared request was running, including an outgoing subscriber.
                String accepted = error == null && !isolated && key.room > 0 ? HISTORY.find(key) : null;
                callback.completed(accepted == null ? value : accepted, accepted == null ? error : null);
                trimHistory();
            }
            @Override public void progressed(String value) {
                if (runtime == epoch && history == HISTORY.generation() && valid.getAsBoolean()) callback.progressed(value);
            }
        };
        if (!isolated && key.room > 0 && current.getAsBoolean()) {
            String cached = HISTORY.find(key);
            if (cached != null) {
                delivered.completed(cached, null);
                return () -> { };
            }
        }
        TranslationDispatcher.ProgressWork work = (remainingMillis, progress) -> {
            try {
                return AiTranslationClient.translate(profile, key.original, target, options, remainingMillis, progress::accept);
            } catch (AiTranslationClient.TranslationException failure) {
                AiTranslationSettings.Profile active = AiTranslationSettings.active(outgoing);
                // Apply throttling even if the row was recycled and its callback was cancelled.
                if (failure.status == 429 && failure.retryable && active != null && profile != null
                        && active.fingerprint().equals(profile.fingerprint())
                        && options.fingerprint().equals(AiTranslationSettings.requestOptions().fingerprint())) {
                    REQUESTS.pauseIncoming(Math.max(1000, failure.retryAfterMillis));
                }
                throw failure;
            }
        };
        return isolated || key.room <= 0
                ? WORK.requestIsolated(outgoing, current, options.timeoutMillis(), work, delivered)
                : WORK.request(key, outgoing, current, options.timeoutMillis(), work, delivered);
    }

    private static void trimHistory() {
        if (!HISTORY.needsTrim() || trimmingHistory) return;
        trimmingHistory = true;
        MAIN.post(() -> {
            trimmingHistory = false;
            HISTORY.trimBatch();
            trimHistory();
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
        if (message == null || original == null
                || pin != null && (!pin.current() || pin.view() != text || pin.message() != message)) {
            unbindIncoming(text);
            return;
        }
        WeakReference<Incoming> saved = ROWS.get(text);
        Incoming previous = saved == null ? null : saved.get();
        if (previous != null) {
            if (previous.message.get() == message && previous.ownComment == ownComment && previous.original.equals(original)
                    && (previous.pin == null) == (pin == null)
                    && previous.current() && previous.displayEntry != null
                    && (previous.displayed == null || previous.showingTranslation(text))) {
                // The registry resolves implicit and explicit room IDs before promoting a local
                // message. Detaching first would consume an animation that is still in progress.
                TranslationHistory.Entry resolved = HISTORY.entry(message, currentRoomId,
                        previous.displayConfiguration, original);
                if (previous.displayEntry.sharesWith(resolved)) {
                    // A partial native refresh can reset touch handling without replacing
                    // the decorated text. Preserve the fold state and the new native delegate.
                    if (previous.translationAction != null) previous.translationAction.ensureInstalled();
                    return;
                }
            }
            previous.remove();
            ROWS.remove(text);
        }
        AiTranslationSettings.Profile profile = AiTranslationSettings.active(false);
        if (profile == null || !profile.ready()) return;
        CharSequence rendered = pin == null ? text.getText() : pin.origin();
        if (rendered == null) return;
        if (!matchesBody(rendered, original, pin)) return;
        LiveEmojiSpans emoji = LiveEmojiSpans.capture(rendered, text.getResources());
        if (!LiveTranslationPolicy.translatable(original)) return;
        Incoming row = new Incoming(text, message, original, rendered, profile, epoch, ownComment, emoji, currentRoomId, pin);
        ROWS.put(text, new WeakReference<>(row));
        row.observe();
    }

    private static boolean matchesBody(CharSequence rendered, String original, LivePinnedComment pin) {
        return pin == null ? rendered.toString().contains(original) : pin.matches(rendered, original);
    }

    /** Called by the LIVE composer lifecycle hook; one toolbar per native input. */
    static void attachComposer(EditText input) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> attachComposer(input)); return; }
        if (input == null) return;
        LiveComposer existing = composer(input);
        if (existing != null && !existing.removed) return;
        View root = input.getRootView();
        if (!(root instanceof FrameLayout)) return;
        LiveComposer composer = new LiveComposer(input, (FrameLayout) root);
        COMPOSERS.put(input, new WeakReference<>(composer));
        composer.attach();
    }

    static LiveComposer composer(EditText input) {
        WeakReference<LiveComposer> saved = COMPOSERS.get(input);
        return saved == null ? null : saved.get();
    }

    static boolean hasAcceptedTranslation(TextView text) {
        WeakReference<Incoming> reference = ROWS.get(text);
        Incoming row = reference == null ? null : reference.get();
        return row != null && row.current() && row.displayEntry != null && row.displayEntry.acceptedText() != null;
    }

    /** User-selected native row, validated again at the moment its command is invoked. */
    static void translateComment(TextView text, Object message, String original, long room,
            LivePinnedComment pin, boolean forceRefresh) {
        if (Looper.myLooper() != Looper.getMainLooper() || text == null || message == null
                || !manualActionEnabled(forceRefresh)
                || room <= 0 || room != currentRoomId() || !visible(text, false)
                || !LiveTranslationPolicy.translatable(original)) return;
        WeakReference<Incoming> reference = ROWS.get(text);
        Incoming row = reference == null ? null : reference.get();
        // A delayed tap must never recreate a row after the host has unbound it.
        if (row == null || !row.current() || row.message.get() != message || !row.original.equals(original)
                || row.pin != pin || row.displayRoom > 0 && row.displayRoom != room
                || !LiveTranslationHooks.currentSelection(text, message, original)) return;
        row.beginManualTranslation(forceRefresh);
    }

    private static boolean manualActionEnabled(boolean refresh) {
        return refresh ? AiTranslationSettings.retranslationEnabled() : AiTranslationSettings.manualTranslationEnabled();
    }

    static long retryDelayMillis(int retry) { return Math.min(4000L, 500L << Math.min(3, Math.max(0, retry - 1))); }

    static long currentRoomId() { return ROOM_HISTORY.roomId(); }

    /** Confirmed host identity, independent of temporary Activity/Fragment ownership. */
    static void selectRoom(long next) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> selectRoom(next)); return; }
        if (next <= 0) { stopRuntime(); return; }
        if (currentRoomId() == next) return;
        if (ROOM_HISTORY.lastRoomId() != next) {
            LiveComposer.clearRoomState();
        }
        stopRuntime();
        if (ROOM_HISTORY.selectRoom(next, AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit())) HISTORY.clear();
    }

    static void onRoomActivityDestroyed(boolean finishing, boolean changingConfigurations) {
        if (LiveTranslationRoomHistory.isConfirmedExit(finishing, changingConfigurations)) {
            finishRoom(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit());
        } else {
            stopRuntime();
        }
    }

    static void finishRoom(boolean clearHistory) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> finishRoom(clearHistory)); return; }
        LiveComposer.clearRoomState();
        stopRuntime();
        ROOM_HISTORY.finishRoom();
        if (clearHistory) HISTORY.clear();
    }

    /** Release Views and unfinished work without discarding successful history. */
    static void stopRuntime() {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(LiveTranslation::stopRuntime); return; }
        epoch++;
        WORK.clear();
        for (Incoming row : rows()) row.remove();
        ROWS.clear();
        for (LiveComposer composer : composers()) composer.remove();
        COMPOSERS.clear();
        ROOM_HISTORY.clearActiveRoom();
        trimHistory();
    }

    private static java.util.List<Incoming> rows() {
        java.util.List<Incoming> result = new ArrayList<>();
        for (WeakReference<Incoming> reference : ROWS.values()) {
            Incoming row = reference.get();
            if (row != null) result.add(row);
        }
        return result;
    }

    private static java.util.List<LiveComposer> composers() {
        java.util.List<LiveComposer> result = new ArrayList<>();
        for (WeakReference<LiveComposer> reference : COMPOSERS.values()) {
            LiveComposer composer = reference.get();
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
        final boolean automatic;
        final String displayConfiguration;
        final long displayRoom;
        TranslationHistory.Entry displayEntry;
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
        String failureValue;
        String failurePreview;
        boolean manual;
        boolean forceRefresh;
        boolean notifyUnchanged;
        int retries;
        Runnable retryTask;
        Throwable retryError;
        long retryTicket;
        int displayedSize;
        int displayedActions = -1;
        boolean manualIconDisplayed;
        boolean manualActionEnabled = AiTranslationSettings.manualTranslationEnabled();
        boolean retryActionEnabled = AiTranslationSettings.manualRetryEnabled();
        boolean refreshActionEnabled = AiTranslationSettings.retranslationEnabled();
        boolean copyActionEnabled = AiTranslationSettings.copyTranslationEnabled();
        TranslationAction translationAction;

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
            this.automatic = AiTranslationSettings.receiveEnabled()
                    && (!ownComment || AiTranslationSettings.translateOwnCommentsEnabled())
                    && !LiveTranslationLanguagePolicy.isExcluded(original, AiTranslationSettings.excludedReceiveLanguages());
            this.displayConfiguration = requestConfiguration(profile, target);
            this.displayRoom = currentRoomId;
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
            if (removed || generation != epoch || displayAttached && !displayEntry.valid() || message.get() == null || text == null
                    || !manual && automatic && ownComment && !AiTranslationSettings.translateOwnCommentsEnabled()) return false;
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

        boolean render(TextView text, CharSequence value) {
            CharSequence previous = displayed;
            displayed = value;
            if (pin == null) {
                text.setText(value, TextView.BufferType.SPANNABLE);
                return true;
            }
            if (pin.render(value)) return true;
            // A failed setter can leave either the old display or the attempted one
            // in the native origin. Cleanup must recognize whichever we still own.
            if (!showingTranslation(text)) displayed = previous;
            remove();
            return false;
        }

        @Override public boolean onPreDraw() {
            if (!current()) { remove(); return true; }
            TextView text = view.get();
            if (displayed != null) {
                if (pin != null) pin.afterLayout(text, displayed);
                else ensureDisplayEndVisible(text);
            }
            boolean wasVisible = visible;
            visible = LiveTranslation.visible(text, false, visibleBounds);
            if (visible && translationAction != null) translationAction.positionBubble(text);
            if (visible && !displayAttached && (manual || automatic || !wasVisible)) {
                Object model = message.get();
                if (model == null) { remove(); return true; }
                // An invisible row can outlive its evicted history record. Rejoin the
                // registry before attaching so another View cannot animate a separate
                // record for this same message; also observe IDs assigned while hidden.
                displayEntry = manual || automatic
                        ? HISTORY.entry(model, displayRoom, displayConfiguration, original)
                        : HISTORY.manualEntry(model, displayRoom, displayConfiguration, original);
                if (displayEntry == null) {
                    showTranslate();
                    return true;
                }
                displayEntry.attach(this);
                displayAttached = true;
                String accepted = displayEntry.acceptedText();
                if (accepted != null) {
                    if (manual && !attempted && original.equals(accepted)) forceRefresh = true;
                    if (!forceRefresh) {
                        if (manual) displayEntry.markManual();
                        attempted = true;
                        waiting = false;
                    }
                    if (original.equals(accepted)) clearDisplay();
                    else if (forceRefresh) {
                        translatedValue = accepted;
                        showAccepted();
                    }
                    else showTranslation(accepted);
                }
            }
            if (visible && displayAttached && !attempted && configured(profile, target, false, manual)) {
                if (!manual) {
                    if (shareTerminalFailure()) return true;
                    if (joinScheduledRetry()) return true;
                    inheritRetryBudget();
                }
                attempted = true;
                waiting = true;
                previewValue = shownValue = "";
                showWaiting(text);
                if (removed || !displayAttached || displayEntry == null) return true;
                final long ticket = ++requestRevision;
                TranslationDispatcher.Cancelable submitted = request(profile, displayEntry.contentKey(), target, false,
                        () -> visible && !removed && requestRevision == ticket && configured(profile, target, false, manual)
                                && (manual || !ownComment || AiTranslationSettings.translateOwnCommentsEnabled()),
                        new Callback() {
                            @Override public void progressed(String value) { queueProgress(ticket, value); }
                            @Override public void completed(String value, Throwable error) {
                                if (Looper.myLooper() == Looper.getMainLooper()) complete(ticket, value, error);
                                else MAIN.post(() -> complete(ticket, value, error));
                            }
                        }, forceRefresh);
                if (waiting && requestRevision == ticket && !removed) pending = submitted;
                else submitted.cancel();
            } else if (!visible) {
                suspend();
            } else if (displayed == null && !waiting) {
                showTranslate();
            }
            return true;
        }

        private void beginManualTranslation(boolean force) {
            if (!current() || !LiveTranslation.visible(view.get(), false)
                    || waiting && (!force || forceRefresh)) return;
            view.get().performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (displayEntry != null && original.equals(displayEntry.acceptedText())) force = true;
            if (force) {
                for (Incoming row : matchingRows()) {
                    row.cancelWork();
                    row.forceRefresh = false;
                    row.attempted = true;
                    if (!row.current()) { row.remove(); continue; }
                    String accepted = row.displayEntry.acceptedText();
                    if (accepted == null) accepted = HISTORY.find(row.displayEntry.contentKey());
                    if (accepted != null) {
                        row.displayEntry.accept(accepted, SystemClock.uptimeMillis(), false, false, 0, "");
                        row.translatedValue = row.displayEntry.acceptedText();
                        if (row.original.equals(row.translatedValue)) row.clearDisplay(); else row.showAccepted();
                    } else row.clearDisplay();
                }
            }
            cancelRetry();
            manual = true;
            forceRefresh = force;
            retries = 0;
            if (force && displayEntry != null && displayEntry.acceptedText() != null) {
                translatedValue = displayEntry.acceptedText();
                if (original.equals(translatedValue)) clearDisplay(); else showAccepted();
            }
            attempted = false;
            onPreDraw();
        }

        void showWaiting(TextView text) {
            if (forceRefresh && original.equals(displayEntry.acceptedText())) showTranslate();
            if (manual && translationAction != null && translationAction.busy(true)) return;
            if (forceRefresh && displayEntry != null && displayEntry.acceptedText() != null) return;
            show(label(text.getContext(), "翻译中…", "Translating…"), 0xffd0d0d0);
        }

        void cancelRetry() {
            Runnable scheduled = retryTask;
            retryTask = null;
            retryError = null;
            if (scheduled == null) return;
            for (Incoming row : rows()) if (row.retryTask == scheduled) return;
            MAIN.removeCallbacks(scheduled);
        }

        void cancelScheduledRetry() {
            if (retryTask == null) return;
            Throwable failure = retryError;
            cancelRetry();
            TextView text = view.get();
            if (text != null && current() && displayAttached) {
                showFailure(incomingFailure(text.getContext(), failure), requestRevision);
            }
        }

        void cancelWork() {
            requestRevision++;
            notifyUnchanged = false;
            if (translationAction != null) translationAction.busy(false);
            cancelRetry();
            TranslationDispatcher.Cancelable submitted = pending;
            pending = null;
            waiting = false;
            synchronized (this) { queuedProgress = null; }
            synchronized (FRAMES) { FRAMES.remove(this); }
            if (submitted != null) submitted.cancel();
        }

        boolean scheduleRetry(Throwable error, long ticket) {
            if (manual || !AiTranslationSettings.autoRetryEnabled() || retries >= AiTranslationSettings.autoRetryCount()
                    || !RetryPolicy.retryable(error) || !configured(profile, target, false)) return false;
            retries++;
            Incoming sibling = scheduledRetry();
            if (sibling != null) {
                joinScheduledRetry(sibling, ticket, error);
                return true;
            }
            long delay = Math.max(retryDelayMillis(retries), error instanceof AiTranslationClient.TranslationException
                    ? ((AiTranslationClient.TranslationException) error).retryAfterMillis : 0);
            show(label(view.get().getContext(), "自动重试中…", "Retrying automatically…"), 0xffd0d0d0);
            retryError = error;
            retryTicket = ticket;
            retryTask = new Runnable() {
                @Override public void run() {
                    ArrayList<Incoming> eligible = new ArrayList<>();
                    for (Incoming row : rows()) {
                        if (row.retryTask != this) continue;
                        Throwable failure = row.retryError;
                        row.retryTask = null;
                        row.retryError = null;
                        if (row.removed || row.retryTicket != row.requestRevision) continue;
                        if (!row.current()) { row.remove(); continue; }
                        if (!LiveTranslation.visible(row.view.get(), false)) { row.suspend(); continue; }
                        if (!configured(row.profile, row.target, false)) { row.remove(); continue; }
                        if (!AiTranslationSettings.autoRetryEnabled() || row.retries > AiTranslationSettings.autoRetryCount()) {
                            row.showFailure(incomingFailure(row.view.get().getContext(), failure), row.requestRevision);
                            continue;
                        }
                        eligible.add(row);
                    }
                    // Start all subscribers in this UI turn. A fast failure cannot split
                    // duplicate Views into separate HTTP attempts between their timers.
                    for (Incoming row : eligible) {
                        row.attempted = false;
                        row.onPreDraw();
                    }
                }
            };
            MAIN.postDelayed(retryTask, delay);
            return true;
        }

        Incoming scheduledRetry() {
            TranslationHistory.ContentKey key = displayEntry == null ? null : displayEntry.contentKey();
            if (key == null) return null;
            for (Incoming row : rows()) {
                if (row != this && row.retryTask != null && row.displayEntry != null
                        && key.equals(row.displayEntry.contentKey())) return row;
            }
            return null;
        }

        boolean shareTerminalFailure() {
            if (displayEntry == null) return false;
            for (Incoming row : rows()) {
                if (row == this || row.manual || row.waiting || row.retryTask != null || !row.retryable
                        || row.failureValue == null || !displayEntry.sharesWith(row.displayEntry) || !row.current()) continue;
                retries = Math.max(retries, row.retries);
                attempted = true;
                waiting = false;
                shownValue = row.shownValue;
                showFailure(row.failureValue, requestRevision, row.failurePreview);
                return true;
            }
            return false;
        }

        boolean joinScheduledRetry() {
            Incoming sibling = scheduledRetry();
            if (sibling == null) return false;
            joinScheduledRetry(sibling, requestRevision, sibling.retryError);
            return true;
        }

        void inheritRetryBudget() {
            TranslationHistory.ContentKey key = displayEntry == null ? null : displayEntry.contentKey();
            if (key == null) return;
            for (Incoming row : rows()) {
                if (row != this && !row.manual && row.waiting && row.displayEntry != null
                        && key.equals(row.displayEntry.contentKey())) retries = Math.max(retries, row.retries);
            }
        }

        void joinScheduledRetry(Incoming sibling, long ticket, Throwable error) {
            retryTask = sibling.retryTask;
            retryTicket = ticket;
            retryError = error;
            retries = Math.max(retries, sibling.retries);
            attempted = true;
            waiting = false;
            TextView text = view.get();
            if (text != null) show(label(text.getContext(), "自动重试中…", "Retrying automatically…"), 0xffd0d0d0);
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
            // A retranslation preview belongs to this request only. Keep the previous
            // accepted text intact until the entire replacement has been validated.
            if (!forceRefresh && !previewValue.isEmpty()) displayEntry.progress(previewValue);
        }

        void complete(long ticket, String value, Throwable error) {
            if (requestRevision != ticket || removed) return;
            pending = null;
            if (!current() || !configured(profile, target, false, manual)) { remove(); return; }
            TextView text = view.get();
            if (!LiveTranslation.visible(text, false)) { suspend(); return; }
            takeProgress();
            waiting = false;
            if (translationAction != null) translationAction.busy(false);
            if (manual && error == null) displayEntry.markManual();
            if (forceRefresh) {
                forceRefresh = false;
                if (error != null && displayEntry.acceptedText() != null) {
                    translatedValue = displayEntry.acceptedText();
                    if (original.equals(translatedValue)) clearDisplay(); else showAccepted();
                    toast(text.getContext(), incomingFailure(text.getContext(), error));
                    return;
                }
                if (error == null && replaceTranslation(value)) {
                    return;
                }
            }
            // A sibling's retry can succeed before an older failure callback reaches this
            // View. The message's accepted result wins over that obsolete failure.
            if (error != null && displayEntry.acceptedText() != null) {
                value = displayEntry.acceptedText();
                error = null;
            }
            if (error != null) {
                if (scheduleRetry(error, ticket)) return;
                if (animated && !afterComplete && !shownValue.isEmpty()) {
                    showFailure(label(text.getContext(), "译文未完成", "Incomplete translation"), ticket, shownValue);
                } else showFailure(incomingFailure(text.getContext(), error), ticket);
            } else if (original.equals(value)) {
                displayEntry.accept(value, SystemClock.uptimeMillis(), false, false, 0, "");
                clearDisplay();
                if (manual) showOriginalFeedback();
                for (Incoming sibling : siblings()) {
                    sibling.waiting = false;
                    sibling.clearDisplay();
                }
            } else {
                showTranslation(value);
            }
        }

        boolean replaceTranslation(String value) {
            if (value == null || value.trim().isEmpty()) return false;
            ArrayList<Incoming> affected = matchingRows();
            if (affected.isEmpty()) return false;
            boolean unchanged = value.equals(displayEntry.acceptedText());
            long now = SystemClock.uptimeMillis();
            if (!displayEntry.replace(value)) displayEntry.accept(value, now, false, false, 0, "");
            if (animated && !original.equals(value)) {
                displayEntry.reveal(now, AiTranslationSettings.revealByCharacter(),
                        AiTranslationSettings.revealDurationMillis(), shownValue);
            }
            for (Incoming row : affected) {
                row.cancelWork();
                row.forceRefresh = false;
                row.attempted = true;
                if (!row.current()) { row.remove(); continue; }
                // A matching pending message may still have a transient entry. Joining the
                // replacement here prevents its older response from retaining another result.
                row.displayEntry.accept(value, now, false, false, 0, "");
                row.translatedValue = row.displayEntry.acceptedText();
                if (row.original.equals(row.translatedValue)) {
                    row.clearDisplay();
                    if (row == this) row.showOriginalFeedback();
                } else {
                    row.notifyUnchanged = row == this && unchanged;
                    row.presentAccepted(now);
                }
            }
            return true;
        }

        void showOriginalFeedback() {
            showTranslate();
            TextView text = view.get();
            if (text != null && translationAction != null) {
                translationAction.showBubble(TranslationIcon.Translate.class,
                        label(text.getContext(), "译文与原文相同", "Same as the original"));
            }
        }

        ArrayList<Incoming> matchingRows() {
            ArrayList<Incoming> affected = new ArrayList<>();
            TranslationHistory.ContentKey key = displayEntry == null ? null : displayEntry.contentKey();
            if (key == null) return affected;
            for (Incoming row : rows()) {
                if (row.displayAttached && row.displayEntry != null
                        && key.equals(row.displayEntry.contentKey())) {
                    // Invalidate every predicate before cancellation frees a dispatcher slot.
                    row.requestRevision++;
                    affected.add(row);
                }
            }
            return affected;
        }

        void drawFrame(long now) {
            if (!current() || !configured(profile, target, false, true)) { remove(); return; }
            if (!LiveTranslation.visible(view.get(), false)) { suspend(); return; }
            takeProgress();
            if (!animated) {
                if (translatedValue != null) showAccepted();
                return;
            }
            if (waiting && !afterComplete && !previewValue.isEmpty()) {
                showPreview(forceRefresh ? previewValue : displayEntry.display(now));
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
            // Leave the pending icon or old line in place until the first complete glyph.
            if (value.isEmpty() && revealing && displayed != null && !retryable) return;
            shownValue = value;
            TextView text = view.get();
            if (text == null) return;
            translatedColor = TranslationAppearance.resolveColor(AiTranslationSettings.translationColor());
            if (value.isEmpty()) show(label(text.getContext(), "翻译中…", "Translating…"), 0xffd0d0d0);
            else show(value, translatedColor);
        }

        void showTranslation(String value) {
            long now = SystemClock.uptimeMillis();
            displayEntry.accept(value, now, animated, AiTranslationSettings.revealByCharacter(),
                    AiTranslationSettings.revealDurationMillis(), shownValue);
            translatedValue = displayEntry.acceptedText();
            if (translatedValue == null) return;
            presentAccepted(now);
            if (removed || !displayAttached || displayEntry == null) return;
            // A retry can finish after another View of this message has already shown a
            // failure. All still-visible siblings reuse the same accepted text and clock.
            for (Incoming sibling : siblings()) {
                sibling.translatedValue = translatedValue;
                sibling.waiting = false;
                sibling.revealing = true; // drawFrame also publishes an already-consumed final value.
                frame(sibling);
            }
        }

        private void presentAccepted(long now) {
            if (!displayEntry.animating()) {
                showAccepted();
                return;
            }
            revealing = true;
            showPreview(displayEntry.display(now));
            frame(this);
        }

        private java.util.List<Incoming> siblings() {
            java.util.List<Incoming> siblings = new ArrayList<>();
            if (displayEntry == null) return siblings;
            for (Incoming row : rows()) {
                if (row != this && row.displayAttached && row.current()
                        && displayEntry.sharesWith(row.displayEntry)) siblings.add(row);
            }
            return siblings;
        }

        private void translationDisplayed() {
            (pin == null ? FeatureStatus.CHAT : FeatureStatus.PIN).verified();
        }

        void showAccepted() {
            revealing = false;
            displayEntry.finish();
            shownValue = translatedValue;
            translatedColor = TranslationAppearance.resolveColor(AiTranslationSettings.translationColor());
            show(translatedValue, translatedColor, true);
            if (notifyUnchanged) {
                notifyUnchanged = false;
                TextView text = view.get();
                if (text != null && translationAction != null) {
                    translationAction.showBubble(TranslationIcon.Retranslate.class,
                            label(text.getContext(), "译文与上次相同", "Same as the last translation"));
                }
            }
        }

        void refreshAppearance() {
            if (!current()) { remove(); return; }
            boolean manualChanged = manualActionEnabled != AiTranslationSettings.manualTranslationEnabled();
            boolean retryChanged = retryActionEnabled != AiTranslationSettings.manualRetryEnabled();
            boolean resultActionsChanged = refreshActionEnabled != AiTranslationSettings.retranslationEnabled()
                    || copyActionEnabled != AiTranslationSettings.copyTranslationEnabled();
            manualActionEnabled = AiTranslationSettings.manualTranslationEnabled();
            retryActionEnabled = AiTranslationSettings.manualRetryEnabled();
            refreshActionEnabled = AiTranslationSettings.retranslationEnabled();
            copyActionEnabled = AiTranslationSettings.copyTranslationEnabled();
            if (retryChanged && retryable) showFailure(failureValue, requestRevision, failurePreview);
            if (manualChanged && !retryable) {
                if (manualIconDisplayed) {
                    if (waiting) {
                        restoreAction();
                        showWaiting(view.get());
                    } else {
                        clearDisplay();
                        showTranslate();
                    }
                } else if (displayed == null && !waiting) showTranslate();
            }
            if (!current()) return;
            boolean enabled = AiTranslationSettings.animatedTranslationEnabled();
            boolean changed = animated != enabled;
            boolean modeChanged = afterComplete != AiTranslationSettings.revealAfterComplete();
            animated = enabled;
            afterComplete = AiTranslationSettings.revealAfterComplete();
            if (forceRefresh && displayEntry != null && displayEntry.acceptedText() != null) {
                if (enabled && !afterComplete && !previewValue.isEmpty()) {
                    showPreview(previewValue);
                    return;
                }
                translatedValue = displayEntry.acceptedText();
                if (original.equals(translatedValue)) clearDisplay(); else showAccepted();
                shownValue = "";
                if (translationAction != null) translationAction.busy(true);
                if (enabled && !afterComplete && waiting) frame(this);
                return;
            }
            if ((changed && !enabled) || (modeChanged && afterComplete && waiting)) {
                if (translatedValue != null) showAccepted();
                else if (waiting) {
                    shownValue = "";
                    TextView text = view.get();
                    showWaiting(text);
                }
            } else if ((changed || modeChanged) && waiting && enabled && !afterComplete) {
                frame(this);
            }
            if ((translatedValue == null && !(waiting && !shownValue.isEmpty())) || !current()) return;
            int color = TranslationAppearance.resolveColor(AiTranslationSettings.translationColor());
            if (!resultActionsChanged && color == translatedColor
                    && displayedSize == AiTranslationSettings.translationTextSizePercent()) return;
            translatedColor = color;
            if (revealing || waiting) showPreview(shownValue);
            else if (translatedValue != null) showAccepted();
        }

        void show(String value, int color) {
            show(value, color, false);
        }

        void showTranslate() {
            TextView text = view.get();
            if (text == null || displayed != null || removed || !AiTranslationSettings.manualTranslationEnabled()) return;
            TranslationIcon icon = new TranslationIcon.Translate(text.getCurrentTextColor(),
                    label(text.getContext(), "翻译这条评论", "Translate this comment"));
            if (pin != null && pin.showAction(text, icon)) {
                displayed = pin.origin();
            } else {
                SpannableStringBuilder result = new SpannableStringBuilder(rendered);
                icon.appendTo(result);
                if (!render(text, result)) return;
            }
            installAction(text, icon, () -> requestManual(false));
            manualIconDisplayed = true;
        }

        void ensureDisplayEndVisible(TextView text) {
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

        void expandForTranslation(TextView text) {
            if (originalMaxLines != -1 || pin != null) return;
            int current = text.getMaxLines();
            if (current <= 0 || current >= Integer.MAX_VALUE - 3) return;
            originalMaxLines = current;
            appliedMaxLines = current + 3;
            text.setMaxLines(appliedMaxLines);
        }

        void requestManual(boolean force) {
            if (!current() || waiting || revealing) return;
            translateComment(view.get(), message.get(), original,
                    displayRoom > 0 ? displayRoom : currentRoomId(), pin, force);
        }

        void show(String value, int color, boolean complete) {
            TextView text = view.get();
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
                activates.add(() -> requestManual(true));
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
                translationAction = TranslationAction.attach(text, pin, targets.toArray(), activates.toArray(new Runnable[0]));
            }
        }

        void copyTranslation(String value) {
            TextView text = view.get();
            if (translationAction == null || !AiTranslationSettings.copyTranslationEnabled() || (waiting && !forceRefresh)
                    || revealing || retryable || !displayAttached || !current()
                    || !value.equals(translatedValue) || !value.equals(displayEntry.acceptedText())
                    || !configured(profile, target, false, true) || !LiveTranslation.visible(text, false)
                    || !LiveTranslationHooks.currentSelection(text, message.get(), original)) return;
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
            translationAction.showBubble(TranslationCopyIcon.class, copied
                    ? label(context, "已复制译文", "Translation copied")
                    : label(context, "复制失败", "Couldn’t copy translation"));
        }

        void showFailure(String value, long ticket) {
            showFailure(value, ticket, null);
        }

        void showFailure(String value, long ticket, String preview) {
            TextView text = view.get();
            if (text == null) return;
            String retry = label(text.getContext(), "重试", "Retry");
            boolean canRetry = AiTranslationSettings.manualRetryEnabled();
            String heading = value + (canRetry ? " · " + retry : "");
            show(preview == null ? heading : heading + "\n" + preview, 0xffffd180);
            if (removed || displayed == null) return;
            retryable = true;
            failureValue = value;
            failurePreview = preview;
            if (!canRetry) return;
            SpannableStringBuilder result = new SpannableStringBuilder(displayed);
            ClickableSpan action = new ClickableSpan() {
                @Override public void onClick(View widget) {
                    if (!AiTranslationSettings.manualRetryEnabled() || !retryable || waiting
                            || !(displayed instanceof Spanned) || ((Spanned) displayed).getSpanStart(this) < 0
                            || requestRevision != ticket || !current()
                            || !configured(profile, target, false, manual) || !LiveTranslation.visible(text, false)) return;
                    retryable = false;
                    beginManualTranslation(false);
                }
            };
            int retryEnd = rendered.length() + 1 + heading.length();
            result.setSpan(action, retryEnd - retry.length(), retryEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (!render(text, result)) return;
            installAction(text, action, () -> action.onClick(text));
        }

        void installAction(TextView text, Object target, Runnable action) {
            if (translationAction != null) translationAction.restore();
            translationAction = TranslationAction.attach(text, pin, new Object[]{target}, new Runnable[]{action});
        }

        void restoreAction() {
            manualIconDisplayed = false;
            displayedActions = -1;
            retryable = false;
            failureValue = null;
            failurePreview = null;
            if (translationAction == null) return;
            translationAction.restore();
            translationAction = null;
        }

        void clearDisplay() {
            TextView text = view.get();
            restoreAction();
            if (text != null && displayed != null) {
                int restored = LiveTranslationPolicy.restoreMaxLines(text.getMaxLines(), appliedMaxLines, originalMaxLines);
                if (restored != text.getMaxLines()) text.setMaxLines(restored);
                if (pin != null) pin.clear(rendered, showingTranslation(text));
                else if (showingTranslation(text)) text.setText(rendered);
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
            if (translationAction != null) translationAction.cancelGesture();
            cancelWork();
            if (displayEntry != null) displayEntry.detach(this);
            displayEntry = null;
            displayAttached = false;
            // History owns accepted text after detach. A hidden row must rejoin it before
            // showing anything again, including after its old record has been evicted.
            attempted = manual;
            waiting = false;
            forceRefresh = false;
            clearDisplay();
            trimHistory();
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

    static String label(Context context, String chinese, String english) {
        return "zh".equals(context.getResources().getConfiguration().getLocales().get(0).getLanguage()) ? chinese : english;
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
    static void toast(Context context, String text) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show(); }

    private static String incomingFailure(Context context, Throwable error) {
        return failureMessage(context, error, false);
    }

    static String failureMessage(Context context, Throwable error, boolean draft) {
        if (error instanceof SocketTimeoutException) return draft
                ? label(context, "翻译超时，原文已保留", "Translation timed out; your draft is unchanged")
                : label(context, "翻译超时", "Translation timed out");
        if (!draft && error instanceof java.util.concurrent.RejectedExecutionException) {
            return label(context, "翻译繁忙", "Translation busy");
        }
        if (error instanceof AiTranslationClient.TranslationException) {
            AiTranslationClient.TranslationException failure = (AiTranslationClient.TranslationException) error;
            int status = failure.status;
            if (failure.hint == AiTranslationClient.ServiceHint.QUOTA || status == 402)
                return label(context, "翻译服务额度不足", "Translation quota exhausted");
            if (failure.hint == AiTranslationClient.ServiceHint.MODEL || status == 404)
                return label(context, "翻译接口或模型不可用", "Translation endpoint or model unavailable");
            if (failure.hint == AiTranslationClient.ServiceHint.KEY || status == 401 || status == 403) return draft
                    ? label(context, "请检查 AI 密钥和访问权限", "Check the AI key and access permissions")
                    : label(context, "翻译服务授权失败", "Translation authorization failed");
            if (failure.hint == AiTranslationClient.ServiceHint.RATE_LIMIT || status == 429) return draft
                    ? label(context, "AI 服务请求过多，请稍后重试", "AI service rate limit; try again later")
                    : label(context, "翻译服务限流", "Translation rate limited");
        }
        return draft ? label(context, "翻译失败，原文已保留", "Translation failed; your draft is unchanged")
                : label(context, "翻译失败", "Translation failed");
    }
}
