package com.ssrtvb.tiktoklivetranslate.comment;

import android.content.Context;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.core.LiveTranslationHooks;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.settings.TranslationAppearance;
import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage;
import com.ssrtvb.tiktoklivetranslate.translation.AiTranslationClient;
import com.ssrtvb.tiktoklivetranslate.translation.LiveTranslationLanguagePolicy;
import com.ssrtvb.tiktoklivetranslate.translation.RetryPolicy;
import com.ssrtvb.tiktoklivetranslate.translation.TranslationDispatcher;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import static com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation.*;

/** State of one host binding. Shared translations and reveal clocks belong to TranslationHistory. */
final class LiveCommentRow implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    final WeakReference<TextView> view;
    final LivePinnedComment pin;
    volatile boolean removed;
    private final LiveCommentRenderer renderer;
    private final WeakReference<Object> message;
    private final String original;
    private final AiTranslationSettings.Profile profile;
    private final String target;
    private final long generation;
    private final boolean ownComment;
    private final String scope;
    private final boolean languageAllowed;
    private boolean automatic;
    private final String displayConfiguration;
    private final long displayRoom;
    private TranslationHistory.Entry displayEntry;
    private boolean displayAttached;
    private String translatedValue;
    private String previewValue = "";
    private String shownValue = "";
    private String queuedProgress;
    private long queuedTicket;
    private boolean revealing;
    private volatile boolean animated;
    private volatile boolean afterComplete;
    private int translatedColor;
    private WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);
    private final Rect visibleBounds = new Rect();
    private TranslationDispatcher.Cancelable pending;
    private volatile boolean visible;
    private volatile long requestRevision;
    private boolean attempted;
    private boolean waiting;
    private boolean manual;
    private boolean forceRefresh;
    private boolean notifyUnchanged;
    private int retries;
    private Runnable retryTask;
    private Throwable retryError;
    private long retryTicket;
    private boolean manualActionEnabled = AiTranslationSettings.manualTranslationEnabled();
    private boolean retryActionEnabled = AiTranslationSettings.manualRetryEnabled();
    private boolean refreshActionEnabled = AiTranslationSettings.retranslationEnabled();
    private boolean copyActionEnabled = AiTranslationSettings.copyTranslationEnabled();

    LiveCommentRow(TextView view, Object message, String original, CharSequence rendered,
            AiTranslationSettings.Profile profile, boolean ownComment, long currentRoomId, LivePinnedComment pin) {
        this.view = new WeakReference<>(view);
        this.message = new WeakReference<>(message);
        this.pin = pin;
        this.original = original;
        this.renderer = new LiveCommentRenderer(this, rendered, LiveEmojiSpans.capture(rendered, view.getResources()));
        this.profile = profile;
        this.target = AiTranslationSettings.receiveLanguage();
        this.generation = epoch;
        this.ownComment = ownComment;
        this.scope = AiTranslationSettings.commentScope();
        this.languageAllowed = AiTranslationSettings.receiveEnabled() && !"manual".equals(scope)
                && !LiveTranslationLanguagePolicy.isExcluded(original, AiTranslationSettings.excludedReceiveLanguages());
        this.displayConfiguration = requestConfiguration(profile, target);
        this.displayRoom = currentRoomId;
        this.animated = AiTranslationSettings.animatedTranslationEnabled();
        this.afterComplete = AiTranslationSettings.revealAfterComplete();
    }

    private boolean automaticAllowed(Object model) {
        if (!languageAllowed || model == null || !scope.equals(AiTranslationSettings.commentScope())
                || !AiTranslationSettings.receiveEnabled()) return false;
        boolean includeOwn = AiTranslationSettings.translateOwnCommentsEnabled();
        long owner = "host".equals(scope) ? LiveTranslationHooks.currentRoomOwnerId(displayRoom) : -1;
        long account = "me".equals(scope) || !includeOwn ? LiveCommentIdentity.currentUserId(model) : -1;
        boolean own = !includeOwn && (ownComment || LiveCommentIdentity.isOwn(model, account));
        return CommentScopePolicy.allows(scope, model, owner, account, own, includeOwn);
    }

    boolean rebind(TextView text, Object model, String body, boolean own, long room, LivePinnedComment nextPin) {
        if (message.get() != model || ownComment != own || !original.equals(body) || (pin == null) != (nextPin == null)
                || displayRoom > 0 && displayRoom != room || !current() || displayEntry == null
                || !manual && automatic != automaticAllowed(model)
                || renderer.displayed != null && !renderer.showingTranslation(text)) {
            return false;
        }
        // Resolve late room IDs before detaching so a native refresh keeps the reveal clock.
        TranslationHistory.Entry resolved = HISTORY.entry(model, room, displayConfiguration, original);
        if (!displayEntry.sharesWith(resolved)) return false;
        if (renderer.action != null) renderer.action.ensureInstalled();
        return true;
    }

    boolean hasAcceptedTranslation() {
        return current() && displayEntry != null && displayEntry.acceptedText() != null;
    }

    void translateSelection(TextView text, Object model, String body, long room, LivePinnedComment selectedPin,
            boolean force) {
        if (!current() || message.get() != model || !original.equals(body) || pin != selectedPin
                || displayRoom > 0 && displayRoom != room || !LiveTranslationHooks.currentSelection(text, model, body)) return;
        beginManualTranslation(force);
    }

    private static String incomingFailure(Context context, Throwable error) {
        return failureMessage(context, error, false);
    }

    void observe() {
        TextView text = view.get();
        if (text == null) return;
        text.addOnAttachStateChangeListener(this);
        watch(text);
        onPreDraw();
    }

    private void watch(View text) {
        unwatch();
        ViewTreeObserver current = text.getViewTreeObserver();
        if (current.isAlive()) {
            current.addOnPreDrawListener(this);
            observer = new WeakReference<>(current);
        }
    }

    private void unwatch() {
        ViewTreeObserver previous = observer.get();
        if (previous != null && previous.isAlive()) previous.removeOnPreDrawListener(this);
        observer.clear();
    }

    private boolean current() {
        TextView text = view.get();
        if (removed || generation != epoch || displayAttached && !displayEntry.valid() || message.get() == null || text == null
                || !manual && automatic && ownComment && !AiTranslationSettings.translateOwnCommentsEnabled()) return false;
        return renderer.ownsText(text);
    }

    @Override public boolean onPreDraw() {
        if (!current()) { remove(); return true; }
        TextView text = view.get();
        renderer.afterLayout(text);
        boolean wasVisible = visible;
        visible = LiveTranslation.visible(text, false, visibleBounds);
        if (visible && renderer.action != null) renderer.action.positionBubble(text);
        if (visible && !displayAttached && (manual || !wasVisible)) {
            Object model = message.get();
            if (model == null) { remove(); return true; }
            // Resolve identity before looking at shared history, including after a hidden row returns.
            if (!manual) automatic = automaticAllowed(model);
            // An invisible row can outlive its evicted history record. Rejoin the
            // registry before attaching so another View cannot animate a separate
            // record for this same message; also observe IDs assigned while hidden.
            displayEntry = manual || automatic
                    ? HISTORY.entry(model, displayRoom, displayConfiguration, original)
                    : HISTORY.manualEntry(model, displayRoom, displayConfiguration, original);
            if (displayEntry == null) {
                renderer.showTranslate();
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
        if (visible && displayAttached && !attempted && (manual || automatic) && configured(profile, target, false, manual)) {
            if (!manual) {
                // A delayed retry can outlive a change of account, author or room owner.
                if (wasVisible && !automaticAllowed(message.get())) { suspend(); return true; }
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
            ApiUsage.Delivery delivery = ApiUsage.delivery(ApiUsage.Source.COMMENT);
            boolean cached = !forceRefresh && HISTORY.find(displayEntry.contentKey()) != null;
            TranslationDispatcher.Cancelable submitted = request(profile, displayEntry.contentKey(), target, false,
                    () -> visible && !removed && requestRevision == ticket && configured(profile, target, false, manual)
                            && (manual || scope.equals(AiTranslationSettings.commentScope())
                            && (!ownComment || AiTranslationSettings.translateOwnCommentsEnabled())),
                    new Callback() {
                        @Override public void progressed(String value) { queueProgress(ticket, value); }
                        @Override public void completed(String value, Throwable error) {
                            if (Looper.myLooper() == Looper.getMainLooper()) complete(ticket, value, error, delivery, cached);
                            else MAIN.post(() -> complete(ticket, value, error, delivery, cached));
                        }
                    }, forceRefresh);
            if (waiting && requestRevision == ticket && !removed) pending = submitted;
            else submitted.cancel();
        } else if (!visible) {
            suspend();
        } else if (renderer.displayed == null && !waiting) {
            renderer.showTranslate();
        }
        return true;
    }

    private void beginManualTranslation(boolean force) {
        if (!current() || !LiveTranslation.visible(view.get(), false)
                || waiting && (!force || forceRefresh)) return;
        view.get().performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        if (displayEntry != null && original.equals(displayEntry.acceptedText())) force = true;
        if (force) {
            for (LiveCommentRow row : matchingRows()) {
                row.cancelWork();
                row.forceRefresh = false;
                row.attempted = true;
                if (!row.current()) { row.remove(); continue; }
                String accepted = row.displayEntry.acceptedText();
                if (accepted == null) accepted = HISTORY.find(row.displayEntry.contentKey());
                if (accepted != null) {
                    row.displayEntry.accept(accepted, SystemClock.uptimeMillis(), false, false, 0, "");
                    row.restoreAccepted();
                } else row.clearDisplay();
            }
        }
        cancelRetry();
        manual = true;
        forceRefresh = force;
        retries = 0;
        if (force && displayEntry != null && displayEntry.acceptedText() != null) {
            restoreAccepted();
        }
        attempted = false;
        onPreDraw();
    }

    private void restoreAccepted() {
        translatedValue = displayEntry.acceptedText();
        if (original.equals(translatedValue)) clearDisplay();
        else showAccepted();
    }

    private void showWaiting(TextView text) {
        if (forceRefresh && original.equals(displayEntry.acceptedText())) renderer.showTranslate();
        if (manual && renderer.action != null && renderer.action.busy(true)) return;
        if (forceRefresh && displayEntry != null && displayEntry.acceptedText() != null) return;
        renderer.show(label(text.getContext(), "翻译中…", "Translating…"), 0xffd0d0d0);
    }

    private void cancelRetry() {
        Runnable scheduled = retryTask;
        retryTask = null;
        retryError = null;
        if (scheduled == null) return;
        for (LiveCommentRow row : LiveCommentRows.snapshot()) if (row.retryTask == scheduled) return;
        MAIN.removeCallbacks(scheduled);
    }

    private void cancelScheduledRetry() {
        if (retryTask == null) return;
        Throwable failure = retryError;
        cancelRetry();
        TextView text = view.get();
        if (text != null && current() && displayAttached) {
            renderer.showFailure(incomingFailure(text.getContext(), failure), requestRevision);
        }
    }

    private void cancelWork() {
        requestRevision++;
        notifyUnchanged = false;
        if (renderer.action != null) renderer.action.busy(false);
        cancelRetry();
        TranslationDispatcher.Cancelable submitted = pending;
        pending = null;
        waiting = false;
        synchronized (this) { queuedProgress = null; }
        LiveCommentRows.cancelFrame(this);
        if (submitted != null) submitted.cancel();
    }

    private boolean scheduleRetry(Throwable error, long ticket) {
        if (manual || !AiTranslationSettings.autoRetryEnabled() || retries >= AiTranslationSettings.autoRetryCount()
                || !RetryPolicy.retryable(error) || !configured(profile, target, false)) return false;
        retries++;
        LiveCommentRow sibling = scheduledRetry();
        if (sibling != null) {
            joinScheduledRetry(sibling, ticket, error);
            return true;
        }
        long delay = Math.max(retryDelayMillis(retries), error instanceof AiTranslationClient.TranslationException
                ? ((AiTranslationClient.TranslationException) error).retryAfterMillis : 0);
        renderer.show(label(view.get().getContext(), "自动重试中…", "Retrying automatically…"), 0xffd0d0d0);
        retryError = error;
        retryTicket = ticket;
        retryTask = new Runnable() {
            @Override public void run() {
                ArrayList<LiveCommentRow> eligible = new ArrayList<>();
                for (LiveCommentRow row : LiveCommentRows.snapshot()) {
                    if (row.retryTask != this) continue;
                    Throwable failure = row.retryError;
                    row.retryTask = null;
                    row.retryError = null;
                    if (row.removed || row.retryTicket != row.requestRevision) continue;
                    if (!row.current()) { row.remove(); continue; }
                    if (!LiveTranslation.visible(row.view.get(), false)) { row.suspend(); continue; }
                    if (!configured(row.profile, row.target, false)) { row.remove(); continue; }
                    if (!AiTranslationSettings.autoRetryEnabled() || row.retries > AiTranslationSettings.autoRetryCount()) {
                        row.renderer.showFailure(incomingFailure(row.view.get().getContext(), failure), row.requestRevision);
                        continue;
                    }
                    eligible.add(row);
                }
                // Start all subscribers in this UI turn. A fast failure cannot split
                // duplicate Views into separate HTTP attempts between their timers.
                for (LiveCommentRow row : eligible) {
                    row.attempted = false;
                    row.onPreDraw();
                }
            }
        };
        MAIN.postDelayed(retryTask, delay);
        return true;
    }

    private LiveCommentRow scheduledRetry() {
        TranslationHistory.ContentKey key = displayEntry == null ? null : displayEntry.contentKey();
        if (key == null) return null;
        for (LiveCommentRow row : LiveCommentRows.snapshot()) {
            if (row != this && row.retryTask != null && row.displayEntry != null
                    && key.equals(row.displayEntry.contentKey())) return row;
        }
        return null;
    }

    private boolean shareTerminalFailure() {
        if (displayEntry == null) return false;
        for (LiveCommentRow row : LiveCommentRows.snapshot()) {
            if (row == this || row.manual || row.waiting || row.retryTask != null || !row.renderer.retryable
                    || row.renderer.failureValue == null || !displayEntry.sharesWith(row.displayEntry) || !row.current()) continue;
            retries = Math.max(retries, row.retries);
            attempted = true;
            waiting = false;
            shownValue = row.shownValue;
            renderer.showFailure(row.renderer.failureValue, requestRevision, row.renderer.failurePreview);
            return true;
        }
        return false;
    }

    private boolean joinScheduledRetry() {
        LiveCommentRow sibling = scheduledRetry();
        if (sibling == null) return false;
        joinScheduledRetry(sibling, requestRevision, sibling.retryError);
        return true;
    }

    private void inheritRetryBudget() {
        TranslationHistory.ContentKey key = displayEntry == null ? null : displayEntry.contentKey();
        if (key == null) return;
        for (LiveCommentRow row : LiveCommentRows.snapshot()) {
            if (row != this && !row.manual && row.waiting && row.displayEntry != null
                    && key.equals(row.displayEntry.contentKey())) retries = Math.max(retries, row.retries);
        }
    }

    private void joinScheduledRetry(LiveCommentRow sibling, long ticket, Throwable error) {
        retryTask = sibling.retryTask;
        retryTicket = ticket;
        retryError = error;
        retries = Math.max(retries, sibling.retries);
        attempted = true;
        waiting = false;
        TextView text = view.get();
        if (text != null) renderer.show(label(text.getContext(), "自动重试中…", "Retrying automatically…"), 0xffd0d0d0);
    }

    private void queueProgress(long ticket, String value) {
        synchronized (this) {
            if (removed || requestRevision != ticket) return;
            queuedProgress = value;
            queuedTicket = ticket;
        }
        if (animated && !afterComplete) LiveCommentRows.frame(this);
    }

    private void takeProgress() {
        synchronized (this) {
            if (queuedProgress != null && queuedTicket == requestRevision) previewValue = queuedProgress;
            queuedProgress = null;
        }
        // A retranslation preview belongs to this request only. Keep the previous
        // accepted text intact until the entire replacement has been validated.
        if (!forceRefresh && !previewValue.isEmpty()) displayEntry.progress(previewValue);
    }

    private void complete(long ticket, String value, Throwable error, ApiUsage.Delivery delivery, boolean cached) {
        if (requestRevision != ticket || removed) return;
        pending = null;
        if (!current() || !configured(profile, target, false, manual)) { remove(); return; }
        if (!manual && !automaticAllowed(message.get())) { suspend(); return; }
        TextView text = view.get();
        if (!LiveTranslation.visible(text, false)) { suspend(); return; }
        takeProgress();
        waiting = false;
        if (renderer.action != null) renderer.action.busy(false);
        if (manual && error == null) displayEntry.markManual();
        if (forceRefresh) {
            forceRefresh = false;
            if (error != null && displayEntry.acceptedText() != null) {
                restoreAccepted();
                toast(text.getContext(), incomingFailure(text.getContext(), error));
                return;
            }
            if (error == null && replaceTranslation(value)) {
                delivery.accept(false);
                return;
            }
        }
        // A row and its pinned copy may share an entry. Count the first accepted result only.
        if (error == null && value != null && displayEntry.acceptedText() == null) delivery.accept(cached);
        // A sibling's retry can succeed before an older failure callback reaches this
        // View. The message's accepted result wins over that obsolete failure.
        if (error != null && displayEntry.acceptedText() != null) {
            value = displayEntry.acceptedText();
            error = null;
        }
        if (error != null) {
            if (scheduleRetry(error, ticket)) return;
            if (animated && !afterComplete && !shownValue.isEmpty()) {
                renderer.showFailure(label(text.getContext(), "译文未完成", "Incomplete translation"), ticket, shownValue);
            } else renderer.showFailure(incomingFailure(text.getContext(), error), ticket);
        } else if (original.equals(value)) {
            displayEntry.accept(value, SystemClock.uptimeMillis(), false, false, 0, "");
            clearDisplay();
            if (manual) showOriginalFeedback();
            for (LiveCommentRow sibling : siblings()) {
                sibling.waiting = false;
                sibling.clearDisplay();
            }
        } else {
            showTranslation(value);
        }
    }

    private boolean replaceTranslation(String value) {
        if (value == null || value.trim().isEmpty()) return false;
        ArrayList<LiveCommentRow> affected = matchingRows();
        if (affected.isEmpty()) return false;
        boolean unchanged = value.equals(displayEntry.acceptedText());
        long now = SystemClock.uptimeMillis();
        if (!displayEntry.replace(value)) displayEntry.accept(value, now, false, false, 0, "");
        if (animated && !original.equals(value)) {
            displayEntry.reveal(now, AiTranslationSettings.revealByCharacter(),
                    AiTranslationSettings.revealDurationMillis(), shownValue);
        }
        for (LiveCommentRow row : affected) {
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

    private void showOriginalFeedback() {
        renderer.showTranslate();
        TextView text = view.get();
        if (text != null && renderer.action != null) {
            renderer.action.showBubble(TranslationIcon.Translate.class,
                    label(text.getContext(), "译文与原文相同", "Same as the original"));
        }
    }

    private ArrayList<LiveCommentRow> matchingRows() {
        ArrayList<LiveCommentRow> affected = new ArrayList<>();
        TranslationHistory.ContentKey key = displayEntry == null ? null : displayEntry.contentKey();
        if (key == null) return affected;
        for (LiveCommentRow row : LiveCommentRows.snapshot()) {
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
                LiveCommentRows.frame(this);
            }
        }
    }

    private void showPreview(String value) {
        // Leave the pending icon or old line in place until the first complete glyph.
        if (value.isEmpty() && revealing && renderer.displayed != null && !renderer.retryable) return;
        shownValue = value;
        TextView text = view.get();
        if (text == null) return;
        translatedColor = TranslationAppearance.resolveColor(AiTranslationSettings.translationColor());
        if (value.isEmpty()) renderer.show(label(text.getContext(), "翻译中…", "Translating…"), 0xffd0d0d0);
        else renderer.show(value, translatedColor);
    }

    private void showTranslation(String value) {
        long now = SystemClock.uptimeMillis();
        displayEntry.accept(value, now, animated, AiTranslationSettings.revealByCharacter(),
                AiTranslationSettings.revealDurationMillis(), shownValue);
        translatedValue = displayEntry.acceptedText();
        if (translatedValue == null) return;
        presentAccepted(now);
        if (removed || !displayAttached || displayEntry == null) return;
        // A retry can finish after another View of this message has already shown a
        // failure. All still-visible siblings reuse the same accepted text and clock.
        for (LiveCommentRow sibling : siblings()) {
            sibling.translatedValue = translatedValue;
            sibling.waiting = false;
            sibling.revealing = true; // drawFrame also publishes an already-consumed final value.
            LiveCommentRows.frame(sibling);
        }
    }

    private void presentAccepted(long now) {
        if (!displayEntry.animating()) {
            showAccepted();
            return;
        }
        revealing = true;
        showPreview(displayEntry.display(now));
        LiveCommentRows.frame(this);
    }

    private List<LiveCommentRow> siblings() {
        List<LiveCommentRow> siblings = new ArrayList<>();
        if (displayEntry == null) return siblings;
        for (LiveCommentRow row : LiveCommentRows.snapshot()) {
            if (row != this && row.displayAttached && row.current()
                    && displayEntry.sharesWith(row.displayEntry)) siblings.add(row);
        }
        return siblings;
    }

    private void showAccepted() {
        revealing = false;
        displayEntry.finish();
        shownValue = translatedValue;
        translatedColor = TranslationAppearance.resolveColor(AiTranslationSettings.translationColor());
        renderer.show(translatedValue, translatedColor, true);
        if (notifyUnchanged) {
            notifyUnchanged = false;
            TextView text = view.get();
            if (text != null && renderer.action != null) {
                renderer.action.showBubble(TranslationIcon.Retranslate.class,
                        label(text.getContext(), "译文与上次相同", "Same as the last translation"));
            }
        }
    }

    void refreshAppearance() {
        if (!AiTranslationSettings.autoRetryEnabled() || retries > AiTranslationSettings.autoRetryCount()) {
            cancelScheduledRetry();
        }
        if (!current()) { remove(); return; }
        boolean manualChanged = manualActionEnabled != AiTranslationSettings.manualTranslationEnabled();
        boolean retryChanged = retryActionEnabled != AiTranslationSettings.manualRetryEnabled();
        boolean resultActionsChanged = refreshActionEnabled != AiTranslationSettings.retranslationEnabled()
                || copyActionEnabled != AiTranslationSettings.copyTranslationEnabled();
        manualActionEnabled = AiTranslationSettings.manualTranslationEnabled();
        retryActionEnabled = AiTranslationSettings.manualRetryEnabled();
        refreshActionEnabled = AiTranslationSettings.retranslationEnabled();
        copyActionEnabled = AiTranslationSettings.copyTranslationEnabled();
        if (retryChanged && renderer.retryable) renderer.showFailure(renderer.failureValue, requestRevision, renderer.failurePreview);
        if (manualChanged && !renderer.retryable) {
            if (renderer.manualIconDisplayed) {
                if (waiting) {
                    renderer.restoreAction();
                    showWaiting(view.get());
                } else {
                    clearDisplay();
                    renderer.showTranslate();
                }
            } else if (renderer.displayed == null && !waiting) renderer.showTranslate();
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
            restoreAccepted();
            shownValue = "";
            if (renderer.action != null) renderer.action.busy(true);
            if (enabled && !afterComplete && waiting) LiveCommentRows.frame(this);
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
            LiveCommentRows.frame(this);
        }
        if ((translatedValue == null && !(waiting && !shownValue.isEmpty())) || !current()) return;
        int color = TranslationAppearance.resolveColor(AiTranslationSettings.translationColor());
        if (!resultActionsChanged && color == translatedColor
                && renderer.displayedSize == AiTranslationSettings.translationTextSizePercent()) return;
        translatedColor = color;
        if (revealing || waiting) showPreview(shownValue);
        else if (translatedValue != null) showAccepted();
    }

    void requestManual(boolean force) {
        if (!current() || waiting || revealing) return;
        translateComment(view.get(), message.get(), original,
                displayRoom > 0 ? displayRoom : currentRoomId(), pin, force);
    }

    boolean canCopy(TextView text, String value) {
        return copyAllowed() && current() && value.equals(translatedValue)
                && value.equals(displayEntry.acceptedText()) && configured(profile, target, false, true)
                && LiveTranslation.visible(text, false)
                && LiveTranslationHooks.currentSelection(text, message.get(), original);
    }

    private boolean copyAllowed() {
        return AiTranslationSettings.copyTranslationEnabled() && (!waiting || forceRefresh)
                && !revealing && !renderer.retryable && displayAttached;
    }

    void retry(TextView text, long ticket) {
        if (waiting || requestRevision != ticket || !current() || !configured(profile, target, false, manual)
                || !LiveTranslation.visible(text, false)) return;
        renderer.retryable = false;
        beginManualTranslation(false);
    }

    private void clearDisplay() {
        renderer.clear();
        translatedValue = null;
        previewValue = shownValue = "";
        revealing = false;
    }

    private void suspend() {
        visible = false;
        if (renderer.action != null) renderer.action.cancelGesture();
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
