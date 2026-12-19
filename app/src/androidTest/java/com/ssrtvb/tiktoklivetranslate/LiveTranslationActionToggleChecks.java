package com.ssrtvb.tiktoklivetranslate;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.PointF;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Spanned;
import android.view.MotionEvent;

import java.util.concurrent.TimeUnit;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation.*;

/** Feature switches change the available actions without discarding translations. */
final class LiveTranslationActionToggleChecks {
    private static final long WAIT_MS = 8000;
    private final LiveTranslationInstrumentation fixture;
    private final LiveTranslationTestActivity activity;
    private final MockAiServer server;
    // A native holder owns its current message; the production row intentionally does not.
    private Message boundMessage;

    LiveTranslationActionToggleChecks(LiveTranslationInstrumentation fixture) {
        this.fixture = fixture;
        activity = fixture.activity;
        server = fixture.server;
    }

    void incomingManualSwitchKeepsRunningAndAutomaticTranslations() throws Exception {
        withSwitches(() -> {
            String source = "Translate only when asked.";
            String translated = "只翻译选中的评论。";
            Message model = new Message(source);
            Response response = server.expect(source, translated, true);
            fixture.ui(() -> {
                AiTranslationSettings.setReceiveEnabled(false);
                bind(model);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                icons(TranslationIcon.Translate.class);
                PointF point = fixture.commentPosition(activity.comment.length() - 1);
                long now = SystemClock.uptimeMillis();
                int ticks = activity.commentHaptics;
                check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, point), "manual icon starts a gesture");
                AiTranslationSettings.setManualTranslationEnabled(false);
                fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, point);
                icons();
                equal("Alice: " + source, activity.comment.getText().toString(), "disabled manual entry leaves native text");
                LiveTranslation.translateComment(activity.comment, model, source, 1L, null, false);
                equal(ticks, activity.commentHaptics, "a disabled or stale manual action gives no haptic tick");
            });
            fixture.dispatcherBarrier();
            equal(0, response.requests.get(), "disabling the manual action rejects its pending gesture and later activation");
            fixture.ui(() -> AiTranslationSettings.setManualTranslationEnabled(true));
            fixture.await("manual icon returns on the same bound comment", () -> has(TranslationIcon.Translate.class));
            fixture.waitForIdleSync();
            fixture.ui(() -> fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "enabled manual icon translates"));
            check(response.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "the enabled action reaches the provider");
            try {
                fixture.ui(() -> {
                    AiTranslationSettings.setManualTranslationEnabled(false);
                    AiTranslationSettings.setRetranslationEnabled(false);
                    AiTranslationSettings.setCopyTranslationEnabled(false);
                });
            } finally {
                response.release.countDown();
            }
            fixture.await("already running manual translation completes with actions disabled",
                    () -> translated.equals(fixture.incomingBody(source)));
            fixture.ui(() -> {
                icons();
                check(LiveTranslation.hasAcceptedTranslation(activity.comment), "manual success remains accepted");
            });
            equal(1, response.requests.get(), "action switches never restart a pending manual request");

            String automaticSource = "Automatic translation remains available.";
            String automaticResult = "自动翻译仍然可用。";
            Response automatic = server.expect(automaticSource, automaticResult, true);
            fixture.ui(() -> {
                AiTranslationSettings.setReceiveEnabled(true);
                bind(new Message(automaticSource));
            });
            check(automatic.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "automatic translation starts with manual action off");
            // Exercise the delayed response with only the simulated holder owning its model.
            System.gc();
            try {
                fixture.ui(() -> {
                    AiTranslationSettings.setManualTranslationEnabled(true);
                    AiTranslationSettings.setManualTranslationEnabled(false);
                });
            } finally {
                automatic.release.countDown();
            }
            fixture.await("automatic translation survives manual entry changes",
                    () -> automaticResult.equals(fixture.incomingBody(automaticSource)));
            fixture.ui(this::icons);
            equal(1, automatic.requests.get(), "action changes preserve a pending automatic request");
        });
    }

    void incomingResultActionSwitchesPreserveHistory() throws Exception {
        new LiveTranslationIncomingChecks(fixture).withTestClipboard(() -> withSwitches(() -> {
            String source = "Keep the accepted result.";
            String translated = "保留已经完成的译文。\n第二行仍属于译文。\n第三行继续显示。\n第四行不能被裁掉。\n"
                    + "第五行保留换行。\n第六行仍然可见。\n第七行显示完整。\n第八行必须可见。";
            Message model = new Message(source);
            NativeMovementMethod nativeMovement = new NativeMovementMethod();
            Response response = server.expect(source, translated, false);
            fixture.ui(() -> {
                AiTranslationSettings.setManualTranslationEnabled(false);
                activity.comment.setMovementMethod(nativeMovement);
                bind(model);
            });
            fixture.await("initial automatic result is accepted", () -> translated.equals(fixture.incomingBody(source)));
            fixture.ui(() -> {
                icons(TranslationIcon.Retranslate.class, TranslationCopyIcon.class);
                AiTranslationSettings.setRetranslationEnabled(false);
                icons(TranslationCopyIcon.class);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "copy remains usable with retranslation off");
                assertClipboard(translated);
            });
            TranslationBubble copied = fixture.awaitCopyBubble();
            fixture.ui(() -> {
                AiTranslationSettings.setCopyTranslationEnabled(false);
                check(!copied.isAttachedToWindow(), "hiding the copy action removes its bubble");
                AiTranslationSettings.setRetranslationEnabled(true);
                icons(TranslationIcon.Retranslate.class);
                equal(translated, fixture.incomingBody(source), "changing the result actions keeps the accepted text");
                AiTranslationSettings.setRetranslationEnabled(false);
                icons();
                check(activity.comment.getMovementMethod() == nativeMovement, "turning off both result actions restores native touch handling");
                check(LiveTranslation.hasAcceptedTranslation(activity.comment), "hidden actions do not discard accepted history");
                AiTranslationSettings.setCopyTranslationEnabled(true);
                AiTranslationSettings.setRetranslationEnabled(true);
                icons(TranslationIcon.Retranslate.class, TranslationCopyIcon.class);
                AiTranslationSettings.setCopyTranslationEnabled(false);
                AiTranslationSettings.setRetranslationEnabled(false);
                LiveTranslation.unbindIncoming(activity.comment);
                equal(2, activity.comment.getMaxLines(), "cleanup restores the native limit before a plain-result rebind");
                bind(model.reconstructed());
                equal(translated, fixture.incomingBody(source), "rebinding reuses history with both actions hidden");
                icons();
                check(activity.comment.getMovementMethod() == nativeMovement, "cached plain translation preserves native movement");
            });
            fixture.await("a long cached translation remains fully visible with both result actions off", this::displayEndVisible);
            fixture.dispatcherBarrier();
            equal(1, response.requests.get(), "independent action switches and rebinding make no new translation request");
        }));
    }

    void incomingActionSwitchesRejectStaleGesturesAndKeepRefresh() throws Exception {
        new LiveTranslationIncomingChecks(fixture).withTestClipboard(() -> withSwitches(() -> {
            String source = "Refresh only when enabled.";
            String initialText = "之前的完整译文。";
            String freshText = "重新翻译后的完整结果。";
            Message model = new Message(source);
            server.expect(source, initialText, false);
            fixture.ui(() -> bind(model));
            fixture.await("the result actions are available", () -> initialText.equals(fixture.incomingBody(source)));
            Response refresh = server.expectRetry(source, freshText, true);
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                PointF point = fixture.commentPosition(offset(TranslationIcon.Retranslate.class));
                long now = SystemClock.uptimeMillis();
                int ticks = activity.commentHaptics;
                check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, point), "refresh starts a gesture");
                AiTranslationSettings.setRetranslationEnabled(false);
                fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, point);
                LiveTranslation.translateComment(activity.comment, model, source, 1L, null, true);
                equal(ticks, activity.commentHaptics, "disabled refresh rejects stale and direct activation");
                icons(TranslationCopyIcon.class);
            });
            fixture.dispatcherBarrier();
            equal(0, refresh.requests.get(), "disabled retranslation cannot bypass the history cache");
            fixture.ui(() -> AiTranslationSettings.setRetranslationEnabled(true));
            fixture.waitForIdleSync();
            fixture.ui(() -> fixture.dispatchCommentGesture(offset(TranslationIcon.Retranslate.class), true, "enabled refresh starts normally"));
            check(refresh.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "refresh reaches the provider");
            try {
                fixture.ui(() -> {
                    AiTranslationSettings.setRetranslationEnabled(false);
                    AiTranslationSettings.setCopyTranslationEnabled(false);
                    icons();
                    equal(initialText, fixture.incomingBody(source), "hiding actions preserves the old result during refresh");
                });
            } finally {
                refresh.release.countDown();
            }
            fixture.await("pending refresh completes even after its entry is disabled", () -> freshText.equals(fixture.incomingBody(source)));
            fixture.ui(() -> {
                icons();
                AiTranslationSettings.setCopyTranslationEnabled(true);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
                clipboard.setPrimaryClip(ClipData.newPlainText("Action switch test", "untouched clipboard"));
                PointF point = fixture.commentPosition(offset(TranslationCopyIcon.class));
                long now = SystemClock.uptimeMillis();
                int ticks = activity.commentHaptics;
                check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, point), "copy starts a gesture");
                AiTranslationSettings.setCopyTranslationEnabled(false);
                fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, point);
                assertClipboard("untouched clipboard");
                equal(ticks, activity.commentHaptics, "disabling a pressed copy action gives no success feedback");
                icons();
            });
            equal(1, refresh.requests.get(), "visibility switches do not restart the active refresh");
        }));
    }

    private void bind(Message model) {
        boundMessage = model;
        fixture.setIncomingText(model);
        LiveTranslation.bindIncoming(activity.comment, model, model.content, model.baseMessage.roomId);
        activity.comment.getViewTreeObserver().dispatchOnPreDraw();
        activity.comment.invalidate();
    }

    private boolean has(Class<?> type) {
        CharSequence text = activity.comment.getText();
        return text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), type).length == 1;
    }

    private int offset(Class<?> type) {
        Spanned text = (Spanned) activity.comment.getText();
        Object[] spans = text.getSpans(0, text.length(), type);
        equal(1, spans.length, "the requested action exists");
        return text.getSpanStart(spans[0]);
    }

    private void icons(Class<?>... expected) {
        CharSequence text = activity.comment.getText();
        check(text instanceof Spanned, "native styled text is retained");
        assertIcons((Spanned) text, expected);
    }

    private boolean displayEndVisible() {
        Layout layout = activity.comment.getLayout();
        int last = activity.comment.length() - 1;
        if (layout == null || last < 0) return false;
        int line = layout.getLineForOffset(last);
        if (line >= activity.comment.getMaxLines() || last >= layout.getLineEnd(line)) return false;
        int hidden = layout.getLineStart(line) + layout.getEllipsisStart(line);
        return last < hidden || last >= hidden + layout.getEllipsisCount(line);
    }

    private void assertClipboard(String expected) {
        ClipData clip = activity.getSystemService(ClipboardManager.class).getPrimaryClip();
        check(clip != null && clip.getItemCount() == 1, "clipboard contains exactly one text item");
        equal(expected, clip.getItemAt(0).getText().toString(), "copy switch controls clipboard changes");
    }

    private void withSwitches(CheckedRunnable test) throws Exception {
        boolean[] previous = fixture.uiValue(() -> new boolean[]{
                AiTranslationSettings.receiveEnabled(), AiTranslationSettings.animatedTranslationEnabled(),
                AiTranslationSettings.autoRetryEnabled(), AiTranslationSettings.manualTranslationEnabled(),
                AiTranslationSettings.manualRetryEnabled(), AiTranslationSettings.retranslationEnabled(),
                AiTranslationSettings.copyTranslationEnabled()});
        try {
            fixture.ui(() -> {
                AiTranslationSettings.setReceiveEnabled(true);
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                AiTranslationSettings.setAutoRetryEnabled(false);
                AiTranslationSettings.setManualTranslationEnabled(true);
                AiTranslationSettings.setManualRetryEnabled(true);
                AiTranslationSettings.setRetranslationEnabled(true);
                AiTranslationSettings.setCopyTranslationEnabled(true);
            });
            test.run();
        } finally {
            server.releaseAll();
            fixture.ui(() -> {
                LiveTranslation.finishRoom(true);
                boundMessage = null;
                AiTranslationSettings.setReceiveEnabled(previous[0]);
                AiTranslationSettings.setAnimatedTranslationEnabled(previous[1]);
                AiTranslationSettings.setAutoRetryEnabled(previous[2]);
                AiTranslationSettings.setManualTranslationEnabled(previous[3]);
                AiTranslationSettings.setManualRetryEnabled(previous[4]);
                AiTranslationSettings.setRetranslationEnabled(previous[5]);
                AiTranslationSettings.setCopyTranslationEnabled(previous[6]);
            });
        }
    }
}
