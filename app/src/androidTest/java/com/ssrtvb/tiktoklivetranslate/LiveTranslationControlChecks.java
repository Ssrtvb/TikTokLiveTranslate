package com.ssrtvb.tiktoklivetranslate;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PointF;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ClickableSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation.*;

/** Incoming controls exercised through attached Android views and real loopback HTTP. */
final class LiveTranslationControlChecks {
    private static final long WAIT_MS = 8000;
    private static final String MOCK_ERROR = "{\"error\":{\"message\":\"controlled failure\"}}";
    private final LiveTranslationInstrumentation fixture;
    private final LiveTranslationTestActivity activity;
    private final MockAiServer server;

    LiveTranslationControlChecks(LiveTranslationInstrumentation fixture) {
        this.fixture = fixture;
        activity = fixture.activity;
        server = fixture.server;
    }

    void manualCommentTranslatesWithAutomaticDisabled() throws Exception {
        withControls(() -> {
            int ticks = fixture.uiValue(() -> activity.commentHaptics);
            String source = "Only this selected comment should translate with automatic translation off.";
            String translated = "关闭自动翻译后，仍可翻译用户选择的这一条评论。";
            Message model = new Message(source);
            Response response = server.expect(source, translated, false);
            fixture.ui(() -> {
                AiTranslationSettings.setReceiveEnabled(false);
                bind(model);
                LiveTranslation.unbindIncoming(activity.comment);
                manual(model, false);
                equal(ticks, activity.commentHaptics, "a stale manual command cannot reactivate an unbound row");
                equal("Alice: " + source, activity.comment.getText().toString(), "the unbound text stays native");
                bind(model);
                fixture.assertManualTranslationAvailable(source);
                check(!LiveTranslation.hasAcceptedTranslation(activity.comment), "untranslated row has no accepted result");
            });
            assertRequestsRemain(response, 0, firstRetryWindow(), "automatic-off does not start a request");
            fixture.ui(() -> manual(model, false));
            fixture.await("manual comment completes with automatic translation disabled",
                    () -> fixture.incomingBody(source).equals(translated));
            fixture.ui(() -> {
                fixture.assertIncomingPresentation(source, translated, 5);
                equal(ticks + 1, activity.commentHaptics, "manual translation gives one haptic tick");
                check(LiveTranslation.hasAcceptedTranslation(activity.comment), "manual success becomes accepted");
                check(!AiTranslationSettings.receiveEnabled(), "manual translation does not enable automatic translation");
            });
            equal(1, response.requests.get(), "single manual action makes one service request");
        });
    }

    void incomingSameTextBubblesFollowManualActions() throws Exception {
        withControls(() -> {
            String source = "LOL";
            String translated = "笑死了";
            Message model = new Message(source);
            Response first = server.expect(source, source, false);
            fixture.ui(() -> {
                AiTranslationSettings.setReceiveEnabled(false);
                AiTranslationSettings.setRetranslationEnabled(false);
                bind(model);
            });
            fixture.waitForIdleSync();
            int height = fixture.uiValue(activity.comment::getHeight);
            fixture.ui(() -> fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "translate abbreviation"));
            TranslationBubble original = fixture.awaitBubble(LiveTranslation.label(activity, "译文与原文相同", "Same as the original"));
            equal(1, first.requests.get(), "manual translation reaches the service");
            fixture.ui(() -> {
                equal(height, activity.comment.getHeight(), "feedback does not increase comment height");
                fixture.assertManualTranslationAvailable(source);
                int[] location = new int[2];
                activity.comment.getLocationOnScreen(location);
                PointF icon = fixture.commentPosition(activity.comment.length() - 1);
                icon.offset(location[0], location[1]);
                original.getLocationOnScreen(location);
                check(location[0] < icon.x && location[0] + original.getWidth() > icon.x
                        && location[1] + original.getHeight() < icon.y, "bubble points to the selected icon from above");
            });
            fixture.incomingScreenshot("same-original.png");
            fixture.await("bubble fades out automatically", () -> !original.isAttachedToWindow());
            Response second = server.expectRetry(source, translated, false);
            fixture.ui(() -> fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "tap again with retranslation disabled"));
            fixture.await("second tap bypasses the identical cache", () -> translated.equals(fixture.incomingBody(source)));
            equal(1, second.requests.get(), "second tap issues one fresh request");
            fixture.ui(() -> {
                check(fixture.bubble() == null, "different text needs no bubble");
                AiTranslationSettings.setRetranslationEnabled(true);
            });
            fixture.waitForIdleSync();
            server.expectRetry(source, translated, false);
            fixture.ui(() -> fixture.dispatchCommentGesture(activity.comment.length() - TranslationIcon.SUFFIX.length() - 1,
                    true, "refresh with animation off"));
            TranslationBubble previous = fixture.awaitBubble(LiveTranslation.label(activity, "译文与上次相同", "Same as the last translation"));
            int top = fixture.uiValue(previous::getTop);
            fixture.ui(() -> {
                int[] location = new int[2];
                activity.comment.getLocationOnScreen(location);
                float center = location[1] + fixture.commentPosition(activity.comment.length() - TranslationIcon.SUFFIX.length() - 1).y;
                previous.getLocationOnScreen(location);
                check(location[1] > center, "short retranslation places feedback below instead of covering the source");
                activity.comment.setTranslationY(fixture.dp(24));
            });
            fixture.await("feedback follows the moving row", () -> previous.getTop() == top + fixture.dp(24));
            fixture.incomingScreenshot("same-translation.png");
            fixture.ui(() -> {
                activity.comment.setTranslationY(0);
                LiveTranslation.unbindIncoming(activity.comment);
                check(!previous.isAttachedToWindow(), "recycling immediately removes the old bubble");
                bind(model);
                check(fixture.bubble() == null, "rebinding an accepted result is silent");
            });
        });
    }

    void incomingBubblesFollowHostTheme() throws Exception {
        withControlsAndClipboard(() -> {
            Message model = new Message("Nice song!");
            Response response = server.expect(model.content, "歌真好听！", false);
            for (boolean dark : new boolean[]{false, true}) {
                TextView row = fixture.uiValue(() -> {
                    Configuration screen = new Configuration();
                    screen.uiMode = dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
                    TextView view = new TextView(activity.createConfigurationContext(screen));
                    // Both themes use white comments over a dark video.
                    view.setTextColor(Color.WHITE);
                    view.setBackgroundColor(0xff34363c);
                    view.setTextSize(18);
                    view.setPadding(fixture.dp(12), fixture.dp(48), 0, fixture.dp(48));
                    activity.content.addView(view, new FrameLayout.LayoutParams(-1, -2));
                    fixture.setIncomingText(view, model);
                    LiveTranslation.bindIncoming(view, model, model.content, model.baseMessage.roomId);
                    return view;
                });
                try {
                    fixture.await("the themed row is ready", () -> hasCopyIcon(row.getText()) && !row.isLayoutRequested());
                    fixture.ui(() -> fixture.dispatchCommentGesture(row, row.length() - 1, true, "copy on themed screen"));
                    fixture.await("copy feedback is visible", () -> {
                        TranslationBubble bubble = (TranslationBubble) Reflect.get(row.getMovementMethod(), "bubble");
                        return bubble != null && bubble.isAttachedToWindow() && bubble.getAlpha() > .95f;
                    });
                    fixture.ui(() -> {
                        TranslationBubble bubble = (TranslationBubble) Reflect.get(row.getMovementMethod(), "bubble");
                        Bitmap pixels = Bitmap.createBitmap(bubble.getWidth(), bubble.getHeight(), Bitmap.Config.ARGB_8888);
                        bubble.draw(new Canvas(pixels));
                        int background = pixels.getPixel(fixture.dp(12), pixels.getHeight() / 2);
                        pixels.recycle();
                        check(Color.alpha(background) > 230 && (Color.red(background) < 100) == dark,
                                "bubble background follows the host even with identical white comments");
                        check((Color.red(bubble.getCurrentTextColor()) > 180) == dark, "text contrasts with the bubble");
                    });
                    fixture.incomingScreenshot(dark ? "copy-dark.png" : "copy-light.png");
                } finally {
                    fixture.ui(() -> {
                        LiveTranslation.unbindIncoming(row);
                        activity.content.removeView(row);
                    });
                }
            }
            equal(1, response.requests.get(), "changing screen theme reuses the accepted result");
        });
    }

    void incomingForceRefreshWaitsForFreshSuccess() throws Exception {
        withControlsAndClipboard(() -> {
            int ticks = fixture.uiValue(() -> activity.commentHaptics);
            String source = "Refresh this already translated comment using a fresh service result.";
            String originalResult = "第一份成功译文。";
            String refreshedResult = "重新请求后接受的新译文。";
            Message model = new Message(source);
            Response initial = server.expect(source, originalResult, false);
            fixture.ui(() -> bind(model));
            fixture.await("initial translation is accepted", () -> fixture.incomingBody(source).equals(originalResult));
            Response refresh = server.expectRetry(source, refreshedResult, true);
            try {
                fixture.ui(() -> manual(model, true));
                check(refresh.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "force refresh bypasses the accepted cache");
                // The busy icon redraws continuously. Inspect the preserved UI on the
                // main thread without waiting for that animation to become idle.
                fixture.ui(() -> {
                    equal(originalResult, fixture.incomingBody(source), "pending refresh preserves the accepted translation");
                    check(LiveTranslation.hasAcceptedTranslation(activity.comment), "pending refresh retains accepted state");
                    assertCopyAction(originalResult, "pending refresh keeps the previous accepted text copyable");
                    equal(ticks + 2, activity.commentHaptics, "one tick for refresh and one for copying the old text");
                });
                refresh.release.countDown();
                fixture.await("new successful result replaces old text", () -> fixture.incomingBody(source).equals(refreshedResult));
                fixture.waitForIdleSync();
                fixture.ui(() -> {
                    fixture.assertIncomingPresentation(source, refreshedResult, 5);
                    assertCopyAction(refreshedResult, "copy follows the new accepted result after refresh");
                    LiveTranslation.unbindIncoming(activity.comment);
                    bind(model.reconstructed());
                    equal(refreshedResult, fixture.incomingBody(source), "rebound message reads the refreshed history");
                });
                fixture.dispatcherBarrier();
                equal(1, initial.requests.get(), "initial success requested once");
                equal(1, refresh.requests.get(), "refresh makes exactly one fresh HTTP request");
            } finally {
                refresh.release.countDown();
            }
        });
    }

    void incomingRefreshReplaysIdenticalText() throws Exception {
        withControls(() -> {
            int ticks = fixture.uiValue(() -> activity.commentHaptics);
            String source = "Play this comment again.";
            String result = "再次翻译后收到相同的结果也要重新播放。";
            Message model = new Message(source);
            Response initial = server.expect(source, result, false);
            fixture.ui(() -> {
                // A reused native TextView can already have an editor with cached text blocks.
                activity.comment.setTextIsSelectable(true);
                activity.comment.setTextIsSelectable(false);
                bind(model);
            });
            check(initial.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "the initial response is complete");
            fixture.await("old result is available", () -> result.equals(fixture.incomingBody(source))
                    && hasCopyIcon(activity.comment.getText()));
            Response refresh = server.expectRetry(source, result, true);
            try {
                fixture.ui(() -> {
                    AiTranslationSettings.setAnimatedTranslationEnabled(true);
                    AiTranslationSettings.setRevealAfterComplete(true);
                    AiTranslationSettings.setRevealByCharacter(true);
                    AiTranslationSettings.setRevealDurationMillis(1600);
                });
                fixture.waitForIdleSync();
                fixture.ui(() -> {
                    int offset = activity.comment.length() - TranslationIcon.SUFFIX.length() - 1;
                    equal(ticks, activity.commentHaptics, "automatic translation is silent");
                    fixture.dispatchCommentGesture(offset, true, "tap the retranslation arrows");
                    fixture.dispatchCommentGesture(offset, true, "repeat tap while waiting");
                    equal(ticks + 1, activity.commentHaptics, "a blocked second tap gives no extra haptic tick");
                });
                check(refresh.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "the icon starts a new request");
                fixture.ui(() -> equal(result, fixture.incomingBody(source), "old text survives while waiting"));
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) assertRotatingArrows();
                refresh.release.countDown();
                fixture.await("identical result plays again", () -> {
                    String part = fixture.incomingBody(source);
                    return !part.isEmpty() && result.startsWith(part) && part.length() < result.length();
                });
                fixture.ui(() -> fixture.assertCopyIcon(false));
                fixture.await("replay restores both actions", () -> hasCopyIcon(activity.comment.getText()));
                fixture.awaitBubble(LiveTranslation.label(activity, "译文与上次相同", "Same as the last translation"));
                fixture.ui(() -> {
                    equal(result, fixture.incomingBody(source), "replay reaches the complete result");
                    LiveTranslation.unbindIncoming(activity.comment);
                    bind(model.reconstructed());
                    equal(result, fixture.incomingBody(source), "normal rebinding does not replay");
                });
                equal(1, refresh.requests.get(), "repeat tap cannot start a second refresh");
            } finally {
                refresh.release.countDown();
            }
        });
    }

    private void assertRotatingArrows() throws Exception {
        PointF center = fixture.uiValue(() -> {
            TextView text = activity.comment;
            PointF point = fixture.commentPosition(text.length() - TranslationIcon.SUFFIX.length() - 1);
            int[] location = new int[2];
            text.getLocationOnScreen(location);
            point.offset(location[0], location[1]);
            return point;
        });
        // Wait past the press feedback. Compare the actual rendered icon, not its timer.
        Thread.sleep(220);
        int[] first = iconPixels(center);
        for (int attempt = 0; attempt < 4; attempt++) {
            Thread.sleep(85);
            if (!java.util.Arrays.equals(first, iconPixels(center))) return;
        }
        fixture.incomingScreenshot("unchanged-retranslation.png");
        throw new AssertionError("retranslation arrows did not move on screen while waiting at " + center);
    }

    private int[] iconPixels(PointF center) {
        Bitmap screen = fixture.getUiAutomation().takeScreenshot();
        check(screen != null, "rendered comment is available");
        try {
            int side = fixture.dp(16);
            int[] pixels = new int[side * side];
            screen.getPixels(pixels, 0, side, Math.round(center.x) - side / 2,
                    Math.round(center.y) - side / 2, side, side);
            return pixels;
        } finally {
            screen.recycle();
        }
    }

    void incomingRefreshStreamRecoversAfterInterruption() throws Exception {
        withControls(() -> {
            String source = "Only a complete stream should replace my translation.";
            String original = "之前的完整译文。";
            String partial = "正在显示的新内容";
            Message model = new Message(source);
            fixture.ui(() -> fixture.selectStreamingTransport(true));
            Response initial = server.expectStream(source, "之前", original, true);
            initial.finishStream.countDown();
            fixture.ui(() -> bind(model));
            fixture.await("initial stream is accepted", () -> fixture.incomingBody(source).equals(original));
            Response refresh = replacement(source, new Response(partial, false));
            refresh.streamPrefix = partial;
            try {
                fixture.ui(() -> {
                    AiTranslationSettings.setAnimatedTranslationEnabled(true);
                    AiTranslationSettings.setRevealAfterComplete(false);
                    manual(model, true);
                });
                fixture.await("retranslation displays a real stream prefix", () -> fixture.incomingBody(source).equals(partial));
                fixture.ui(() -> {
                    fixture.assertCopyIcon(false);
                    check(LiveTranslation.hasAcceptedTranslation(activity.comment), "preview retains old history");
                    AiTranslationSettings.setRevealAfterComplete(true);
                    equal(original, fixture.incomingBody(source), "buffered mode restores the old result");
                    fixture.assertCopyIcon(true);
                    AiTranslationSettings.setRevealAfterComplete(false);
                });
                fixture.await("switching back resumes the same stream", () -> fixture.incomingBody(source).equals(partial));
                refresh.finishStream.countDown();
                fixture.await("interrupted stream rolls back", () -> fixture.incomingBody(source).equals(original));
                fixture.ui(() -> {
                    fixture.assertCopyIcon(true);
                    LiveTranslation.unbindIncoming(activity.comment);
                    bind(model.reconstructed());
                    equal(original, fixture.incomingBody(source), "partial text never replaces history");
                });
                equal(1, refresh.requests.get(), "mode changes do not repeat the request");
            } finally {
                refresh.finishStream.countDown();
            }
        });
    }

    void incomingFailedForceRefreshPreservesAcceptedHistory() throws Exception {
        withControls(() -> {
            String source = "A failed refresh must keep the existing successful translation and history.";
            String translated = "重新翻译失败时保留这份已成功的译文。";
            Message model = new Message(source);
            server.expect(source, translated, false);
            fixture.ui(() -> {
                AiTranslationSettings.setAutoRetryEnabled(true);
                AiTranslationSettings.setAutoRetryCount(5);
                bind(model);
            });
            fixture.await("successful history exists before refresh", () -> fixture.incomingBody(source).equals(translated));
            Response failure = replacement(source, new Response(null, true, 500, MOCK_ERROR));
            try {
                fixture.ui(() -> manual(model, true));
                check(failure.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "failed refresh still makes a fresh request");
                fixture.ui(() -> equal(translated, fixture.incomingBody(source), "old result stays visible during failed refresh"));
                failure.release.countDown();
                check(failure.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "refresh failure returns");
                fixture.dispatcherBarrier();
                fixture.ui(() -> {
                    equal(translated, fixture.incomingBody(source), "failure does not replace old text with an error");
                    check(LiveTranslation.hasAcceptedTranslation(activity.comment), "failed refresh preserves accepted state");
                    fixture.assertCopyIcon(true);
                    LiveTranslation.unbindIncoming(activity.comment);
                    bind(model.reconstructed());
                    equal(translated, fixture.incomingBody(source), "failure leaves the old successful history reusable");
                });
                assertRequestsRemain(failure, 1, firstRetryWindow(), "manual refresh failure does not auto-retry");
            } finally {
                failure.release.countDown();
            }
        });
    }

    void incomingForceRefreshSupersedesOlderSharedRequest() throws Exception {
        withControls(() -> {
            String source = "A fresh manual result must supersede an older shared automatic request.";
            String outdatedResult = "旧自动请求迟到后，不应覆盖新结果。";
            String refreshedResult = "新手动译文成为两条同文评论的共同成功结果。";
            Message model = new Message(source), siblingModel = new Message(source);
            check(model.baseMessage.messageId != siblingModel.baseMessage.messageId,
                    "the sibling has a separate display record for the same source");
            Response old = server.expect(source, outdatedResult, true);
            Response refresh = new Response(refreshedResult, true);
            AtomicReference<TextView> sibling = new AtomicReference<>();
            try {
                fixture.ui(() -> {
                    AiTranslationSettings.setConcurrency(2);
                    bind(model);
                });
                check(old.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "old automatic HTTP request is held in flight");
                fixture.ui(() -> sibling.set(addIncomingView(siblingModel)));
                fixture.await("both distinct comments subscribe to the older automatic work", () ->
                        fixture.incomingBody(source).equals(fixture.progressLabel())
                                && fixture.incomingBody(sibling.get(), source).equals(fixture.progressLabel()));
                // The old HTTP handler already holds its own Response. The isolated
                // force refresh must start separately while that old request is blocked.
                server.expected.put(source, refresh);
                fixture.ui(() -> manual(model, true));
                check(refresh.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "force refresh starts before the old normal request finishes");
                refresh.release.countDown();
                fixture.await("the new success replaces every matching visible display record", () ->
                        fixture.incomingBody(source).equals(refreshedResult)
                                && fixture.incomingBody(sibling.get(), source).equals(refreshedResult)
                                && LiveTranslation.hasAcceptedTranslation(activity.comment)
                                && LiveTranslation.hasAcceptedTranslation(sibling.get()));
                fixture.ui(() -> AiTranslationSettings.setConcurrency(1));
                old.release.countDown();
                check(old.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "the old normal response is released after replacement");
                // With one slot, this probe waits for the old HTTP worker and its
                // callback, even though the newer isolated request has already finished.
                fixture.dispatcherBarrier();
                fixture.ui(() -> {
                    equal(refreshedResult, fixture.incomingBody(source), "late normal callback cannot overwrite the refreshed primary row");
                    equal(refreshedResult, fixture.incomingBody(sibling.get(), source), "late normal callback cannot overwrite the refreshed sibling");
                    LiveTranslation.unbindIncoming(activity.comment);
                    bind(model.reconstructed());
                    LiveTranslation.unbindIncoming(sibling.get());
                    Message rebound = siblingModel.reconstructed();
                    fixture.setIncomingText(sibling.get(), rebound);
                    LiveTranslation.bindIncoming(sibling.get(), rebound, source, rebound.baseMessage.roomId);
                    equal(refreshedResult, fixture.incomingBody(source), "primary history retains the fresh replacement");
                    equal(refreshedResult, fixture.incomingBody(sibling.get(), source), "sibling history retains the fresh replacement");
                    equal(source, model.content, "replacement preserves the primary native model");
                    equal(source, siblingModel.content, "replacement preserves the sibling native model");
                });
                fixture.dispatcherBarrier();
                equal(1, old.requests.get(), "both normal subscribers share one older HTTP request");
                equal(1, refresh.requests.get(), "replacement and both rebinds use one isolated fresh request");
            } finally {
                old.release.countDown();
                refresh.release.countDown();
                fixture.ui(() -> {
                    if (sibling.get() != null) {
                        LiveTranslation.unbindIncoming(sibling.get());
                        activity.content.removeView(sibling.get());
                    }
                });
            }
        });
    }

    void incomingAutoRetryOneRecoversAfterServerFailure() throws Exception {
        withControls(() -> {
            String source = "A recoverable automatic failure should retry once and then succeed.";
            String translated = "可恢复的自动翻译失败会重试一次并成功。";
            Message model = new Message(source);
            Response first = server.expectError(source, 500, MOCK_ERROR, true);
            Response success = new Response(translated, false);
            try {
                enableRetry(1);
                fixture.ui(() -> bind(model));
                check(first.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "first automatic request reaches the service");
                // The first handler already owns its Response. Install the next response
                // before releasing it, so retry speed cannot race the test's mock setup.
                server.expected.put(source, success);
                first.release.countDown();
                fixture.await("one automatic retry accepts its successful result", () -> fixture.incomingBody(source).equals(translated));
                fixture.ui(() -> check(LiveTranslation.hasAcceptedTranslation(activity.comment), "automatic retry commits a success"));
                equal(1, first.requests.get(), "initial failure requested once");
                assertRequestsRemain(success, 1, firstRetryWindow(), "successful retry does not repeat");
            } finally {
                first.release.countDown();
            }
        });
    }

    void incomingAutoRetryAppearanceChangeKeepsScheduledAttempt() throws Exception {
        withControls(() -> {
            String source = "Appearance and concurrency changes must preserve an already scheduled automatic retry.";
            String translated = "调整译文字号和并发数后，已安排的自动重试仍应完成。";
            Message model = new Message(source);
            Response first = server.expectError(source, 503, MOCK_ERROR, true);
            Response success = new Response(translated, false);
            boolean manualRetry = fixture.uiValue(AiTranslationSettings::manualRetryEnabled);
            try {
                enableRetry(1);
                fixture.ui(() -> bind(model));
                check(first.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "the first service failure is held before scheduling its retry");
                server.expected.put(source, success);
                first.release.countDown();
                fixture.await("appearance edits preserve the scheduled retry in the same UI turn", () -> {
                    if (!fixture.incomingBody(source).equals(retryingLabel())) return false;
                    AiTranslationSettings.setManualRetryEnabled(false);
                    equal(retryingLabel(), fixture.incomingBody(source), "hiding manual Retry preserves the scheduled automatic retry");
                    AiTranslationSettings.setTranslationTextSizePercent(150);
                    equal(retryingLabel(), fixture.incomingBody(source), "the text-size edit keeps the pending retry status");
                    AiTranslationSettings.setConcurrency(2);
                    equal(retryingLabel(), fixture.incomingBody(source), "the concurrency edit keeps the pending retry status");
                    return true;
                });
                fixture.await("the original scheduled retry succeeds after appearance edits", () ->
                        fixture.incomingBody(source).equals(translated));
                fixture.ui(() -> {
                    fixture.assertIncomingPresentation(source, translated, 5);
                    check(LiveTranslation.hasAcceptedTranslation(activity.comment), "the preserved retry commits its successful result");
                    equal(150, AiTranslationSettings.translationTextSizePercent(), "the appearance edit remains applied");
                    equal(2, AiTranslationSettings.concurrency(), "the concurrency edit remains applied");
                    int translatedStart = ("Alice: " + source + "\n").length();
                    close(activity.comment.getTextSize() * 1.5f, measuredSizeAt(activity.comment, translatedStart),
                            "the retried result uses the updated translation size");
                });
                equal(1, first.requests.get(), "the original failed request runs once");
                assertRequestsRemain(success, 1, firstRetryWindow(), "appearance edits preserve exactly one extra HTTP attempt");
                equal(2, first.requests.get() + success.requests.get(), "the complete recovery uses exactly two HTTP requests");
                equal(source, model.content, "scheduled retry appearance edits preserve the native message");
            } finally {
                first.release.countDown();
                fixture.ui(() -> AiTranslationSettings.setManualRetryEnabled(manualRetry));
            }
        });
    }

    void incomingAutoRetryLimitOne() throws Exception { retryLimit(1); }

    void incomingAutoRetryLimitFive() throws Exception { retryLimit(5); }

    void incomingAutoRetrySharedMessageLimitOne() throws Exception {
        withControls(() -> {
            String source = "Two visible views of one message must share a single automatic retry budget.";
            Message model = new Message(source), duplicate = model.reconstructed();
            Response failure = server.expectError(source, 503, MOCK_ERROR, true);
            AtomicReference<TextView> sibling = new AtomicReference<>();
            try {
                enableRetry(1);
                fixture.ui(() -> bind(model));
                check(failure.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "the first shared automatic request is held before duplicate binding");
                fixture.ui(() -> sibling.set(addIncomingView(duplicate)));
                fixture.await("both views share the initial pending request", () ->
                        fixture.incomingBody(source).equals(fixture.progressLabel())
                                && fixture.incomingBody(sibling.get(), source).equals(fixture.progressLabel()));
                failure.release.countDown();
                fixture.await("one fast failing retry makes both views terminal", () ->
                        failure.requests.get() >= 2 && terminalRetryAction()
                                && terminalRetryAction(sibling.get()));
                assertRequestsRemain(failure, 2, LiveTranslation.retryDelayMillis(2) + 300,
                        "duplicate views never multiply the configured single extra HTTP attempt");
                fixture.ui(() -> {
                    check(!LiveTranslation.hasAcceptedTranslation(activity.comment), "primary failed retry is not accepted");
                    check(!LiveTranslation.hasAcceptedTranslation(sibling.get()), "duplicate failed retry is not accepted");
                    equal(source, model.content, "shared retries preserve the primary native message");
                    equal(source, duplicate.content, "shared retries preserve the duplicate native message");
                });
            } finally {
                failure.release.countDown();
                fixture.ui(() -> {
                    if (sibling.get() != null) {
                        LiveTranslation.unbindIncoming(sibling.get());
                        activity.content.removeView(sibling.get());
                    }
                });
            }
        });
    }

    void incomingAutoRetryLateDuplicateKeepsExhaustedBudget() throws Exception {
        withControls(() -> {
            String source = "A late duplicate view of this message must inherit its exhausted automatic retry budget.";
            Message model = new Message(source), duplicate = model.reconstructed();
            Response failure = server.expectError(source, 503, MOCK_ERROR);
            AtomicReference<TextView> sibling = new AtomicReference<>();
            try {
                enableRetry(1);
                fixture.ui(() -> bind(model));
                fixture.await("the original view exhausts its one automatic retry", () ->
                        failure.requests.get() >= 2 && terminalRetryAction());
                equal(2, failure.requests.get(), "the original view uses one initial request and one extra attempt");
                String terminalText = fixture.uiValue(() -> incomingText(activity.comment.getText()));
                fixture.ui(() -> sibling.set(addIncomingView(duplicate)));
                fixture.await("a late duplicate inherits the existing terminal failure action", () ->
                        terminalRetryAction(sibling.get())
                                && terminalText.equals(incomingText(sibling.get().getText())));
                assertRequestsRemain(failure, 2, LiveTranslation.retryDelayMillis(2) + 300,
                        "late duplicate binding never restarts an exhausted same-message retry budget");
                fixture.ui(() -> {
                    equal(terminalText, incomingText(activity.comment.getText()), "the original view keeps its terminal action after duplicate binding");
                    check(!LiveTranslation.hasAcceptedTranslation(activity.comment), "the exhausted original view has no accepted result");
                    check(!LiveTranslation.hasAcceptedTranslation(sibling.get()), "the exhausted duplicate has no accepted result");
                    equal(source, model.content, "late duplicate handling preserves the original native message");
                    equal(source, duplicate.content, "late duplicate handling preserves the reconstructed native message");
                });
            } finally {
                fixture.ui(() -> {
                    if (sibling.get() != null) {
                        LiveTranslation.unbindIncoming(sibling.get());
                        activity.content.removeView(sibling.get());
                    }
                });
            }
        });
    }

    private void retryLimit(int count) throws Exception {
        withControls(() -> {
            String source = "An automatic retry budget of " + count + " counts additional attempts after the first failure.";
            Message model = new Message(source);
            Response failure = server.expectError(source, 500, MOCK_ERROR);
            enableRetry(count);
            fixture.ui(() -> bind(model));
            long budget = 10000;
            for (int attempt = 1; attempt <= count; attempt++) budget += LiveTranslation.retryDelayMillis(attempt);
            awaitWithin("automatic retry budget is exhausted", budget,
                    () -> failure.requests.get() >= count + 1 && terminalRetryAction());
            equal(count + 1, failure.requests.get(), "budget means initial request plus configured retry count");
            fixture.ui(() -> {
                check(!LiveTranslation.hasAcceptedTranslation(activity.comment), "exhausted failures never become successful history");
                check(incomingText(activity.comment.getText()).startsWith("Alice: " + source + "\n"), "terminal error retains native source");
            });
            assertRequestsRemain(failure, count + 1, LiveTranslation.retryDelayMillis(count + 1) + 250,
                    "no automatic attempt starts after the retry budget");
            equal(source, model.content, "retry exhaustion preserves the native model");
        });
    }

    void incomingAutoRetryDisabledMakesSingleAttempt() throws Exception {
        withControls(() -> {
            String source = "Disabling automatic retries keeps a failed automatic comment at one request.";
            Message model = new Message(source);
            Response failure = server.expectError(source, 500, MOCK_ERROR);
            fixture.ui(() -> {
                AiTranslationSettings.setAutoRetryCount(5);
                AiTranslationSettings.setAutoRetryEnabled(false);
                bind(model);
            });
            fixture.await("disabled retry exposes the manual failure action", this::terminalRetryAction);
            assertRequestsRemain(failure, 1, firstRetryWindow(), "disabled automatic retries never repeat HTTP");
            equal(source, model.content, "disabled retry leaves the native model unchanged");
        });
    }

    void incomingManualFailureNeverAutoRetries() throws Exception {
        withControls(() -> {
            String source = "A manually selected failing comment must not consume the automatic retry budget.";
            Response failure = server.expectError(source, 500, MOCK_ERROR);
            Message model = new Message(source);
            enableRetry(5);
            fixture.ui(() -> {
                AiTranslationSettings.setReceiveEnabled(false);
                bind(model);
                manual(model, false);
            });
            fixture.await("manual failure exposes a manual retry action", this::terminalRetryAction);
            assertRequestsRemain(failure, 1, firstRetryWindow(), "manual work is not retried automatically");
        });
    }

    void incomingAutoRetry401IsNotRepeated() throws Exception { authenticationFailure(401); }

    void incomingAutoRetry403IsNotRepeated() throws Exception { authenticationFailure(403); }

    private void authenticationFailure(int status) throws Exception {
        withControls(() -> {
            String source = "Authentication HTTP " + status + " must not be repeated automatically.";
            Message model = new Message(source);
            Response failure = server.expectError(source, status, MOCK_ERROR);
            enableRetry(5);
            fixture.ui(() -> bind(model));
            fixture.await("authentication error becomes terminal without automatic retry", this::terminalRetryAction);
            assertRequestsRemain(failure, 1, firstRetryWindow(), "HTTP " + status + " is not auto-retried");
            equal(source, model.content, "authentication failure preserves the native model");
        });
    }

    void incomingAutoRetryHiddenCancelsScheduledAttempt() throws Exception { cancelScheduledRetry("hidden"); }

    void incomingAutoRetryUnboundCancelsScheduledAttempt() throws Exception { cancelScheduledRetry("unbound"); }

    void incomingAutoRetryRoomChangeCancelsScheduledAttempt() throws Exception { cancelScheduledRetry("room"); }

    void incomingAutoRetryDisabledCancelsScheduledAttempt() throws Exception { cancelScheduledRetry("disabled"); }

    private void cancelScheduledRetry(String cause) throws Exception {
        withControls(() -> {
            String source = "Cancel the scheduled automatic retry when its state changes to " + cause + ".";
            Message model = new Message(source);
            Response failure = server.expectError(source, 500, MOCK_ERROR, true);
            try {
                enableRetry(5);
                fixture.ui(() -> bind(model));
                check(failure.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "initial request starts before cancellation");
                failure.release.countDown();
                fixture.await("a delayed automatic retry is cancelled before its next attempt", () -> {
                    if (!fixture.incomingBody(source).equals(retryingLabel())) return false;
                    switch (cause) {
                        case "hidden":
                            activity.comment.setVisibility(View.INVISIBLE);
                            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
                            break;
                        case "unbound": LiveTranslation.unbindIncoming(activity.comment); break;
                        case "room": LiveTranslation.selectRoom(2L); break;
                        case "disabled": AiTranslationSettings.setAutoRetryEnabled(false); break;
                        default: throw new AssertionError("Unknown cancellation cause: " + cause);
                    }
                    return true;
                });
                assertRequestsRemain(failure, 1, firstRetryWindow(), "cancelled retry does not reach HTTP: " + cause);
                fixture.ui(() -> {
                    check(!LiveTranslation.hasAcceptedTranslation(activity.comment), "cancelled failure has no accepted translation");
                    if (!"disabled".equals(cause)) equal("Alice: " + source, activity.comment.getText().toString(),
                            "cancelled automatic status does not remain visible: " + cause);
                });
            } finally {
                failure.release.countDown();
            }
        });
    }

    void incomingAutoRetryNetworkFailureRecovers() throws Exception { transportFailureRecovers(false); }

    void incomingAutoRetryTimeoutRecovers() throws Exception { transportFailureRecovers(true); }

    private void transportFailureRecovers(boolean timeout) throws Exception {
        withControls(() -> {
            String source = timeout ? "Recover after an actual loopback read timeout." : "Recover after an actual loopback connection failure.";
            String translated = timeout ? "真实读取超时后自动重试成功。" : "真实连接失败后自动重试成功。";
            Message model = new Message(source);
            AiTranslationSettings.Profile previous = fixture.uiValue(() -> AiTranslationSettings.active(false));
            try (FaultServer faults = new FaultServer(source, translated, timeout)) {
                AiTranslationSettings.Profile temporary = new AiTranslationSettings.Profile("control-fault-" + UUID.randomUUID(),
                        "Control transport mock", AiTranslationSettings.OPENAI,
                        "http://127.0.0.1:" + faults.port() + "/v1", "test-translation-model", "dummy-view-test-key");
                try {
                    fixture.ui(() -> {
                        AiTranslationSettings.save(temporary);
                        AiTranslationSettings.select(temporary.id);
                        AiTranslationSettings.setTimeoutSeconds(5);
                    });
                    enableRetry(1);
                    fixture.ui(() -> bind(model));
                    check(faults.firstReceived.await(WAIT_MS, TimeUnit.MILLISECONDS), "faulting HTTP request reaches loopback");
                    awaitWithin("transport retry succeeds", timeout ? 18000 : 10000,
                            () -> fixture.incomingBody(source).equals(translated));
                    equal(2, faults.requests.get(), "transport failure uses one initial request and one automatic retry");
                    check(faults.requestTimes.size() == 2, "both transport attempts have timestamps");
                    long elapsed = faults.requestTimes.get(1) - faults.requestTimes.get(0);
                    check(elapsed >= (timeout ? 5000 : 0) + LiveTranslation.retryDelayMillis(1) - 100,
                            "second HTTP request follows the runtime retry delay, not an immediate transport resend");
                    fixture.ui(() -> check(LiveTranslation.hasAcceptedTranslation(activity.comment), "transport recovery commits success"));
                    equal(source, model.content, "transport recovery does not edit the native model");
                    faults.assertHealthy();
                } finally {
                    fixture.ui(() -> {
                        LiveTranslation.finishRoom(true);
                        AiTranslationSettings.select(previous.id);
                        AiTranslationSettings.delete(temporary.id);
                    });
                }
            }
        });
    }

    void incomingTextSizeUpdatesOnlyAppendedTranslation() throws Exception {
        withControls(() -> {
            String source = "Changing only translation size must preserve the native nickname and original text.";
            String translated = "只调整译文字号，不改变原评论及昵称，也不重新请求翻译。";
            Message model = new Message(source);
            Response response = server.expect(source, translated, false);
            RelativeSizeSpan nickname = new RelativeSizeSpan(1.25f);
            AbsoluteSizeSpan nativeBody = new AbsoluteSizeSpan(17, true);
            float[] originalSizes = new float[3];
            fixture.ui(() -> {
                fixture.setIncomingText(model);
                SpannableString nativeText = new SpannableString(activity.comment.getText());
                nativeText.setSpan(nickname, 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                nativeText.setSpan(nativeBody, 7, nativeText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                activity.comment.setText(nativeText, TextView.BufferType.SPANNABLE);
                originalSizes[0] = activity.comment.getTextSize();
                originalSizes[1] = measuredSizeAt(activity.comment, 1);
                originalSizes[2] = measuredSizeAt(activity.comment, 8);
                LiveTranslation.bindIncoming(activity.comment, model, source, model.baseMessage.roomId);
            });
            fixture.await("size fixture accepts translation", () -> fixture.incomingBody(source).equals(translated));
            for (int percent : new int[]{150, 60, 90}) {
                fixture.ui(() -> AiTranslationSettings.setTranslationTextSizePercent(percent));
                fixture.ui(() -> {
                    equal(translated, fixture.incomingBody(source), "size edit preserves the accepted translation body");
                    close(originalSizes[0], activity.comment.getTextSize(), "TextView base size does not change");
                    close(originalSizes[1], measuredSizeAt(activity.comment, 1), "native nickname size does not change");
                    close(originalSizes[2], measuredSizeAt(activity.comment, 8), "native source size does not change");
                    int translatedStart = ("Alice: " + source + "\n").length();
                    close(originalSizes[0] * percent / 100f, measuredSizeAt(activity.comment, translatedStart),
                            "only appended translation uses the chosen percentage");
                    Spanned text = (Spanned) activity.comment.getText();
                    equal(0, text.getSpanStart(nickname), "native nickname span retains its start");
                    equal(5, text.getSpanEnd(nickname), "native nickname span retains its end");
                    equal(7, text.getSpanStart(nativeBody), "native body size span retains its start");
                    equal(("Alice: " + source).length(), text.getSpanEnd(nativeBody), "native body span stops before translation");
                    check(LiveTranslation.hasAcceptedTranslation(activity.comment), "appearance changes preserve accepted history");
                    fixture.assertIncomingPresentation(source, translated, 5);
                });
            }
            fixture.dispatcherBarrier();
            equal(1, response.requests.get(), "dynamic text-size changes make no new translation request");
        });
    }

    private void bind(Message model) {
        fixture.setIncomingText(model);
        LiveTranslation.bindIncoming(activity.comment, model, model.content, model.baseMessage.roomId);
        activity.comment.getViewTreeObserver().dispatchOnPreDraw();
        activity.comment.invalidate();
    }

    private TextView addIncomingView(Message model) {
        TextView view = new TextView(activity);
        view.setTextSize(18);
        view.setMaxLines(2);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        params.topMargin = fixture.dp(152);
        activity.content.addView(view, params);
        fixture.setIncomingText(view, model);
        LiveTranslation.bindIncoming(view, model, model.content, model.baseMessage.roomId);
        return view;
    }

    private void manual(Message model, boolean force) {
        LiveTranslation.translateComment(activity.comment, model, model.content, model.baseMessage.roomId, null, force);
    }

    private void enableRetry(int count) throws Exception {
        fixture.ui(() -> {
            AiTranslationSettings.setAutoRetryCount(count);
            AiTranslationSettings.setAutoRetryEnabled(true);
        });
    }

    private Response replacement(String source, Response next) {
        Response previous = server.expected.get(source);
        check(previous != null && previous.sent.getCount() == 0, "replacement follows a completed response");
        server.expected.put(source, next);
        return next;
    }

    private String retryingLabel() {
        return LiveTranslation.label(activity, "自动重试中…", "Retrying automatically…");
    }

    private boolean terminalRetryAction() {
        return terminalRetryAction(activity.comment);
    }

    private static boolean terminalRetryAction(TextView view) {
        CharSequence value = view.getText();
        return value instanceof Spanned && ((Spanned) value).getSpans(0, value.length(), ClickableSpan.class).length > 0;
    }

    private static long firstRetryWindow() { return LiveTranslation.retryDelayMillis(1) + 300; }

    private void assertRequestsRemain(Response response, int expected, long millis, String description) throws Exception {
        long deadline = SystemClock.uptimeMillis() + millis;
        do {
            equal(expected, response.requests.get(), description);
            server.assertHealthy();
            fixture.ui(() -> { });
            Thread.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        equal(expected, response.requests.get(), description);
    }

    private void awaitWithin(String description, long millis, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + millis;
        while (SystemClock.uptimeMillis() < deadline) {
            if (fixture.uiValue(condition)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out: " + description);
    }

    private void withControls(CheckedRunnable test) throws Exception {
        SettingsSnapshot previous = fixture.uiValue(SettingsSnapshot::new);
        try {
            fixture.ui(() -> {
                LiveTranslation.finishRoom(true);
                AiTranslationSettings.setReceiveEnabled(true);
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                AiTranslationSettings.setAutoRetryEnabled(false);
                AiTranslationSettings.setAutoRetryCount(1);
                AiTranslationSettings.setTranslationTextSizePercent(90);
                LiveTranslation.selectRoom(1L);
            });
            test.run();
        } finally {
            fixture.ui(() -> {
                LiveTranslation.finishRoom(true);
                activity.comment.setVisibility(View.VISIBLE);
                AiTranslationSettings.setReceiveEnabled(previous.receive);
                AiTranslationSettings.setAnimatedTranslationEnabled(previous.animated);
                AiTranslationSettings.setRevealAfterComplete(previous.afterComplete);
                AiTranslationSettings.setRevealByCharacter(previous.byCharacter);
                AiTranslationSettings.setRevealDurationMillis(previous.revealDuration);
                AiTranslationSettings.setAutoRetryCount(previous.retryCount);
                AiTranslationSettings.setAutoRetryEnabled(previous.retryEnabled);
                AiTranslationSettings.setTranslationTextSizePercent(previous.textSize);
                AiTranslationSettings.setTimeoutSeconds(previous.timeout);
                AiTranslationSettings.setConcurrency(previous.concurrency);
            });
        }
    }

    private void withControlsAndClipboard(CheckedRunnable test) throws Exception {
        new LiveTranslationIncomingChecks(fixture).withTestClipboard(() -> withControls(test));
    }

    private void assertCopyAction(String expected, String message) {
        fixture.assertCopyIcon(true);
        fixture.dispatchCommentGesture(activity.comment.length() - 1, true, message);
        ClipData clip = activity.getSystemService(ClipboardManager.class).getPrimaryClip();
        check(clip != null && clip.getItemCount() == 1
                && clip.getDescription().hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN), message);
        ClipData.Item item = clip.getItemAt(0);
        check(item.getText() != null && expected.contentEquals(item.getText()) && item.getHtmlText() == null, message);
    }

    private static final class SettingsSnapshot {
        final boolean receive = AiTranslationSettings.receiveEnabled();
        final boolean animated = AiTranslationSettings.animatedTranslationEnabled();
        final boolean afterComplete = AiTranslationSettings.revealAfterComplete();
        final boolean byCharacter = AiTranslationSettings.revealByCharacter();
        final int revealDuration = AiTranslationSettings.revealDurationMillis();
        final boolean retryEnabled = AiTranslationSettings.autoRetryEnabled();
        final int retryCount = AiTranslationSettings.autoRetryCount();
        final int textSize = AiTranslationSettings.translationTextSizePercent();
        final int timeout = AiTranslationSettings.timeoutSeconds();
        final int concurrency = AiTranslationSettings.concurrency();
    }

    private static float measuredSizeAt(TextView view, int offset) {
        Spanned text = (Spanned) view.getText();
        TextPaint paint = new TextPaint(view.getPaint());
        for (MetricAffectingSpan span : text.getSpans(offset, offset + 1, MetricAffectingSpan.class)) span.updateMeasureState(paint);
        return paint.getTextSize();
    }

    private static void close(float expected, float actual, String message) {
        check(Math.abs(expected - actual) < .05f, message + "; expected=" + expected + ", actual=" + actual);
    }

    /** First request disconnects or stalls; its retry gets a valid complete response. */
    private static final class FaultServer implements AutoCloseable {
        final ServerSocket socket = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        final AtomicInteger requests = new AtomicInteger();
        final CountDownLatch firstReceived = new CountDownLatch(1);
        final CountDownLatch shutdown = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final List<Long> requestTimes = Collections.synchronizedList(new ArrayList<>());
        final List<Socket> clients = Collections.synchronizedList(new ArrayList<>());
        final String source;
        final String translated;
        final boolean timeout;
        volatile boolean closed;

        FaultServer(String source, String translated, boolean timeout) throws IOException {
            this.source = source;
            this.translated = translated;
            this.timeout = timeout;
            Thread accept = new Thread(() -> {
                while (!closed) {
                    try {
                        Socket client = socket.accept();
                        clients.add(client);
                        Thread worker = new Thread(() -> handle(client), "tlt-control-fault-http");
                        worker.setDaemon(true);
                        worker.start();
                    } catch (IOException error) {
                        if (!closed) failure.compareAndSet(null, error);
                    }
                }
            }, "tlt-control-fault-listener");
            accept.setDaemon(true);
            accept.start();
        }

        int port() { return socket.getLocalPort(); }

        void handle(Socket client) {
            try (Socket connection = client) {
                connection.setSoTimeout((int) WAIT_MS);
                InputStream in = connection.getInputStream();
                equal("POST /v1/chat/completions HTTP/1.1", line(in), "fault probe uses the real translation operation");
                Map<String, String> headers = new LinkedHashMap<>();
                String next;
                while (!(next = line(in)).isEmpty()) {
                    int colon = next.indexOf(':');
                    check(colon > 0, "fault probe receives a valid header");
                    headers.put(next.substring(0, colon).toLowerCase(Locale.ROOT), next.substring(colon + 1).trim());
                }
                equal("Bearer dummy-view-test-key", headers.get("authorization"), "fault probe uses only the fixture key");
                int length = Integer.parseInt(headers.get("content-length"));
                check(length > 0 && length < 64 * 1024, "fault probe body is bounded");
                byte[] payload = new byte[length];
                for (int offset = 0; offset < length; ) {
                    int read = in.read(payload, offset, length - offset);
                    if (read < 0) throw new IOException("Incomplete fixture request");
                    offset += read;
                }
                JSONObject request = new JSONObject(new String(payload, StandardCharsets.UTF_8));
                equal("test-translation-model", request.getString("model"), "fault retry keeps the configured model");
                equal(source, request.getJSONArray("messages").getJSONObject(1).getString("content"), "fault retry keeps the source");
                check(!request.getBoolean("stream"), "transport fixture uses a complete JSON response");
                requestTimes.add(SystemClock.uptimeMillis());
                int number = requests.incrementAndGet();
                if (number == 1) {
                    firstReceived.countDown();
                    if (timeout) check(shutdown.await(20, TimeUnit.SECONDS), "timeout handler is released during cleanup");
                    else {
                        // Respond before breaking the body so HttpURLConnection cannot
                        // mistake this for a stale connection and transparently resend.
                        OutputStream out = connection.getOutputStream();
                        out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 4096\r\nConnection: close\r\n\r\n{"
                                .getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                        connection.setSoLinger(true, 0);
                    }
                    return;
                }
                byte[] body = new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                        .put("finish_reason", "stop").put("message", new JSONObject()
                                .put("content", translated).put("refusal", JSONObject.NULL)))).toString().getBytes(StandardCharsets.UTF_8);
                OutputStream out = connection.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: "
                        + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(body);
                out.flush();
            } catch (Throwable error) {
                if (!closed) failure.compareAndSet(null, error);
            } finally {
                clients.remove(client);
            }
        }

        private static String line(InputStream in) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            for (int next; (next = in.read()) >= 0; ) {
                if (next == '\n') return bytes.toString(StandardCharsets.US_ASCII.name()).replace("\r", "");
                bytes.write(next);
                if (bytes.size() > 8192) throw new IOException("Oversized fixture header");
            }
            throw new IOException("Incomplete fixture header");
        }

        void assertHealthy() {
            Throwable error = failure.get();
            if (error != null) throw new AssertionError("Transport fixture failed", error);
        }

        @Override public void close() throws IOException {
            closed = true;
            shutdown.countDown();
            socket.close();
            List<Socket> remaining;
            synchronized (clients) { remaining = new ArrayList<>(clients); }
            for (Socket client : remaining) {
                try { client.close(); } catch (IOException ignored) { }
            }
        }
    }
}
