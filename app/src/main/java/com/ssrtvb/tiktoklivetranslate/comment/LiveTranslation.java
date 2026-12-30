package com.ssrtvb.tiktoklivetranslate.comment;

import android.app.Application;
import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import com.ssrtvb.tiktoklivetranslate.BuildConfig;
import com.ssrtvb.tiktoklivetranslate.caption.LiveAudioCaptions;
import com.ssrtvb.tiktoklivetranslate.caption.LiveSpeechClient;
import com.ssrtvb.tiktoklivetranslate.composer.LiveComposer;
import com.ssrtvb.tiktoklivetranslate.core.LiveTranslationHooks;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.translation.AiTranslationClient;
import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage;
import com.ssrtvb.tiktoklivetranslate.translation.TranslationDispatcher;
import com.ssrtvb.tiktoklivetranslate.translation.TranslationRequests;

import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Presentation-only LIVE translation. No comment model or send action is changed. */
public final class LiveTranslation {
    public interface Callback {
        void completed(String value, Throwable error);
        default void progressed(String value) { }
    }

    public static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final TranslationDispatcher REQUESTS = new TranslationDispatcher();
    public static final TranslationHistory HISTORY = new TranslationHistory(AiTranslationSettings.DEFAULT_DISPLAY_RECORD_LIMIT);
    private static final TranslationRequests WORK = new TranslationRequests(REQUESTS, MAIN::post);
    private static final LiveTranslationRoomHistory ROOM_HISTORY = new LiveTranslationRoomHistory();
    private static final LiveRoomRuntime ROOM = new LiveRoomRuntime(ROOM_HISTORY);
    private static String configuration = "";
    private static boolean initialized;
    private static boolean ownCommentsEnabled;
    public static volatile long epoch;
    private static boolean clearHistoryOnExit;
    private static boolean trimmingHistory;

    private LiveTranslation() { }

    public static void install(Application app, ClassLoader loader) {
        initialize(app);
        LiveTranslationHooks.install(app, loader);
        LiveAudioCaptions.install();
    }

    public static synchronized void initialize(Context context) {
        AiTranslationSettings.init(context);
        ApiUsage.init(context);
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
                + AiTranslationSettings.fallbackFingerprint(false) + ':'
                + AiTranslationSettings.receiveEnabled() + ':' + AiTranslationSettings.sendEnabled() + ':'
                + AiTranslationSettings.commentScope() + ':' + AiTranslationSettings.receiveLanguage() + ':'
                + AiTranslationSettings.excludedReceiveLanguages() + ':' + AiTranslationSettings.requestOptions().fingerprint();
    }

    private static void settingsChanged() {
        LiveAudioCaptions.settingsChanged();
        String next = configuration();
        boolean changed = !next.equals(configuration);
        boolean nextOwnComments = AiTranslationSettings.translateOwnCommentsEnabled();
        boolean ownChanged = ownCommentsEnabled != nextOwnComments;
        ownCommentsEnabled = nextOwnComments;
        // A concurrency-only edit must not discard successful work or invalidate the composer.
        if (changed) {
            configuration = next;
            invalidateRequestsAndRows();
            HISTORY.clear();
        }
        // Draft keys already include their target. Changing it only invalidates pending drafts.
        ROOM.refreshComposers(changed);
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
        LiveCommentRows.refreshAppearance();
    }

    static void invalidateRequestsAndRows() {
        epoch++;
        WORK.clear();
        LiveCommentRows.clear();
    }

    public static boolean configured(AiTranslationSettings.Profile profile, String target, boolean outgoing) {
        return configured(profile, target, outgoing, false);
    }

    static boolean configured(AiTranslationSettings.Profile profile, String target, boolean outgoing, boolean manual) {
        AiTranslationSettings.Profile active = AiTranslationSettings.active(outgoing);
        return profile != null && active != null && profile.fingerprint().equals(active.fingerprint())
                && (outgoing ? AiTranslationSettings.sendEnabled() : manual || AiTranslationSettings.receiveEnabled())
                && target.equals(outgoing ? AiTranslationSettings.sendLanguage() : AiTranslationSettings.receiveLanguage());
    }

    /** Only call on the UI thread. Worker predicates use the last frame's volatile visibility. */
    public static boolean visible(View view, boolean focused) {
        return visible(view, focused, new Rect());
    }

    public static boolean visible(View view, boolean focused, Rect bounds) {
        bounds.setEmpty();
        return view != null && view.isAttachedToWindow() && view.isShown()
                && (!focused || view.hasFocus()) && view.getGlobalVisibleRect(bounds);
    }

    public static TranslationDispatcher.Cancelable speechTest(AiTranslationSettings.Profile profile, Callback callback) {
        return REQUESTS.submit("speech-test:" + profile.fingerprint(), true, () -> true,
                LiveSpeechClient.TIMEOUT_MILLIS, remaining -> {
                    byte[] sample = android.util.Base64.decode(BuildConfig.SPEECH_SAMPLE, android.util.Base64.DEFAULT);
                    String text = LiveSpeechClient.transcribe(profile, sample, (int) remaining);
                    if (text.isEmpty()) throw new LiveSpeechClient.EmptyTranscript();
                    return text;
                }, callback::completed);
    }

    public static TranslationDispatcher.Cancelable translateTest(AiTranslationSettings.Profile profile,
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

    static String requestConfiguration(AiTranslationSettings.Profile profile, String target) {
        return (profile == null ? "unconfigured" : profile.fingerprint()) + '\0'
                + AiTranslationSettings.fallbackFingerprint(false) + '\0'
                + AiTranslationSettings.requestOptions().fingerprint() + '\0' + target;
    }

    public static TranslationHistory.ContentKey contentKey(long room, AiTranslationSettings.Profile profile,
            String target, String original) {
        return contentKey(room, profile, target, original, "");
    }

    public static TranslationHistory.ContentKey contentKey(long room, AiTranslationSettings.Profile profile,
            String target, String original, String instruction) {
        return new TranslationHistory.ContentKey(room, requestConfiguration(profile, target), original, instruction);
    }

    public static TranslationDispatcher.Cancelable request(AiTranslationSettings.Profile profile,
            TranslationHistory.ContentKey key, String target, boolean outgoing,
            java.util.function.BooleanSupplier valid, Callback callback, boolean isolated) {
        return request(profile, key, target, outgoing, valid, callback, isolated, "");
    }

    public static TranslationDispatcher.Cancelable request(AiTranslationSettings.Profile profile,
            TranslationHistory.ContentKey key, String target, boolean outgoing,
            java.util.function.BooleanSupplier valid, Callback callback, boolean isolated, String tone) {
        return request(profile, key, target, outgoing, valid, callback, isolated, tone,
                outgoing ? ApiUsage.Source.DRAFT : ApiUsage.Source.COMMENT);
    }

    public static TranslationDispatcher.Cancelable request(AiTranslationSettings.Profile profile,
            TranslationHistory.ContentKey key, String target, boolean outgoing,
            java.util.function.BooleanSupplier valid, Callback callback, boolean isolated, String tone,
            ApiUsage.Source source) {
        AiTranslationSettings.RequestOptions options = AiTranslationSettings.requestOptions();
        long runtime = epoch;
        long history = HISTORY.generation();
        java.util.function.BooleanSupplier current = () -> runtime == epoch && valid.getAsBoolean();
        boolean probe = outgoing && isolated && key.room == 0 && source == ApiUsage.Source.DRAFT;
        String cached = !isolated && key.room > 0 && current.getAsBoolean() ? HISTORY.find(key) : null;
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
        if (cached != null) {
            delivered.completed(cached, null);
            return () -> { };
        }
        TranslationDispatcher.ProgressWork work = (remainingMillis, progress) -> {
            try {
                if (probe) return AiTranslationClient.translate(profile, key.original, target, options, remainingMillis, progress::accept);
                return AiTranslationClient.translateLive(profile, key.original, target, options, remainingMillis,
                        progress::accept, tone, source);
            } catch (AiTranslationClient.TranslationException failure) {
                AiTranslationSettings.Profile active = AiTranslationSettings.active(outgoing);
                // Apply throttling even if the row was recycled and its callback was cancelled.
                if (!probe && failure.status == 429 && failure.retryable && active != null && profile != null
                        && AiTranslationSettings.fallback(false) == null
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

    static void trimHistory() {
        if (!HISTORY.needsTrim() || trimmingHistory) return;
        trimmingHistory = true;
        MAIN.post(() -> {
            trimmingHistory = false;
            HISTORY.trimBatch();
            trimHistory();
        });
    }

    /** Called after the host has rendered the original chat or pinned comment. */
    public static void bindIncoming(TextView text, Object message, String original) {
        bindIncoming(text, message, original, 0, null);
    }

    public static void bindIncoming(TextView text, Object message, String original, long currentRoomId) {
        bindIncoming(text, message, original, currentRoomId, null);
    }

    public static void bindIncoming(TextView text, Object message, String original, long currentRoomId, LivePinnedComment pin) {
        LiveCommentRows.bind(text, message, original, LiveCommentIdentity.isOwn(message), currentRoomId, pin);
    }

    public static void bindIncoming(TextView text, Object message, String original, boolean ownComment) {
        LiveCommentRows.bind(text, message, original, ownComment, 0, null);
    }

    public static void unbindIncoming(TextView text) {
        LiveCommentRows.unbind(text);
    }

    public static void attachComposer(EditText input) {
        ROOM.attachComposer(input);
    }

    public static LiveComposer composer(EditText input) {
        return ROOM.composer(input);
    }

    public static boolean hasAcceptedTranslation(TextView text) {
        return LiveCommentRows.hasAcceptedTranslation(text);
    }

    public static void translateComment(TextView text, Object message, String original, long room,
            LivePinnedComment pin, boolean forceRefresh) {
        LiveCommentRows.translate(text, message, original, room, pin, forceRefresh);
    }

    public static long retryDelayMillis(int retry) { return Math.min(4000L, 500L << Math.min(3, Math.max(0, retry - 1))); }

    public static long currentRoomId() { return ROOM_HISTORY.roomId(); }

    public static void selectRoom(long next) {
        ROOM.selectRoom(next);
    }

    public static void onRoomActivityDestroyed(boolean finishing, boolean changingConfigurations) {
        ROOM.onRoomActivityDestroyed(finishing, changingConfigurations);
    }

    public static void finishRoom(boolean clearHistory) {
        ROOM.finishRoom(clearHistory);
    }

    public static void stopRuntime() {
        ROOM.stopRuntime();
    }

    public static String label(Context context, String chinese, String english) {
        return "zh".equals(context.getResources().getConfiguration().getLocales().get(0).getLanguage()) ? chinese : english;
    }

    public static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
    public static void toast(Context context, String text) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show(); }

    public static String failureMessage(Context context, Throwable error, boolean draft) {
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
