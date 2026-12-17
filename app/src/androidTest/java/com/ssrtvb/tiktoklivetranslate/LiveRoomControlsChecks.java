package com.ssrtvb.tiktoklivetranslate;

import android.app.Dialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation.*;

/** Real room-control dialogs and taps, with production translation through the loopback server. */
final class LiveRoomControlsChecks {
    private final LiveTranslationInstrumentation fixture;
    private final LiveTranslationTestActivity activity;

    LiveRoomControlsChecks(LiveTranslationInstrumentation fixture) {
        this.fixture = fixture;
        activity = fixture.activity;
    }

    void roomControlPausesWithoutChangingSavedSettings() throws Exception {
        LiveRoomControls controls = fixture.uiValue(() -> create(new Actions()));
        try {
            fixture.await("room control lays out a full touch target", () -> launcher(controls).getHeight() >= fixture.dp(44));
            fixture.ui(() -> {
                check(launcher(controls).isShown(), "room control is visible away from the composer");
                check(launcher(controls).getHeight() >= fixture.dp(44), "room control has a full touch target");
                launcher(controls).performClick();
                click(controls, label("暂停自动翻译", "Pause automatic translation"));
                check(LiveTranslation.incomingPaused(), "room action pauses incoming translation");
                check(AiTranslationSettings.receiveEnabled(), "pause leaves the saved automatic preference enabled");
                controls.onPreDraw();
                equal(label("已暂停", "Paused"), launcher(controls).getText().toString(), "launcher exposes the paused state");
                launcher(controls).performClick();
                click(controls, label("恢复自动翻译", "Resume automatic translation"));
                check(!LiveTranslation.incomingPaused(), "same room menu resumes automatic translation");
                check(AiTranslationSettings.receiveEnabled(), "resume preserves the saved automatic preference");
                activity.composer.requestFocus();
                controls.onPreDraw();
                equal(View.GONE, launcher(controls).getVisibility(), "room launcher does not cover the native composer");
            });
        } finally { fixture.ui(controls::remove); }
    }

    void roomControlTranslatesAndRetranslatesComment() throws Exception {
        String source = "Translate just this visible comment.";
        String first = "只翻译这条可见评论。";
        String replacement = "仅翻译当前选中的这条评论。";
        Message message = new Message(source);
        Response response = fixture.server.expect(source, first, false);
        fixture.ui(() -> {
            AiTranslationSettings.setReceiveEnabled(false);
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
            fixture.setIncomingText(message);
        });
        LiveRoomControls controls = fixture.uiValue(() -> create(new Actions() {
            @Override public List<LiveRoomControls.Comment> comments() {
                return Collections.singletonList(new LiveRoomControls.Comment(source,
                        LiveTranslation.hasAcceptedTranslation(activity.comment),
                        () -> activity.comment.isAttachedToWindow() && activity.comment.isShown(),
                        () -> LiveTranslation.translateComment(activity.comment, message, source,
                                LiveTranslation.currentRoomId(), null,
                                LiveTranslation.hasAcceptedTranslation(activity.comment))));
            }
        }));
        try {
            choose(controls, source);
            fixture.await("selected comment translates with automatic translation off", () -> fixture.incomingBody(source).equals(first));
            equal(1, response.requests.get(), "manual selection requests exactly once");
            check(!fixture.uiValue(AiTranslationSettings::receiveEnabled), "manual comment translation does not enable automatic translation");
            Response retried = fixture.server.expectRetry(source, replacement, true);
            choose(controls, source);
            try {
                check(retried.received.await(8000, java.util.concurrent.TimeUnit.MILLISECONDS), "retranslate bypasses the accepted result");
                fixture.ui(() -> equal(first, fixture.incomingBody(source), "previous translation stays while a replacement is pending"));
                retried.release.countDown();
                fixture.await("new success replaces the previous translation", () -> fixture.incomingBody(source).equals(replacement));
                equal(1, retried.requests.get(), "retranslate performs one new request");
            } finally { retried.release.countDown(); }
            fixture.ui(() -> equal(source, message.content, "room operations never rewrite the native model"));
        } finally { fixture.ui(controls::remove); }
    }

    void roomControlRejectsRecycledSelectionAndRemovesDialogs() throws Exception {
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicBoolean roomCurrent = new AtomicBoolean(true);
        AtomicInteger translated = new AtomicInteger();
        String source = "This selected comment is recycled before the action.";
        LiveRoomControls controls = fixture.uiValue(() -> create(new Actions() {
            @Override public boolean current() { return roomCurrent.get() && super.current(); }
            @Override public List<LiveRoomControls.Comment> comments() {
                return Collections.singletonList(new LiveRoomControls.Comment(source, false,
                        current::get, translated::incrementAndGet));
            }
        }));
        try {
            fixture.ui(() -> {
                launcher(controls).performClick();
                click(controls, label("翻译单条评论", "Translate a comment"));
                Dialog selection = dialog(controls);
                check(selection != null && selection.isShowing(), "comment picker is a real attached dialog");
                current.set(false);
                click(controls, source);
                equal(0, translated.get(), "recycled selection cannot translate a different row");
                check(!selection.isShowing(), "a stale action closes its selection dialog");
                launcher(controls).performClick();
                Dialog open = dialog(controls);
                check(open != null && open.isShowing(), "room menu can open again after a stale selection");
                roomCurrent.set(false);
                controls.onPreDraw();
                check(!open.isShowing(), "leaving the room dismisses its open menu");
                equal(View.GONE, launcher(controls).getVisibility(), "leaving the room hides its launcher");
                roomCurrent.set(true);
                controls.onPreDraw();
                launcher(controls).performClick();
                Dialog reopened = dialog(controls);
                check(reopened != null && reopened.isShowing(), "a current room can open its menu again");
                View launch = launcher(controls);
                controls.remove();
                check(!reopened.isShowing(), "removal dismisses the room dialog");
                check(launch.getParent() == null, "removal detaches the room control");
                controls.remove();
            });
        } finally { fixture.ui(controls::remove); }
    }

    private LiveRoomControls create(Actions actions) {
        activity.comment.setFocusableInTouchMode(true);
        activity.comment.requestFocus();
        LiveRoomControls result = LiveRoomControls.attach(activity, actions);
        check(result != null, "fixture offers a frame decor for room controls");
        return result;
    }

    private void choose(LiveRoomControls controls, String source) throws Exception {
        fixture.ui(() -> {
            launcher(controls).performClick();
            Dialog menu = dialog(controls);
            check(menu != null && menu.isShowing(), "room menu opens for a manual comment selection");
            check(find(menu.getWindow().getDecorView(), label("暂停自动翻译", "Pause automatic translation")) == null,
                    "manual translation menu does not expose automatic pause when automatic translation is off");
            click(controls, label("翻译单条评论", "Translate a comment"));
            click(controls, source);
        });
    }

    private class Actions implements LiveRoomControls.Actions {
        @Override public boolean current() { return LiveTranslation.currentRoomId() == 1; }
        @Override public boolean paused() { return LiveTranslation.incomingPaused(); }
        @Override public boolean automaticEnabled() { return AiTranslationSettings.receiveEnabled(); }
        @Override public void pause(boolean value) { LiveTranslation.setIncomingPaused(value); }
        @Override public List<LiveRoomControls.Comment> comments() { return Collections.emptyList(); }
    }

    private TextView launcher(LiveRoomControls controls) {
        return (TextView) value(controls, "launcher");
    }

    private Dialog dialog(LiveRoomControls controls) { return (Dialog) value(controls, "sheet"); }

    private Object value(Object source, String name) {
        try {
            Field field = source.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(source);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private void click(LiveRoomControls controls, String text) {
        Dialog dialog = dialog(controls);
        check(dialog != null && dialog.isShowing(), "room dialog is open before selecting " + text);
        View target = find(dialog.getWindow().getDecorView(), text);
        check(target != null, "room dialog exposes " + text);
        while (!target.isClickable() && target.getParent() instanceof View) target = (View) target.getParent();
        check(target.isClickable() && target.performClick(), "room action handles " + text);
    }

    private View find(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = find(group.getChildAt(index), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private String label(String chinese, String english) { return LiveTranslation.label(activity, chinese, english); }
}
