package com.ssrtvb.tiktoklivetranslate;

import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.style.CharacterStyle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation.*;

/** Exercises history through real views, lifecycle calls and loopback HTTP requests. */
final class LiveTranslationHistoryChecks {
    private static final long WAIT_MS = 8000;
    private final LiveTranslationInstrumentation fixture;
    private final LiveTranslationTestActivity activity;
    private final MockAiServer server;

    LiveTranslationHistoryChecks(LiveTranslationInstrumentation fixture) {
        this.fixture = fixture;
        activity = fixture.activity;
        server = fixture.server;
    }

    void incomingProcessHistoryKeepsEachRoomTranslation() throws Exception {
        String source = "Room-scoped history keeps a different accepted result for each live room.";
        String firstText = "房间甲保留自己的完整译文。";
        String secondText = "房间乙重新请求，并保留另一份译文。";
        Message firstModel = new Message(source, 71, 5001);
        Message otherRoom = new Message(source, 72, 5001);
        String previous = fixture.uiValue(AiTranslationSettings::displayRetentionMode);
        try {
            fixture.ui(() -> {
                AiTranslationSettings.setDisplayRetentionMode(AiTranslationSettings.DISPLAY_RETENTION_PROCESS);
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                LiveTranslation.selectRoom(71L);
            });
            Response firstResponse = server.expect(source, firstText, false);
            fixture.bindPendingIncoming(firstModel);
            fixture.await("first room completes", () -> fixture.incomingBody(source).equals(firstText));
            Response secondResponse = server.expectRetry(source, secondText, false);
            fixture.ui(() -> LiveTranslation.selectRoom(72L));
            fixture.bindPendingIncoming(otherRoom);
            fixture.await("another room requests its isolated result", () -> fixture.incomingBody(source).equals(secondText));
            equal(1, firstResponse.requests.get(), "first room requested once");
            equal(1, secondResponse.requests.get(), "second room requested once");
            fixture.ui(() -> {
                LiveTranslation.selectRoom(71L);
                Message rebound = firstModel.reconstructed();
                fixture.setIncomingText(rebound);
                LiveTranslation.bindIncoming(activity.comment, rebound, source, 71L);
                equal(firstText, fixture.incomingBody(source), "returning to the first room restores its own result");
            });
            fixture.dispatcherBarrier();
            equal(1, secondResponse.requests.get(), "retained room history makes no new business request");
        } finally {
            fixture.ui(() -> AiTranslationSettings.setDisplayRetentionMode(previous));
        }
    }

    void incomingHistoryModeChangeAfterRuntimeStopKeepsCurrentRoom() throws Exception {
        String sourceA = "Previously visited room A should leave history when retention changes.";
        String sourceB = "Stopped room B keeps its successful history while retention changes.";
        String translatedA = "过去访问的甲房间在下次切换时重新请求。";
        String translatedB = "当前停止运行的乙房间仍保留完整成功译文。";
        Message modelA = new Message(sourceA, 73, 5004);
        Message modelB = new Message(sourceB, 74, 5005);
        Response responseA = server.expect(sourceA, translatedA, false);
        Response responseB = server.expect(sourceB, translatedB, false);
        String previous = fixture.uiValue(AiTranslationSettings::displayRetentionMode);
        try {
            fixture.ui(() -> {
                AiTranslationSettings.setDisplayRetentionMode(AiTranslationSettings.DISPLAY_RETENTION_PROCESS);
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                LiveTranslation.selectRoom(73L);
            });
            fixture.bindPendingIncoming(modelA);
            fixture.await("room A completes before the visit to B", () -> fixture.incomingBody(sourceA).equals(translatedA));
            fixture.ui(() -> LiveTranslation.selectRoom(74L));
            fixture.bindPendingIncoming(modelB);
            fixture.await("room B completes before runtime stop", () -> fixture.incomingBody(sourceB).equals(translatedB));
            fixture.ui(() -> {
                LiveTranslation.stopRuntime();
                equal(0L, LiveTranslation.currentRoomId(), "runtime stop releases active room ownership");
                AiTranslationSettings.setDisplayRetentionMode(AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT);
                LiveTranslation.selectRoom(74L);
                Message rebound = modelB.reconstructed();
                fixture.setIncomingText(rebound);
                LiveTranslation.bindIncoming(activity.comment, rebound, sourceB, 74L);
                equal(translatedB, fixture.incomingBody(sourceB), "changing mode after runtime stop retains the last confirmed current room");
            });
            fixture.dispatcherBarrier();
            equal(1, responseB.requests.get(), "current room B is restored without another HTTP request");
            fixture.ui(() -> LiveTranslation.selectRoom(73L));
            fixture.bindPendingIncoming(modelA.reconstructed());
            fixture.await("return to room A makes a fresh request", () -> responseA.requests.get() == 2
                    && fixture.incomingBody(sourceA).equals(translatedA));
            equal(2, responseA.requests.get(), "old room A no longer survives room-exit retention");
            equal(1, responseB.requests.get(), "room B was only requested once");
        } finally {
            fixture.ui(() -> AiTranslationSettings.setDisplayRetentionMode(previous));
        }
    }

    void incomingUnknownRoomDoesNotRetainDetachedSuccess() throws Exception {
        String source = "A missing room identifier must not create globally reusable history.";
        String translated = "未知房间只供当前视图临时显示，离屏后不会保留成功历史。";
        Message model = new Message(source, 0, 5002);
        Response response = server.expect(source, translated, false);
        fixture.ui(() -> {
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
            LiveTranslation.selectRoom(0L);
        });
        fixture.bindPendingIncoming(model);
        fixture.await("unknown-room view receives its result", () -> fixture.incomingBody(source).equals(translated));
        fixture.ui(() -> {
            activity.comment.setVisibility(View.INVISIBLE);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            fixture.assertIncomingPresentation(source, null, 2);
        });
        fixture.ui(() -> {
            activity.comment.setVisibility(View.VISIBLE);
            Message rebound = model.reconstructed();
            fixture.setIncomingText(rebound);
            LiveTranslation.bindIncoming(activity.comment, rebound, source, 0L);
            fixture.assertIncomingPresentation(source, fixture.progressLabel(), 5);
        });
        fixture.await("unknown-room rebound makes a new request", () -> response.requests.get() == 2
                && fixture.incomingBody(source).equals(translated));
        equal(2, response.requests.get(), "unknown room is not retained under a shared zero room key");
    }

    void composerHistoryReusesBodyWithCurrentReplyPrefix() throws Exception {
        String body = "相同正文使用当前回复对象。";
        String translated = "Use the current reply recipient for the same body.";
        Response response = server.expect(body, translated, false);
        fixture.ui(() -> LiveTranslation.selectRoom(91L));
        ReplyMention first = fillReply("@Alice", body);
        clickTranslate();
        fixture.await("first reply is translated", () -> activity.composer.getText().toString().equals("@Alice " + translated));
        fixture.ui(() -> assertReply(first, "@Alice", translated));
        ReplyMention second = fillReply("@Bob Smith", body);
        clickTranslate();
        fixture.await("shared body uses the current recipient", () -> activity.composer.getText().toString().equals("@Bob Smith " + translated));
        fixture.ui(() -> assertReply(second, "@Bob Smith", translated));
        fixture.dispatcherBarrier();
        equal(1, response.requests.get(), "same-room composer body has one successful service request");
    }

    void composerNativeWatcherCancelsHistoryCommit() throws Exception {
        String body = "原生监听器在回填时退出房间。";
        String translated = "A native text watcher cancelled the room during replacement.";
        String mention = "@Watcher";
        String accepted = mention + " " + translated;
        Response response = server.expect(body, translated, false);
        AtomicBoolean interrupted = new AtomicBoolean();
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) {
                if (accepted.contentEquals(text) && interrupted.compareAndSet(false, true)) {
                    // The native watcher reenters lifecycle teardown from inside replace().
                    LiveTranslation.stopRuntime();
                }
            }
        };
        fixture.ui(() -> LiveTranslation.selectRoom(92L));
        fillReply(mention, body);
        fixture.ui(() -> activity.composer.addTextChangedListener(watcher));
        try {
            clickTranslate();
            fixture.await("native text watcher cancels during accepted replacement", () -> interrupted.get()
                    && activity.composer.getText().toString().equals(accepted));
            fixture.ui(() -> {
                equal(0L, LiveTranslation.currentRoomId(), "native watcher released room ownership");
                equal(accepted, activity.composer.getText().toString(), "cancellation does not roll back accepted native input");
                activity.composer.removeTextChangedListener(watcher);
                LiveTranslation.selectRoom(92L);
            });
            ReplyMention current = fillReply(mention, body);
            clickTranslate();
            fixture.await("current composer accepts its fresh translation", () -> activity.composer.getText().toString().equals(accepted));
            fixture.ui(() -> assertReply(current, mention, translated));
            equal(2, response.requests.get(), "completion cancelled by a native watcher was not committed to history");
        } finally {
            fixture.ui(() -> activity.composer.removeTextChangedListener(watcher));
        }
    }

    private ReplyMention fillReply(String mention, String body) throws Exception {
        ReplyMention span = new ReplyMention();
        fixture.ui(() -> {
            SpannableString source = new SpannableString(mention + " " + body);
            source.setSpan(span, 0, mention.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            activity.composer.setText(source);
            activity.composer.requestFocus();
            LiveTranslation.attachComposer(activity.composer);
            activity.composer.invalidate();
        });
        fixture.await("composer translation action is ready", () -> {
            TextView action = translateAction(activity.getWindow().getDecorView());
            return action != null && action.isShown() && action.isEnabled();
        });
        return span;
    }

    private void assertReply(ReplyMention span, String mention, String translated) {
        equal(mention + " " + translated, activity.composer.getText().toString(), "cached result keeps current reply prefix");
        equal(0, activity.composer.getText().getSpanStart(span), "current mention span starts at zero");
        equal(mention.length(), activity.composer.getText().getSpanEnd(span), "current mention span does not expand into body");
        equal(1, activity.composer.getText().getSpans(0, activity.composer.length(), ReplyMention.class).length, "only current mention remains");
    }

    void settingsTestTranslationBypassesBusinessHistory(AiTranslationSettings.Profile profile) throws Exception {
        String source = "A service test must bypass successful business history.";
        String business = "业务记录保留自己的完整成功译文。";
        Message model = new Message(source, 81, 5003);
        fixture.ui(() -> {
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
            LiveTranslation.selectRoom(81L);
        });
        Response initial = server.expect(source, business, false);
        fixture.bindPendingIncoming(model);
        fixture.await("business result is retained", () -> fixture.incomingBody(source).equals(business));
        Response firstTest = server.expectRetry(source, "服务测试甲。", false);
        equal("服务测试甲。", testTranslation(profile, source), "test does not read the business result");
        Response secondTest = server.expectRetry(source, "服务测试乙。", false);
        equal("服务测试乙。", testTranslation(profile, source), "each test accesses the service again");
        fixture.ui(() -> {
            LiveTranslation.stopRuntime();
            LiveTranslation.selectRoom(81L);
            Message rebound = model.reconstructed();
            fixture.setIncomingText(rebound);
            LiveTranslation.bindIncoming(activity.comment, rebound, source, 81L);
            equal(business, fixture.incomingBody(source), "test results never overwrite retained business history");
        });
        fixture.dispatcherBarrier();
        equal(1, initial.requests.get(), "business result requested once");
        equal(1, firstTest.requests.get(), "first test made one real loopback request");
        equal(1, secondTest.requests.get(), "second test made one real loopback request");
    }

    private String testTranslation(AiTranslationSettings.Profile profile, String source) throws Exception {
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<TranslationDispatcher.Cancelable> pending = new AtomicReference<>();
        fixture.ui(() -> pending.set(LiveTranslation.translateTest(profile, source,
                AiTranslationSettings.receiveLanguage(), (value, error) -> {
                    result.set(value);
                    failure.set(error);
                    completed.countDown();
                })));
        try {
            check(completed.await(WAIT_MS, TimeUnit.MILLISECONDS), "service test completes");
            check(failure.get() == null, "service test succeeds: " + failure.get());
            return result.get();
        } finally {
            fixture.ui(() -> { if (pending.get() != null) pending.get().cancel(); });
        }
    }

    private void clickTranslate() throws Exception {
        fixture.ui(() -> {
            TextView action = translateAction(activity.getWindow().getDecorView());
            check(action != null && action.isShown() && action.isEnabled(), "translate action is usable");
            check(action.performClick(), "translate action handles click");
        });
    }

    private TextView translateAction(View view) {
        String label = LiveTranslation.label(activity, "翻译", "Translate");
        if (view instanceof TextView && label.contentEquals(view.getContentDescription() == null
                ? "" : view.getContentDescription())) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                TextView action = translateAction(group.getChildAt(index));
                if (action != null) return action;
            }
        }
        return null;
    }

    private static final class ReplyMention extends CharacterStyle {
        @Override public void updateDrawState(TextPaint paint) { }
    }
}
