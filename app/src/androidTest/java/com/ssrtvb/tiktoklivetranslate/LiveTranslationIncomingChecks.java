package com.ssrtvb.tiktoklivetranslate;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.graphics.PointF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation.*;

/** Incoming copy actions, host introductions, and native pinned cards in the debug fixture. */
final class LiveTranslationIncomingChecks {
    private static final String CLIP_BEFORE_COPY = "LIVE test clipboard before touch";
    private static final long WAIT_MS = 8000;
    private final LiveTranslationInstrumentation fixture;
    private final LiveTranslationTestActivity activity;
    private final MockAiServer server;

    LiveTranslationIncomingChecks(LiveTranslationInstrumentation fixture) {
        this.fixture = fixture;
        activity = fixture.activity;
        server = fixture.server;
    }

    void withTestClipboard(CheckedRunnable test) throws Exception {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        ClipData previous = fixture.uiValue(clipboard::getPrimaryClip);
        try {
            fixture.ui(() -> clipboard.setPrimaryClip(ClipData.newPlainText("LIVE test", CLIP_BEFORE_COPY)));
            test.run();
        } finally {
            fixture.ui(() -> {
                if (previous != null) clipboard.setPrimaryClip(previous);
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip();
                else clipboard.setPrimaryClip(ClipData.newPlainText("", ""));
            });
        }
    }

    private void assertClipboard(String expected, String message) {
        ClipData clip = activity.getSystemService(ClipboardManager.class).getPrimaryClip();
        check(clip != null && clip.getItemCount() == 1
                && clip.getDescription().hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN), message);
        ClipData.Item item = clip.getItemAt(0);
        check(item.getText() != null && expected.contentEquals(item.getText()) && item.getHtmlText() == null, message);
    }

    void incomingCopyIconOnlyCopiesCompletedTranslation() throws Exception {
        String original = "Hello [thanks]";
        String translated = "你好 [thanks] 👋\n欢迎回来。";
        String draft = "Unsent draft";
        Message model = new Message(original);
        // The final SSE event only confirms success. No new characters arrive with it.
        Response stream = server.expectStream(original, translated, translated, true);
        NativeMovementMethod nativeMovement = new NativeMovementMethod();
        AtomicInteger clicks = new AtomicInteger();
        try {
            fixture.ui(() -> {
                fixture.selectStreamingTransport(true);
                activity.comment.setMovementMethod(nativeMovement);
                activity.comment.setOnClickListener(view -> clicks.incrementAndGet());
                activity.composer.setText(draft);
                activity.composer.setSelection(2, 5);
            });
            fixture.bindPendingIncoming(model);
            fixture.await("all stream text is visible before acceptance", () -> fixture.incomingBody(original).equals(translated));
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                equal(1L, stream.sent.getCount(), "provider still holds the completion event");
                fixture.assertCopyIcon(false);
                fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "preview keeps its native gesture");
                assertClipboard(CLIP_BEFORE_COPY, "a preview never copies");
            });
            stream.finishStream.countDown();
            fixture.await("acceptance adds the copy icon", () -> hasCopyIcon(activity.comment.getText()));
            fixture.waitForIdleSync();
            fixture.incomingScreenshot("incoming-copy-completed.png");
            fixture.ui(() -> {
                fixture.assertIncomingPresentation(original, translated, 5);
                int lastLetter = incomingText(activity.comment.getText()).length() - 1;
                fixture.dispatchCommentGesture(0, true, "nickname keeps its native gesture");
                fixture.dispatchCommentGesture("Alice: ".length(), true, "original keeps its native gesture");
                fixture.dispatchCommentGesture(lastLetter, true, "last translated character keeps its native gesture");
                assertClipboard(CLIP_BEFORE_COPY, "nickname, source and translation leave the clipboard intact");
            });
            fixture.waitForIdleSync();
            equal(4, clicks.get(), "all four native taps run the original click listener");
            int height = fixture.uiValue(activity.comment::getHeight);
            int haptics = fixture.uiValue(() -> activity.commentHaptics);
            fixture.ui(() -> {
                activity.denyClipboard = true;
                try {
                    fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "tap copy with clipboard access denied");
                } finally {
                    activity.denyClipboard = false;
                }
                assertClipboard(CLIP_BEFORE_COPY, "a failed copy leaves existing clipboard contents intact");
                equal(haptics, activity.commentHaptics, "failed copy has no success haptic");
            });
            TranslationBubble failure = fixture.awaitBubble(LiveTranslation.label(activity, "复制失败", "Couldn’t copy translation"));
            fixture.ui(() -> {
                fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "the copy icon handles a tap");
                check(!failure.isAttachedToWindow(), "success replaces the failure bubble");
                equal(haptics + 1, activity.commentHaptics, "successful copy gives one haptic");
                assertClipboard(translated, "copy preserves line breaks and emoji codes and omits native text and the icon");
                equal(8, nativeMovement.touches.get(), "native movement gets both events of each text tap, and no icon events");
                equal(draft, activity.composer.getText().toString(), "copy preserves the unsent draft");
                equal(2, activity.composer.getSelectionStart(), "copy preserves the selection start");
                equal(5, activity.composer.getSelectionEnd(), "copy preserves the selection end");
                equal(original, model.content, "copy preserves the native model");
                equal(1, stream.requests.get(), "copy reuses the displayed translation");
            });
            TranslationBubble copied = fixture.awaitCopyBubble();
            fixture.incomingScreenshot("incoming-copy-bubble.png");
            equal(4, clicks.get(), "tapping the icon never opens the native comment action");
            fixture.ui(() -> {
                equal(height, activity.comment.getHeight(), "copy feedback does not change the row height");
                fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "tap copy again");
                check(!copied.isAttachedToWindow(), "repeated taps replace the previous bubble");
            });
            TranslationBubble repeated = fixture.awaitCopyBubble();
            fixture.ui(() -> {
                LiveTranslation.finishRoom(true);
                check(!repeated.isAttachedToWindow(), "leaving the room removes copy feedback");
                check(activity.comment.getMovementMethod() == nativeMovement, "cleanup restores native movement");
                fixture.assertIncomingPresentation(original, null, 2);
            });
        } finally {
            stream.finishStream.countDown();
            fixture.ui(() -> {
                LiveTranslation.finishRoom(true);
                activity.comment.setOnClickListener(null);
                fixture.makeCommentPassive();
            });
        }
    }

    void incomingCopyRejectsInvalidGesturesAndRebinding() throws Exception {
        String original = "Tap to copy.";
        String translated = "点击复制。";
        Message first = new Message(original), replacement = new Message(original);
        Response response = server.expect(original, translated, false);
        fixture.ui(() -> {
            fixture.makeCommentPassive();
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
        });
        fixture.bindPendingIncoming(first);
        fixture.await("passive row completes", () -> fixture.incomingBody(original).equals(translated));
        fixture.waitForIdleSync();
        fixture.ui(() -> {
            fixture.assertIncomingPresentation(original, translated, 5);
            fixture.assertPassiveNativeCommentFlags();
            fixture.dispatchCommentGesture(0, false, "parent still handles the nickname");
            fixture.dispatchCommentGesture("Alice: ".length(), false, "parent still handles the source");
            int body = ("Alice: " + original + "\n").length();
            fixture.dispatchCommentGesture(body, false, "parent still handles the translation");
            int iconOffset = activity.comment.length() - 1;
            PointF icon = fixture.commentPosition(iconOffset);
            int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
            PointF away = new PointF(icon.x, icon.y - slop - 1);
            long now = SystemClock.uptimeMillis();
            check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, icon), "icon consumes down on a passive row");
            assertClipboard(CLIP_BEFORE_COPY, "down alone does not copy");
            fixture.commentEvent(now, 1, MotionEvent.ACTION_MOVE, away);
            fixture.commentEvent(now, 2, MotionEvent.ACTION_UP, icon);
            assertClipboard(CLIP_BEFORE_COPY, "a drag returning to the icon cannot copy");

            fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, icon);
            fixture.batchedCommentMove(now, away, icon);
            fixture.commentEvent(now, 3, MotionEvent.ACTION_UP, icon);
            assertClipboard(CLIP_BEFORE_COPY, "batched movement history cancels a returning drag");

            float left = activity.comment.getTotalPaddingLeft() - activity.comment.getScrollX();
            float firstEdge = left + activity.comment.getLayout().getPrimaryHorizontal(iconOffset - TranslationIcon.SUFFIX.length());
            PointF letter = new PointF(firstEdge - 1, icon.y);
            check(!fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, letter), "the last pixel of translated text belongs to the parent");
            fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, new PointF(firstEdge + 1, icon.y));

            float edge = left + activity.comment.getLayout().getPrimaryHorizontal(iconOffset);
            PointF inside = new PointF(edge + 1, icon.y), outside = new PointF(edge - 1, icon.y);
            check(inside.x - outside.x < slop, "crossing the edge stays below touch slop");
            check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, outside), "the adjacent retranslate icon handles the press");
            fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, inside);
            assertClipboard(CLIP_BEFORE_COPY, "sliding from retranslate to copy cannot copy");

            fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, outside);
            fixture.batchedCommentMove(now, inside, outside);
            fixture.commentEvent(now, 3, MotionEvent.ACTION_UP, outside);
            assertClipboard(CLIP_BEFORE_COPY, "crossing into copy and returning to retranslate cannot copy");

            check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, inside), "the inner edge belongs to the icon");
            fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, outside);
            assertClipboard(CLIP_BEFORE_COPY, "sliding from copy to retranslate cannot copy");

            fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, inside);
            fixture.commentEvent(now, 1, MotionEvent.ACTION_MOVE, outside);
            fixture.commentEvent(now, 2, MotionEvent.ACTION_UP, inside);
            assertClipboard(CLIP_BEFORE_COPY, "crossing the edge cancels even a short returning gesture");

            fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, inside);
            fixture.batchedCommentMove(now, outside, inside);
            fixture.commentEvent(now, 3, MotionEvent.ACTION_UP, inside);
            assertClipboard(CLIP_BEFORE_COPY, "crossing the edge in movement history also cancels");

            fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, icon);
            fixture.secondFingerTap(now, icon);
            fixture.commentEvent(now, 3, MotionEvent.ACTION_UP, icon);
            assertClipboard(CLIP_BEFORE_COPY, "lifting the second finger cannot rearm copy");

            fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, icon);
            fixture.commentEvent(now, ViewConfiguration.getLongPressTimeout() + 1, MotionEvent.ACTION_UP, icon);
            assertClipboard(CLIP_BEFORE_COPY, "a long press cannot copy");

            fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, icon);
            fixture.commentEvent(now, 1, MotionEvent.ACTION_CANCEL, icon);
            fixture.commentEvent(now, 2, MotionEvent.ACTION_UP, icon);
            assertClipboard(CLIP_BEFORE_COPY, "a cancelled gesture cannot copy");
        });
        fixture.dispatcherBarrier();
        equal(1, response.requests.get(), "no invalid gesture starts a retranslation");
        fixture.ui(() -> {
            PointF icon = fixture.commentPosition(activity.comment.length() - 1);
            long now = SystemClock.uptimeMillis();
            CharSequence previous = activity.comment.getText();
            check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, icon), "press starts on the current text");
            activity.comment.setText(new SpannableString(previous), TextView.BufferType.SPANNABLE);
            check(activity.comment.getText() != previous, "the row replaces its text buffer");
            fixture.assertIncomingPresentation(original, translated, 5);
            fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, icon);
            assertClipboard(CLIP_BEFORE_COPY, "even identical replacement text with the same icon cancels copy");

            // Rebind to a different ID with identical content and an immediately cached result.
            check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, icon), "press starts on the old binding");
            fixture.setIncomingText(replacement);
            LiveTranslation.bindIncoming(activity.comment, replacement, replacement.content);
            fixture.assertIncomingPresentation(original, translated, 5);
            fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, icon);
            assertClipboard(CLIP_BEFORE_COPY, "a recycled row cannot complete another message's gesture");
        });
        fixture.waitForIdleSync();
        fixture.ui(() -> {
            PointF icon = fixture.commentPosition(activity.comment.length() - 1);
            long now = SystemClock.uptimeMillis();
            check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, icon), "a fresh tap starts on the new binding");
            fixture.batchedCommentMove(now, new PointF(icon.x + 1, icon.y), icon);
            check(fixture.commentEvent(now, 3, MotionEvent.ACTION_UP, icon), "small movements inside the icon allow a tap");
            assertClipboard(translated, "only the new gesture copies the cached translation");
            fixture.assertPassiveNativeCommentFlags();
            equal(1, response.requests.get(), "recycling and touching the icon reuse the accepted result");
            equal(first.content, replacement.content, "the two native messages retain the same source text");
        });
        NativeMovementMethod later = new NativeMovementMethod();
        try {
            fixture.ui(() -> {
                activity.comment.setMovementMethod(later);
                activity.comment.setClickable(false);
                activity.comment.setLongClickable(true);
                activity.comment.setFocusableInTouchMode(true);
                activity.comment.setFocusable(true);
                LiveTranslation.bindIncoming(activity.comment, replacement, original);
                fixture.assertIncomingPresentation(original, translated, 5);
                fixture.dispatchCommentGesture(0, true, "a partial refresh uses the latest native movement");
                activity.getSystemService(ClipboardManager.class).setPrimaryClip(
                        ClipData.newPlainText("LIVE test", CLIP_BEFORE_COPY));
                fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "copy survives a native movement refresh");
                assertClipboard(translated, "the refreshed action copies the accepted translation");
                equal(2, later.touches.get(), "the latest native movement handles only the text tap");
                LiveTranslation.finishRoom(true);
                check(activity.comment.getMovementMethod() == later, "cleanup restores the latest native movement");
                check(!activity.comment.isClickable() && activity.comment.isLongClickable()
                        && activity.comment.isFocusable() && activity.comment.isFocusableInTouchMode(),
                        "cleanup restores the latest native touch and focus flags");
                equal(1, response.requests.get(), "refreshing native movement does not request another translation");
            });
        } finally {
            fixture.ui(() -> {
                LiveTranslation.finishRoom(true);
                fixture.makeCommentPassive();
            });
        }
    }

    void incomingHostIntroUsesSharedChatBinder() throws Exception {
        class SharedChatRow { RoomItem LJIL; }
        Method holdsMessage = LiveTranslationHooks.class.getDeclaredMethod(
                "holdsMessage", Class.class, Class.class);
        holdsMessage.setAccessible(true);
        check(Boolean.TRUE.equals(holdsMessage.invoke(null, SharedChatRow.class, Message.class)),
                "shared chat binder accepts a row declared with the common message type");
        class ChatRow { Object LJIL; }
        ChatRow row = new ChatRow();
        Object[] args = {0, row, Collections.emptyList()};
        Object holder = new Object() { final Message previous = new Message("Previous comment"); };
        check(LiveTranslationHooks.chatModel(args, holder, Message.class) == null,
                "empty chat binding must not pick up a previous comment");
        row.LJIL = new RoomItem() { final String content = "Unrelated system notice"; };
        check(LiveTranslationHooks.chatModel(args, holder, Message.class) == null,
                "unrelated rows ignore the previous chat left in a recycled holder");
        row.LJIL = new Object() { final String content = "I play guitar here every Friday."; };
        check(LiveTranslationHooks.chatModel(args, holder, Message.class) == null,
                "an unrelated introduction class is not inferred from its content");
        com.bytedance.android.livesdk.model.message.LiveIntroMessage lateIntro =
                new com.bytedance.android.livesdk.model.message.LiveIntroMessage("I play guitar here every Friday.");
        row.LJIL = lateIntro;
        Object lateModel = LiveTranslationHooks.chatModel(args, holder, Message.class);
        check(lateModel == lateIntro, "shared chat binder returns the current host introduction");
        check(lateModel.getClass().getName().equals("com.bytedance.android.livesdk.model.message.LiveIntroMessage"),
                "the introduction is resolved from its host class name");
        String original = LiveTranslationHooks.content(lateModel);
        equal(lateIntro.content, original, "late introduction supplies its own content");
        String translated = "我每周五都在这里弹吉他。";
        Response response = server.expect(original, translated, false);
        fixture.ui(() -> {
            fixture.setIncomingText(new Message(original));
            LiveTranslation.bindIncoming(activity.comment, lateModel, original, 1L);
        });
        fixture.await("host introduction translation", () -> fixture.incomingBody(original).equals(translated));
        fixture.await("host introduction is complete", () -> hasCopyIcon(activity.comment.getText()));
        fixture.incomingScreenshot("incoming-host-intro.png");
        fixture.ui(() -> {
            fixture.assertIncomingPresentation(original, translated, 5);
            AiTranslationSettings.setReceiveEnabled(false);
            fixture.assertIncomingPresentation(original, null, 2);
            LiveTranslation.bindIncoming(activity.comment, lateModel, original, 1L);
            fixture.assertManualTranslationAvailable(original);
        });
        equal(1, response.requests.get(), "disabled introduction stays native on rebind");
    }

    void incomingUnrelatedChatRowRejectsLateTranslation() throws Exception {
        Message chat = new Message("The same native text now belongs to an announcement.");
        Response response = server.expect(chat.content, "这行现在属于系统公告。", true);
        ChatRoom room = fixture.uiValue(ChatRoom::new);
        try {
            ChatHolder holder = fixture.uiValue(() -> room.holder(chat));
            fixture.ui(() -> holder.bind(chat));
            check(response.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "the previous chat is in flight");
            fixture.ui(() -> {
                holder.body.setText(chat.content);
                holder.bind(new Object() { final String content = chat.content; });
            });
            response.release.countDown();
            check(response.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "the previous chat response arrives late");
            fixture.dispatcherBarrier();
            fixture.ui(() -> {
                equal(chat.content, holder.body.getText().toString(),
                        "an unrelated row with identical native text rejects the previous result");
                check(holder.body.getMovementMethod() == null, "the announcement has no stale copy action");
                LiveTranslationHooks.refreshVisible();
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                equal(chat.content, holder.body.getText().toString(),
                        "a later visibility refresh cannot translate the announcement as the previous chat");
                equal(1, response.requests.get(), "the unrelated row does not request another translation");
            });
        } finally {
            response.release.countDown();
            fixture.ui(room::close);
        }
    }

    void incomingReplacedChatBodyRejectsLateTranslation() throws Exception {
        Message old = new Message("This attached body no longer belongs to the chat holder.");
        Message current = new Message("The replacement body receives the next chat.");
        String translated = "新评论显示在替换后的正文里。";
        Response previous = server.expect(old.content, "旧正文不应显示译文。", true);
        Response replacement = server.expect(current.content, translated, true);
        ChatRoom room = fixture.uiValue(ChatRoom::new);
        try {
            ChatHolder holder = fixture.uiValue(() -> room.holder(old));
            TextView oldBody = holder.body;
            fixture.ui(() -> holder.bind(old));
            check(previous.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "the old body is in flight");
            fixture.ui(() -> {
                oldBody.setText(old.content);
                holder.body = room.body(current.content);
                holder.bind(current);
            });
            previous.release.countDown();
            check(previous.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "the replaced body's response arrives late");
            check(replacement.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "the current body starts its own request");
            fixture.ui(() -> equal(old.content, oldBody.getText().toString(),
                    "replacing only the holder's body releases its attached previous view"));
            replacement.release.countDown();
            fixture.dispatcherBarrier();
            fixture.await("the replacement body translates", () ->
                    incomingText(holder.body.getText()).equals(current.content + "\n" + translated)
                    && hasCopyIcon(holder.body.getText()));
            fixture.ui(() -> {
                LiveTranslationHooks.refreshVisible();
                equal(old.content, oldBody.getText().toString(), "the old view stays native after a visibility refresh");
                check(oldBody.getMovementMethod() == null, "the old view keeps its native movement");
                equal(1, previous.requests.get(), "the old body does not request again");
                equal(1, replacement.requests.get(), "the replacement retains its accepted translation");
            });
        } finally {
            previous.release.countDown();
            replacement.release.countDown();
            fixture.ui(room::close);
        }
    }

    private static final class ChatItem { Object LJIL; }

    private final class ChatHolder {
        TextView body;
        final Message previous;
        final ChatItem item = new ChatItem();

        ChatHolder(TextView body, Message previous) { this.body = body; this.previous = previous; }
        void bind(Object message) {
            item.LJIL = message;
            LiveTranslationHooks.bindChatRow(this, new Object[]{0, item, Collections.emptyList()}, Message.class);
        }
    }

    /** Uses the host's normal context/room gates with Views in the real fixture window. */
    private final class ChatRoom {
        final List<TextView> views = new ArrayList<>();
        final List<ChatHolder> holders = new ArrayList<>();
        final Activity owner = new com.ss.android.ugc.aweme.live.LivePlayActivity(activity);
        final Field active = hookField("active"), resumed = hookField("roomResumed"), installed = hookField("installed");
        final Object previousActive = active.get(null);
        final boolean previousResumed = resumed.getBoolean(null), previousInstalled = installed.getBoolean(null);
        final LiveTranslationRoomHistory history = roomHistory();
        final Field activeRoom = historyField("activeRoomId"), lastRoom = historyField("lastConfirmedRoomId");
        final long previousRoom = activeRoom.getLong(history), previousLastRoom = lastRoom.getLong(history);

        ChatRoom() throws Exception {
            active.set(null, new WeakReference<>(owner));
            resumed.setBoolean(null, true);
            installed.setBoolean(null, true);
            history.selectRoom(1L, false);
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
        }

        TextView body(String original) {
            TextView text = new TextView(owner);
            text.setText(original);
            text.setTextSize(18);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            params.topMargin = fixture.dp(64 + views.size() * 88);
            activity.content.addView(text, params);
            views.add(text);
            return text;
        }

        ChatHolder holder(Message chat) {
            ChatHolder holder = new ChatHolder(body(chat.content), chat);
            holders.add(holder);
            return holder;
        }

        void close() throws Exception {
            try {
                for (ChatHolder holder : holders) holder.bind(null);
                for (TextView view : views) {
                    LiveTranslation.unbindIncoming(view);
                    activity.content.removeView(view);
                }
            } finally {
                active.set(null, previousActive);
                resumed.setBoolean(null, previousResumed);
                installed.setBoolean(null, previousInstalled);
                activeRoom.setLong(history, previousRoom);
                lastRoom.setLong(history, previousLastRoom);
            }
        }
    }

    private static Field hookField(String name) throws Exception {
        Field field = LiveTranslationHooks.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Field historyField(String name) throws Exception {
        Field field = LiveTranslationRoomHistory.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static LiveTranslationRoomHistory roomHistory() throws Exception {
        Field field = LiveTranslation.class.getDeclaredField("ROOM_HISTORY");
        field.setAccessible(true);
        return (LiveTranslationRoomHistory) field.get(null);
    }

    void incomingLongCommentKeepsManualActionReachable() throws Exception {
        String original = "The first line is long enough to reach the native line limit.\n"
                + "The second line keeps going so the inline action cannot fit anywhere on either of the "
                + "two visible lines and must wrap beyond the native line limit even though the original "
                + "comment itself exactly fills its allowed preview.";
        String translated = "第一行已经达到原生行数限制。\n"
                + "第二行继续向后延伸，使行内操作无法放进这两行可见区域，并被迫换到原生行数限制之外。";
        boolean previousReceive = fixture.uiValue(AiTranslationSettings::receiveEnabled);
        boolean previousAnimated = fixture.uiValue(AiTranslationSettings::animatedTranslationEnabled);
        Message chat = new Message(original);
        Response response = server.expect(original, translated, false);
        try {
            fixture.ui(() -> {
                AiTranslationSettings.setReceiveEnabled(false);
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                activity.comment.setMaxLines(2);
                fixture.setIncomingText(chat);
                LiveTranslation.bindIncoming(activity.comment, chat, original);
            });
            fixture.await("a long untranslated comment exposes its inline action",
                    () -> activity.comment.getText() instanceof Spanned
                            && ((Spanned) activity.comment.getText())
                            .getSpans(0, activity.comment.length(), TranslationIcon.Translate.class).length == 1);
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                check(activity.comment.getMaxLines() > 2,
                        "the action expands the truncated row until it is reachable");
                int icon = activity.comment.length() - 1;
                check(activity.comment.getLayout() != null
                                && activity.comment.getLayout().getLineForOffset(icon)
                                < activity.comment.getMaxLines(),
                        "the manual action occupies a visible text line");
                activity.comment.setMaxLines(2);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                activity.comment.getViewTreeObserver().dispatchOnPreDraw();
                check(activity.comment.getMaxLines() > 2,
                        "a native reset of maxLines cannot strand a previously expanded action");
                int icon = activity.comment.length() - 1;
                check(activity.comment.getLayout() != null
                                && activity.comment.getLayout().getLineForOffset(icon)
                                < activity.comment.getMaxLines(),
                        "the action remains visible after the native row allowance is reset");
                fixture.dispatchCommentGesture(icon, true,
                        "the row-end translate icon accepts a real touch when it was clipped by maxLines");
            });
            String expected = original + "\n" + translated;
            fixture.await("the long comment translates from its inline action", () ->
                    incomingText(activity.comment.getText()).equals("Alice: " + expected)
                            && hasCopyIcon(activity.comment.getText()));
            fixture.ui(() -> {
                equal(1, response.requests.get(), "the inline action translates the long comment once");
                check(activity.comment.getMaxLines() > 2,
                        "the completed translation keeps its expanded line allowance");
                LiveTranslation.unbindIncoming(activity.comment);
                equal("Alice: " + original, activity.comment.getText().toString(),
                        "cleanup restores the long original comment");
                equal(2, activity.comment.getMaxLines(),
                        "cleanup restores the original native line limit");
            });
        } finally {
            response.release.countDown();
            fixture.ui(() -> {
                AiTranslationSettings.setReceiveEnabled(previousReceive);
                AiTranslationSettings.setAnimatedTranslationEnabled(previousAnimated);
                LiveTranslation.unbindIncoming(activity.comment);
                activity.comment.setMaxLines(2);
            });
        }
    }

    void incomingPinnedCommentSharesTranslationAcrossFolds() throws Exception {
        Message chat = new Message("Please send your song requests before the last set.");
        String partial = "请在最后一场";
        String translated = "请在最后一场演出前点歌。";
        String previousColor = fixture.uiValue(AiTranslationSettings::translationColor);
        Response response = server.expectStream(chat.content, partial, translated, true, true);
        fixture.ui(() -> fixture.selectStreamingTransport(true));
        fixture.bindPendingIncoming(chat);
        PinHolder holder = fixture.uiValue(() -> new PinHolder(chat));
        PinHolder expanded = fixture.uiValue(() -> new PinHolder(chat, 320));
        PinHolder folded = fixture.uiValue(() -> new PinHolder(chat, 440));
        PinBody body = holder.body;
        try {
            fixture.ui(() -> {
                body.setText("Please send…");
                holder.bind();
                expanded.body.manualFold(false);
                expanded.bind();
                folded.body.manualFold(true);
                folded.bind();
            });
            fixture.await("folded and manual pins join pending chat", () ->
                    body.getOriginText().toString().endsWith(fixture.progressLabel())
                    && expanded.body.getOriginText().toString().endsWith(fixture.progressLabel())
                    && folded.body.getOriginText().toString().endsWith(fixture.progressLabel()));
            fixture.ui(() -> {
                body.setText("Please send…");
                body.getViewTreeObserver().dispatchOnPreDraw();
                expanded.body.assertManualFold(false, "pending");
                folded.body.assertExpandedStatus(chat.content + "\n" + fixture.progressLabel(), "pending");
            });
            response.release.countDown();
            fixture.await("all pins expose the stream preview", () ->
                    incomingText(body.getOriginText()).equals(chat.content + "\n" + partial)
                    && incomingText(expanded.body.getOriginText()).equals(chat.content + "\n" + partial)
                    && incomingText(folded.body.getOriginText()).equals(chat.content + "\n" + partial));
            fixture.ui(() -> {
                expanded.body.assertManualFold(false, "stream preview");
                folded.body.assertExpandedStatus(chat.content + "\n" + partial, "stream preview");
                AiTranslationSettings.setTranslationColor("#6A4E9B");
                expanded.body.assertManualFold(false, "preview color change");
                folded.body.assertExpandedStatus(chat.content + "\n" + partial, "preview color change");
            });
            response.finishStream.countDown();
            String expected = chat.content + "\n" + translated;
            fixture.await("chat and all pins finish", () -> fixture.incomingBody(chat.content).equals(translated)
                    && incomingText(body.getOriginText()).equals(expected)
                    && hasCopyIcon(body.getOriginText())
                    && incomingText(expanded.body.getOriginText()).equals(expected)
                    && hasCopyIcon(expanded.body.getOriginText())
                    && incomingText(folded.body.getOriginText()).equals(expected)
                    && hasCopyIcon(folded.body.getOriginText()));
            fixture.ui(() -> {
                fixture.assertIncomingPresentation(chat.content, translated, 5);
                body.assertExpanded(expected);
                expanded.body.assertManualFold(false, "completed translation");
                folded.body.assertExpanded(expected);
                folded.body.manualFold(true);
                AiTranslationSettings.setTranslationColor("#3B7857");
                expanded.body.assertManualFold(false, "completed color change");
                folded.body.assertManualFold(true, "completed color change preserves the user's collapse");
                body.setText("Please send…");
                body.setMovementMethod(null);
                holder.bind(); // A partial refresh leaves the native origin intact.
                equal("Please send…", body.getText().toString(), "partial refresh respects the folded card");
                body.expand();
            });
            fixture.waitForIdleSync();
            fixture.incomingScreenshot("incoming-pinned-expanded.png");
            fixture.ui(() -> {
                body.assertExpanded(expected);
                fixture.dispatchCommentGesture(body, body.getOriginText().length() - 1, true, "expanded pin accepts an icon tap");
                assertClipboard(translated, "a refreshed pin copies only its translation, without the native suffix");
                equal(1, response.requests.get(), "chat and pinned card share one request across rebinds");
                AiTranslationSettings.setReceiveEnabled(false);
                equal(chat.content, body.getOriginText().toString(), "disable restores the full native pin");
                equal(chat.content + body.getSuffix(), body.getText().toString(), "disable preserves the pin suffix");
                check(body.getAutoExpand(), "disable restores native expansion behavior");
                check(body.getMovementMethod() == null, "disable restores the latest native gesture handler");
                equal(chat.content, expanded.body.getOriginText().toString(), "disable restores the manually expanded origin");
                equal(chat.content, folded.body.getOriginText().toString(), "disable restores the manually folded origin");
                expanded.body.assertManualFold(false, "disabled translation");
                folded.body.assertManualFold(true, "disabled translation");
            });
        } finally {
            response.release.countDown();
            response.finishStream.countDown();
            fixture.ui(() -> {
                activity.content.removeView(body);
                activity.content.removeView(expanded.body);
                activity.content.removeView(folded.body);
                AiTranslationSettings.setTranslationColor(previousColor);
            });
        }
    }

    void incomingPinnedCommentRejectsLateResults() throws Exception {
        Message withdrawn = new Message("This request was taken down.");
        String previousColor = fixture.uiValue(AiTranslationSettings::translationColor);
        Response first = server.expect(withdrawn.content, "这条点歌已撤下。", true);
        PinHolder holder = fixture.uiValue(() -> new PinHolder(withdrawn));
        PinBody body = holder.body;
        try {
            fixture.ui(holder::bind);
            check(first.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "withdrawn pin was in flight");
            fixture.ui(() -> {
                holder.LLJJJIL.LJFF = true;
                check(LivePinnedComment.from(holder, holder.LLJJJIL, Message.class) == null, "removed pin is ignored");
                holder.LLJJJIL.LJFF = false;
                holder.LLJJJIL.LJIIL = true;
                body.getViewTreeObserver().dispatchOnPreDraw();
            });
            first.release.countDown();
            check(first.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "withdrawn pin response arrived late");
            fixture.dispatcherBarrier();
            Message old = new Message("The old pin is about to be replaced.");
            Response second = server.expect(old.content, "即将更换置顶。", true);
            fixture.ui(() -> {
                equal(withdrawn.content, body.getOriginText().toString(), "late reply leaves the withdrawn pin native");
                holder.show(old);
                holder.bind();
            });
            check(second.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "old pin was in flight");
            Message replacement = new Message("The next song is a duet.");
            String translated = "下一首是二重唱。";
            Response current = server.expect(replacement.content, translated, true);
            fixture.ui(() -> {
                holder.show(replacement);
                holder.bind();
            });
            second.release.countDown();
            check(second.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "replaced pin response arrived late");
            check(current.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "replacement follows the old request");
            fixture.ui(() -> equal(replacement.content + "\n" + fixture.progressLabel(), body.getOriginText().toString(),
                    "old result cannot overwrite the replacement's pending state"));
            current.release.countDown();
            String expected = replacement.content + "\n" + translated;
            fixture.await("replacement translation", () -> incomingText(body.getOriginText()).equals(expected));
            fixture.ui(() -> {
                body.assertExpanded(expected);
                body.failNextOriginUpdate = true;
                AiTranslationSettings.setTranslationColor(previousColor.equals("#A35C28") ? "#2B6D83" : "#A35C28");
                equal(replacement.content, body.getOriginText().toString(),
                        "a failed native setter restores the previous decorated origin to native text");
                equal(replacement.content + body.getSuffix(), body.getText().toString(),
                        "failed rendering preserves the native pin suffix");
                check(body.getMovementMethod() == null, "failed rendering removes the stale copy action");
                equal(1, current.requests.get(), "failed native rendering does not submit another request");
                LivePinnedComment binding = LivePinnedComment.from(holder, holder.LLJJJIL, Message.class);
                holder.currentBody = new PinBody(activity);
                check(!binding.current(), "replacing only the native body invalidates the old translation binding");
                holder.currentBody = body;
                LiveTranslation.unbindIncoming(body);
                equal(replacement.content, body.getOriginText().toString(), "unbinding restores the latest message");
            });
        } finally {
            fixture.ui(() -> {
                activity.content.removeView(body);
                AiTranslationSettings.setTranslationColor(previousColor);
            });
        }
    }

    void incomingPinnedCommentShowsLongTranslation() throws Exception {
        String source = "First line\nSecond line\nThird line\nFourth line\nLast line";
        String translated = "这条译文不能被置顶卡片的展开行数上限截掉。";
        Message chat = new Message(source);
        server.expect(source, translated, false);
        PinHolder holder = fixture.uiValue(() -> new PinHolder(chat));
        try {
            fixture.ui(() -> {
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                holder.bind();
            });
            fixture.await("the full pin is visible after native expanded-text truncation", () ->
                    incomingText(holder.body.getText()).contains(translated) && hasCopyIcon(holder.body.getOriginText())
                            && !holder.body.isLayoutRequested());
            fixture.ui(() -> {
                holder.body.measureNative();
                holder.body.assertExpanded(source + "\n" + translated);
                LiveTranslation.unbindIncoming(holder.body);
                equal(5, holder.body.LLLLLL, "cleanup restores the native expanded limit");
                equal(source, holder.body.getOriginText().toString(), "cleanup restores the long original");
            });
        } finally {
            fixture.ui(() -> activity.content.removeView(holder.body));
        }
    }

    void incomingPinnedCommentRebindKeepsNativeTimer() throws Exception {
        boolean previousReceive = fixture.uiValue(AiTranslationSettings::receiveEnabled);
        Message old = new Message("Old request in an open pin");
        Response pending = server.expect(old.content, "之前的置顶", true);
        PinHolder holder = fixture.uiValue(() -> new PinHolder(old));
        try {
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                AiTranslationSettings.setReceiveEnabled(true);
                holder.body.armMeasureListener();
                holder.bind();
                holder.body.measureNative();
                holder.body.getViewTreeObserver().dispatchOnPreDraw();
                holder.show(new Message("A new message now owns the same holder"));
                holder.body.armMeasureListener();
                holder.body.foldHandler.postDelayed(holder.body.foldTask, 1800);
                LiveTranslation.unbindIncoming(holder.body);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                check(holder.body.hasPendingFold(), "old pin cleanup cannot cancel the next message's timer");
                equal("A new message now owns the same holder", holder.body.getOriginText().toString(),
                        "old pin cleanup leaves the replacement's origin intact");
            });
        } finally {
            pending.release.countDown();
            fixture.ui(() -> {
                holder.body.clearFoldTasks();
                activity.content.removeView(holder.body);
                AiTranslationSettings.setReceiveEnabled(previousReceive);
            });
        }
    }

    void incomingPinnedCommentMatchesCurrentNativeBody() throws Exception {
        Message chat = new Message("Play the song [star] please");
        String rendered = "Play the song ★ please";
        String translated = "请播放这首歌。";
        Response response = server.expect(chat.content, translated, false);
        PinHolder holder = fixture.uiValue(() -> new PinHolder(chat, "The previous pinned card."));
        try {
            fixture.ui(() -> {
                holder.bind();
                check(!LiveTranslation.hasAcceptedTranslation(holder.body), "an unrelated rendered pin is ignored");
                equal("The previous pinned card.", holder.body.getOriginText().toString(),
                        "no pending status is attached to an unrelated body");
                holder.body.setOriginText(rendered);
                holder.body.setAutoExpand(true);
                holder.bind();
                check(!LiveTranslation.hasAcceptedTranslation(holder.body), "a stale presentation model is ignored");
                equal(rendered, holder.body.getOriginText().toString(), "no pending status on a stale presentation");
                holder.LLJLIL.content = rendered;
                holder.bind();
            });
            fixture.await("the current pin translates its original chat even when the native body differs", () ->
                    incomingText(holder.body.getOriginText()).equals(rendered + "\n" + translated)
                            && hasCopyIcon(holder.body.getOriginText()));
            fixture.ui(() -> {
                equal(1, response.requests.get(), "the matched native body triggers one request");
                LiveTranslation.unbindIncoming(holder.body);
                equal(rendered, holder.body.getOriginText().toString(), "restores the host's rendered original");
            });
        } finally {
            fixture.ui(() -> activity.content.removeView(holder.body));
        }
    }

    void incomingPinnedCommentMatchesRenderedPlaceholder() throws Exception {
        String source = "Pick\ufffca song for us.";
        String rendered = "Pick a song for us.";
        String translated = "给我们点一首歌吧。";
        Message chat = new Message(source);
        Response response = server.expect(source, translated, false);
        PinHolder holder = fixture.uiValue(() -> new PinHolder(chat, "A different song request."));
        try {
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                holder.bind();
            });
            fixture.dispatcherBarrier();
            equal(0, response.requests.get(), "a mismatched pin remains ineligible despite a model placeholder");
            fixture.ui(() -> {
                holder.show(chat, rendered);
                holder.bind();
            });
            String expected = rendered + "\n" + translated;
            fixture.await("the pin translates when the host replaces a placeholder with a space", () ->
                    incomingText(holder.body.getOriginText()).equals(expected) && hasCopyIcon(holder.body.getOriginText()));
            fixture.ui(() -> {
                holder.body.assertExpanded(expected);
                equal(source, chat.content, "the request keeps the model's original placeholder");
                equal(1, response.requests.get(), "only the matching body requests a translation");
                LiveTranslation.unbindIncoming(holder.body);
                equal(rendered, holder.body.getOriginText().toString(), "cleanup restores the host's normalized text");
                equal(rendered + holder.body.getSuffix(), holder.body.getText().toString(), "cleanup preserves the host's suffix");
            });
        } finally {
            fixture.ui(() -> activity.content.removeView(holder.body));
        }
    }

    void incomingPinnedCommentShowsTranslationAfterAutoCollapse() throws Exception {
        String source = "A collapsed song request should still show its translation.";
        String translated = "已收起的点歌评论也应显示译文。";
        Message chat = new Message(source);
        server.expect(source, translated, false);
        PinHolder holder = fixture.uiValue(() -> new PinHolder(chat));
        int[] nativeCalls = new int[1];
        int[] nativeUiUpdates = new int[1];
        try {
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                holder.body.foldedLines = 1;
                holder.body.autoCollapse();
                nativeCalls[0] = holder.body.nativeMeasureCalls;
                nativeUiUpdates[0] = holder.body.nativeFoldUiUpdates;
                holder.body.armMeasureListener();
                holder.bind();
            });
            fixture.await("a pin collapsed before translation receives its translation",
                    () -> incomingText(holder.body.getText()).contains(translated));
            fixture.ui(() -> holder.body.measureNative());
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                check(holder.body.getAutoExpand(), "translation temporarily expands a collapsed pin");
                equal(nativeCalls[0] + 1, holder.body.nativeMeasureCalls,
                        "the native one-shot measure listener runs once for its fold-control update");
                equal(nativeUiUpdates[0] + 1, holder.body.nativeFoldUiUpdates,
                        "the preserved native UI pass updates the fold control");
                check(holder.body.nativeFoldArrowExpanded,
                        "the native fold arrow follows the temporarily expanded translation");
                check(holder.body.foldModel.LIZJ,
                        "the deferred cancellation restores the native model fold state");
                equal(source + "\n" + translated + TranslationIcon.SUFFIX + TranslationIcon.SUFFIX,
                        holder.body.getOriginText().toString(), "the completed origin owns both inline actions");
                assertIcons((Spanned) holder.body.getOriginText(),
                        TranslationIcon.Retranslate.class, TranslationCopyIcon.class);
                equal(source + "\n" + translated + TranslationIcon.SUFFIX + TranslationIcon.SUFFIX
                                + holder.body.getSuffix(), holder.body.getText().toString(),
                        "the collapsed native preview does not hide the translation");
                LiveTranslation.unbindIncoming(holder.body);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> holder.body.measureNative());
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                equal(nativeCalls[0] + 2, holder.body.nativeMeasureCalls,
                        "cleanup hands the one-shot measure listener back for one native UI refresh");
                equal(nativeUiUpdates[0] + 2, holder.body.nativeFoldUiUpdates,
                        "the restored binding refreshes its fold control");
                check(!holder.body.nativeFoldArrowExpanded,
                        "cleanup restores the native collapsed-arrow icon");
                check(!holder.body.getAutoExpand(), "cleanup restores the pin's collapsed mode");
                equal(PinBody.FOLDED_TEXT + " · Pinned", holder.body.getText().toString(),
                        "cleanup restores the native collapsed preview");
                equal(source, holder.body.getOriginText().toString(), "cleanup restores the original pin text");
                check(holder.body.foldModel.LIZJ,
                        "the model fold state remains unchanged through temporary expansion");
            });
        } finally {
            fixture.ui(() -> activity.content.removeView(holder.body));
        }
    }

    void incomingPinnedCommentCancelsNativeAutoCollapse() throws Exception {
        String source = "A slow pinned request still stays open after the native 1.8 second auto-collapse timer.";
        String translated = "慢速返回的置顶译文仍会在原生自动折叠后保持可见。";
        String previousColor = fixture.uiValue(AiTranslationSettings::translationColor);
        Message chat = new Message(source);
        Response response = server.expect(source, translated, true);
        PinHolder holder = fixture.uiValue(() -> new PinHolder(chat));
        int[] nativeCalls = new int[1];
        try {
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                holder.body.foldedLines = 1;
                holder.body.autoCollapse();
                holder.body.autoFoldEnabled = true;
                nativeCalls[0] = holder.body.nativeMeasureCalls;
                holder.body.armMeasureListener();
                holder.bind();
            });
            fixture.await("the folded pin shows its pending status",
                    () -> incomingText(holder.body.getOriginText()).endsWith(fixture.progressLabel()));
            fixture.ui(() -> holder.body.measureNative());
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                check(holder.body.getAutoExpand(), "pending status temporarily expands the folded pin");
                check(!holder.body.hasPendingFold(), "status display cancels the native delayed fold");
                equal(nativeCalls[0] + 1, holder.body.nativeMeasureCalls,
                        "the native one-shot listener runs once to update its fold control");
            });
            fixture.ui(() -> holder.body.measureNative());
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                equal(nativeCalls[0] + 1, holder.body.nativeMeasureCalls,
                        "later progress measurements do not replay the consumed native listener");
                check(!holder.body.hasPendingFold(), "later progress measurements keep auto fold cancelled");
            });
            response.release.countDown();
            String expected = source + "\n" + translated;
            fixture.await("the delayed translation reaches the folded pin", () ->
                    incomingText(holder.body.getOriginText()).equals(expected) && hasCopyIcon(holder.body.getOriginText()));
            fixture.ui(() -> {
                holder.body.measureNative();
                holder.body.assertExpanded(expected);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                check(!holder.body.hasPendingFold(), "completed translation cancels the native delayed fold");
                holder.body.manualFold(true);
                String alternate = "#6A4E9B".equals(previousColor) ? "#3B7857" : "#6A4E9B";
                AiTranslationSettings.setTranslationColor(alternate);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                holder.body.assertManualFold(true, "manual collapse during an active translation");
                check(!holder.body.hasPendingFold(), "manual collapse does not retain a delayed fold");
                LiveTranslation.unbindIncoming(holder.body);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                holder.body.measureNative();
                holder.body.assertManualFold(true, "cleanup after manual collapse");
                equal(source, holder.body.getOriginText().toString(), "cleanup restores the pinned origin");
            });
        } finally {
            response.release.countDown();
            fixture.ui(() -> {
                holder.body.clearFoldTasks();
                AiTranslationSettings.setTranslationColor(previousColor);
                activity.content.removeView(holder.body);
            });
        }
    }

    void incomingPinnedCommentAfterReusedExpandedHolderRemainsVisible() throws Exception {
        String source = "A newly folded pinned request replaces an expanded item in the same holder.";
        String translated = "同一条 view holder 换成折叠置顶后，译文仍应完整展开。";
        Message previous = new Message("The expanded item that previously owned this recycled holder.");
        Message current = new Message(source);
        Response response = server.expect(source, translated, false);
        PinHolder holder = fixture.uiValue(() -> new PinHolder(previous));
        int[] nativeCalls = new int[1];
        int[] nativeUiUpdates = new int[1];
        try {
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                holder.show(current);
                holder.body.reuseExpandedHolderForFoldedPin();
                holder.body.autoFoldEnabled = true;
                nativeCalls[0] = holder.body.nativeMeasureCalls;
                nativeUiUpdates[0] = holder.body.nativeFoldUiUpdates;
                holder.bind();
            });
            String expected = source + "\n" + translated;
            fixture.await("the recycled holder shows the new folded pin translation", () ->
                    incomingText(holder.body.getOriginText()).equals(expected)
                            && hasCopyIcon(holder.body.getOriginText()));
            fixture.ui(() -> holder.body.measureNative());
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                check(holder.body.getAutoExpand(),
                        "a stale folded flag on a reused holder cannot collapse the translated pin");
                equal(expected, incomingText(holder.body.getOriginText()),
                        "the new folded pin keeps its complete translation");
                equal(nativeCalls[0] + 1, holder.body.nativeMeasureCalls,
                        "the reused holder runs its new native one-shot listener once");
                equal(nativeUiUpdates[0] + 1, holder.body.nativeFoldUiUpdates,
                        "the new binding updates the native fold control despite the stale flag");
                check(!holder.body.hasPendingFold(), "the recycled holder's native fold timer is cancelled");
                check(holder.body.foldModel.LIZJ,
                        "the recycled pin retains its original model fold state");
                LiveTranslation.unbindIncoming(holder.body);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                holder.body.measureNative();
                check(!holder.body.getAutoExpand(), "cleanup restores the recycled holder's folded mode");
                equal(PinBody.FOLDED_TEXT + " · Pinned", holder.body.getText().toString(),
                        "cleanup restores the new item's folded preview");
                equal(source, holder.body.getOriginText().toString(),
                        "cleanup restores the new pin rather than the previous holder item");
            });
        } finally {
            response.release.countDown();
            fixture.ui(() -> {
                holder.body.clearFoldTasks();
                activity.content.removeView(holder.body);
            });
        }
    }

    void incomingPinnedCommentFoldedManualIconRemainsVisible() throws Exception {
        String source = "A folded pinned request still exposes its translate action.";
        String translated = "折叠的置顶评论仍显示翻译入口。";
        boolean previousReceive = fixture.uiValue(AiTranslationSettings::receiveEnabled);
        Message chat = new Message(source);
        Response response = server.expect(source, translated, true);
        NativeMovementMethod nativeLinks = new NativeMovementMethod();
        int[] nativeCalls = new int[1];
        PinHolder holder = fixture.uiValue(() -> {
            PinHolder created = new PinHolder(chat);
            AiTranslationSettings.setReceiveEnabled(false);
            created.body.foldedLines = 1;
            created.body.autoCollapse();
            created.body.setMovementMethod(nativeLinks);
            created.body.routePinnedTouch = true;
            created.body.autoFoldEnabled = true;
            nativeCalls[0] = created.body.nativeMeasureCalls;
            created.bind();
            return created;
        });
        try {
            fixture.await("a folded pin exposes its inline translate icon", () -> {
                CharSequence preview = holder.body.getText();
                return preview instanceof Spanned && preview.toString().startsWith(PinBody.FOLDED_TEXT)
                        && ((Spanned) preview).getSpans(0, preview.length(), TranslationIcon.Translate.class).length == 1;
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                equal(source, holder.body.getOriginText().toString(), "the idle icon preserves the full origin");
                equal(nativeCalls[0] + 1, holder.body.nativeMeasureCalls, "the icon does not replay native measurement");
                check(!holder.body.nativeFoldArrowExpanded && !holder.body.getAutoExpand(),
                        "the icon leaves the card and arrow folded until tapped");
                equal(0, response.requests.get(), "displaying the icon does not start a translation");
                holder.body.setSuffix(" · New arrow");
                holder.body.LJJLJ();
            });
            fixture.await("the action follows a replacement arrow", () ->
                    holder.body.getText().toString().endsWith(TranslationIcon.SUFFIX + " · New arrow"));
            TranslationIcon icon = fixture.uiValue(() -> {
                Spanned preview = (Spanned) holder.body.getText();
                TranslationIcon[] targets = preview.getSpans(0, preview.length(), TranslationIcon.Translate.class);
                equal(1, targets.length, "the visible preview has exactly one translate icon");
                fixture.dispatchCommentGesture(holder.body, 0, true, "native text remains interactive");
                equal(2, nativeLinks.touches.get(), "native handler receives the whole text gesture");
                PointF point = fixture.commentPosition(holder.body, preview.getSpanStart(targets[0]));
                long cancelled = SystemClock.uptimeMillis();
                check(fixture.commentEvent(holder.body, cancelled, 0, MotionEvent.ACTION_DOWN, point), "press before cancel");
                check(fixture.commentEvent(holder.body, cancelled, 15, MotionEvent.ACTION_CANCEL, point), "cancel tap");
                equal(0L, Reflect.get(targets[0], "busySince"), "cancel leaves the pinned icon idle");
                long down = SystemClock.uptimeMillis();
                check(fixture.commentEvent(holder.body, down, 0, MotionEvent.ACTION_DOWN, point), "press icon");
                holder.body.LJJLJ();
                check(holder.body.getText() != preview, "native layout replaced the preview buffer");
                check(fixture.commentEvent(holder.body, down, 65, MotionEvent.ACTION_UP, point), "release icon");
                return targets[0];
            });
            check(response.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "tap starts a pinned translation");
            fixture.ui(() -> {
                equal(1, response.requests.get(), "the tap starts one request");
                equal(2, nativeLinks.touches.get(), "the icon tap never reaches native links");
                equal(2, holder.body.nativeTouchEvents, "only the text gesture reaches host touch handling");
                check((long) Reflect.get(icon, "busySince") > 0
                        && ((Spanned) holder.body.getText()).getSpanStart(icon) >= 0,
                        "the visible translate icon spins while the response is pending");
            });
            response.release.countDown();
            String expected = source + "\n" + translated;
            fixture.await("the folded pin translates from its inline action", () ->
                    incomingText(holder.body.getOriginText()).equals(expected)
                            && hasCopyIcon(holder.body.getOriginText()));
            fixture.ui(() -> {
                holder.body.measureNative();
                holder.body.assertExpanded(expected);
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                check(!holder.body.hasPendingFold(), "manual translation keeps the result visible");
                LiveTranslation.unbindIncoming(holder.body);
                check(holder.body.getMovementMethod() == nativeLinks, "unbind restores native links");
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                holder.body.measureNative();
                equal(nativeCalls[0] + 3, holder.body.nativeMeasureCalls,
                        "cleanup restores the captured listener for the folded card");
                check(!holder.body.nativeFoldArrowExpanded,
                        "manual cleanup restores the native collapsed-arrow icon");
                check(!holder.body.getAutoExpand(), "cleanup restores the folded pin");
                equal(PinBody.FOLDED_TEXT + " · New arrow", holder.body.getText().toString(),
                        "cleanup restores the folded preview and the latest native arrow");
                equal(source, holder.body.getOriginText().toString(), "cleanup restores the manual pin origin");
            });
        } finally {
            response.release.countDown();
            fixture.ui(() -> {
                holder.body.clearFoldTasks();
                AiTranslationSettings.setReceiveEnabled(previousReceive);
                activity.content.removeView(holder.body);
            });
        }
    }

    void incomingPinnedManualTogglePreservesNativeFold() throws Exception {
        String source = "A folded pin keeps its native preview while manual translation is disabled.";
        boolean previousReceive = fixture.uiValue(AiTranslationSettings::receiveEnabled);
        boolean previousManual = fixture.uiValue(AiTranslationSettings::manualTranslationEnabled);
        Response unused = server.expect(source, "关闭手动翻译不会改变置顶卡片。", false);
        PinHolder holder = fixture.uiValue(() -> {
            AiTranslationSettings.setReceiveEnabled(false);
            AiTranslationSettings.setManualTranslationEnabled(true);
            PinHolder created = new PinHolder(new Message(source));
            created.body.foldedLines = 1;
            created.body.autoCollapse();
            created.body.autoFoldEnabled = true;
            created.bind();
            return created;
        });
        try {
            fixture.await("the folded card initially exposes its manual icon", () -> {
                CharSequence text = holder.body.getText();
                return text instanceof Spanned && ((Spanned) text)
                        .getSpans(0, text.length(), TranslationIcon.Translate.class).length == 1;
            });
            fixture.waitForIdleSync();
            fixture.ui(() -> {
                int measured = holder.body.nativeMeasureCalls;
                // A pending native fold can survive a prior manual collapse. Visibility
                // settings must leave that host-owned callback alone.
                holder.body.foldHandler.postDelayed(holder.body.foldTask, 60_000);
                check(holder.body.hasPendingFold(), "the native delayed fold is pending before toggling");
                AiTranslationSettings.setManualTranslationEnabled(false);
                holder.body.measureNative();
                equal(" · Pinned", holder.body.getSuffix().toString(),
                        "disabling manual translation removes only the module suffix");
                equal(PinBody.FOLDED_TEXT + " · Pinned", holder.body.getText().toString(),
                        "the native folded preview is restored without an empty action placeholder");
                equal(source, holder.body.getOriginText().toString(), "the full pinned source is untouched");
                check(!holder.body.getAutoExpand() && holder.body.LLLLLLLZIL
                        && !holder.body.nativeFoldArrowExpanded, "disabling preserves the folded card and arrow");
                check(holder.body.hasPendingFold(), "disabling does not cancel the native timer");
                holder.body.setSuffix(" · Native replacement");
                holder.body.LJJLJ();
                AiTranslationSettings.setManualTranslationEnabled(true);
                holder.body.getViewTreeObserver().dispatchOnPreDraw();
                equal(PinBody.FOLDED_TEXT + TranslationIcon.SUFFIX + " · Native replacement",
                        holder.body.getText().toString(), "reenabling attaches the icon to the latest native suffix");
                Spanned visible = (Spanned) holder.body.getText();
                equal(1, visible.getSpans(0, visible.length(), TranslationIcon.Translate.class).length,
                        "reenabling exposes exactly one manual translate action");
                check(!holder.body.getAutoExpand() && holder.body.LLLLLLLZIL,
                        "reenabling does not expand a folded card");
                check(holder.body.hasPendingFold(), "reenabling does not cancel the native timer");
                equal(measured, holder.body.nativeMeasureCalls, "toggling does not replay the one-shot native listener");
                equal(0, unused.requests.get(), "toggling the manual icon never translates automatically");
                LiveTranslation.unbindIncoming(holder.body);
                equal(" · Native replacement", holder.body.getSuffix().toString(),
                        "cleanup keeps the latest native suffix");
                check(holder.body.hasPendingFold(), "cleanup of an idle icon leaves the native timer pending");
            });
        } finally {
            fixture.ui(() -> {
                LiveTranslation.unbindIncoming(holder.body);
                holder.body.clearFoldTasks();
                activity.content.removeView(holder.body);
                AiTranslationSettings.setManualTranslationEnabled(previousManual);
                AiTranslationSettings.setReceiveEnabled(previousReceive);
            });
        }
    }

    void incomingFailureRetryToggleRetainsTerminalState() throws Exception {
        boolean[] previous = fixture.uiValue(() -> new boolean[]{
                AiTranslationSettings.receiveEnabled(), AiTranslationSettings.manualTranslationEnabled(),
                AiTranslationSettings.manualRetryEnabled(), AiTranslationSettings.autoRetryEnabled(),
                AiTranslationSettings.animatedTranslationEnabled()});
        try {
            incomingFailureRetryToggleRetainsTerminalState(false);
            incomingFailureRetryToggleRetainsTerminalState(true);
        } finally {
            server.releaseAll();
            fixture.ui(() -> {
                LiveTranslation.unbindIncoming(activity.comment);
                AiTranslationSettings.setManualTranslationEnabled(previous[1]);
                AiTranslationSettings.setManualRetryEnabled(previous[2]);
                AiTranslationSettings.setAutoRetryEnabled(previous[3]);
                AiTranslationSettings.setAnimatedTranslationEnabled(previous[4]);
                AiTranslationSettings.setReceiveEnabled(previous[0]);
            });
        }
    }

    private void incomingFailureRetryToggleRetainsTerminalState(boolean manualTranslationEnabled) throws Exception {
        String source = "A terminal failed comment must not restart when Retry is toggled, with initial manual translation "
                + (manualTranslationEnabled ? "on." : "off.");
        String translated = "重新开启重试入口不会自动重新请求。";
        String failed = LiveTranslation.label(activity, "翻译失败", "Translation failed");
        String retry = LiveTranslation.label(activity, "重试", "Retry");
        boolean initiallyRetryEnabled = !manualTranslationEnabled;
        Message model = new Message(source);
        Response error = server.expectError(source, 500, "{\"error\":{\"message\":\"controlled failure\"}}");
        fixture.ui(() -> {
            AiTranslationSettings.setReceiveEnabled(true);
            AiTranslationSettings.setManualTranslationEnabled(manualTranslationEnabled);
            AiTranslationSettings.setManualRetryEnabled(initiallyRetryEnabled);
            AiTranslationSettings.setAutoRetryEnabled(false);
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
        });
        fixture.bindPendingIncoming(model);
        String initialFailure = initiallyRetryEnabled ? failed + " · " + retry : failed;
        fixture.await("the initial failure obeys only the manual retry switch", () ->
                fixture.incomingBody(source).equals(initialFailure));
        fixture.ui(() -> {
            Spanned text = (Spanned) activity.comment.getText();
            equal(initiallyRetryEnabled ? 1 : 0, text.getSpans(0, text.length(), ClickableSpan.class).length,
                    "initial manual translation off can expose Retry, and on cannot expose disabled Retry");
            check(!LiveTranslation.hasAcceptedTranslation(activity.comment), "a terminal failure is not accepted history");
            LiveTranslation.bindIncoming(activity.comment, model, source);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            equal(initialFailure, fixture.incomingBody(source), "rebinding keeps the initial independent retry state");
        });
        fixture.dispatcherBarrier();
        equal(1, error.requests.get(), "the initial disabled Retry and native rebind make no additional request");
        ClickableSpan stale = fixture.uiValue(() -> {
            AiTranslationSettings.setManualRetryEnabled(true);
            Spanned visible = (Spanned) activity.comment.getText();
            ClickableSpan[] actions = visible.getSpans(0, visible.length(), ClickableSpan.class);
            equal(1, actions.length, "terminal failure has one manual retry action independently of manual translation");
            return actions[0];
        });
        fixture.ui(() -> {
            AiTranslationSettings.setManualRetryEnabled(false);
            equal(failed, fixture.incomingBody(source), "disabling Retry keeps the terminal failure text");
            Spanned hidden = (Spanned) activity.comment.getText();
            equal(0, hidden.getSpans(0, hidden.length(), ClickableSpan.class).length,
                    "the disabled failure has no clickable Retry label");
            stale.onClick(activity.comment);
            equal(failed, fixture.incomingBody(source), "an old retry callback cannot run while retry is disabled");
            equal(manualTranslationEnabled, AiTranslationSettings.manualTranslationEnabled(),
                    "changing manual retry preserves the independent initial manual translation preference");
            LiveTranslation.bindIncoming(activity.comment, model, source);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            equal(failed, fixture.incomingBody(source), "a disabled Retry remains hidden after native rebind");
            AiTranslationSettings.setManualRetryEnabled(true);
            stale.onClick(activity.comment);
            equal(failed + " · " + retry, fixture.incomingBody(source), "reenabling restores Retry beside the same failure");
        });
        fixture.dispatcherBarrier();
        equal(1, error.requests.get(), "retry visibility changes, stale callbacks, and rebinding do not request again");
        Response success = server.expectRetry(source, translated, true);
        fixture.waitForIdleSync();
        fixture.ui(() -> {
            Spanned text = (Spanned) activity.comment.getText();
            ClickableSpan[] actions = text.getSpans(0, text.length(), ClickableSpan.class);
            equal(1, actions.length, "Retry is restored as exactly one action");
            fixture.dispatchCommentGesture(text.getSpanStart(actions[0]), true,
                    "the restored Retry label accepts a manual tap with either initial manual translation preference");
        });
        check(success.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "the enabled manual retry reaches the provider");
        try {
            fixture.ui(() -> {
                AiTranslationSettings.setManualRetryEnabled(false);
                stale.onClick(activity.comment);
                check(!LiveTranslation.hasAcceptedTranslation(activity.comment), "a running retry is not yet accepted");
            });
        } finally {
            success.release.countDown();
        }
        fixture.await("disabling Retry does not cancel an already running manual retry", () ->
                fixture.incomingBody(source).equals(translated));
        Message rebound = model.reconstructed();
        fixture.ui(() -> {
            check(LiveTranslation.hasAcceptedTranslation(activity.comment), "manual retry commits accepted history with Retry disabled");
            stale.onClick(activity.comment);
            AiTranslationSettings.setManualRetryEnabled(true);
            stale.onClick(activity.comment);
            AiTranslationSettings.setManualRetryEnabled(false);
            LiveTranslation.unbindIncoming(activity.comment);
            fixture.setIncomingText(rebound);
            LiveTranslation.bindIncoming(activity.comment, rebound, source, rebound.baseMessage.roomId);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            equal(translated, fixture.incomingBody(source), "rebinding with Retry disabled reuses the successful retry history");
            check(LiveTranslation.hasAcceptedTranslation(activity.comment), "retry visibility preserves accepted history");
            Spanned text = (Spanned) activity.comment.getText();
            equal(0, text.getSpans(0, text.length(), ClickableSpan.class).length, "success has no stale failure retry label");
            equal(source, model.content, "retry settings and successful history preserve the native message");
        });
        fixture.dispatcherBarrier();
        equal(1, success.requests.get(), "only the explicit retry tap requests a new translation");
    }

    void incomingPinnedCommentAcceptsEitherMessageType() throws Exception {
        AlternateMessage alternate = new AlternateMessage("Pinned model from the alternate adapter.");
        PinHolder holder = fixture.uiValue(() -> new PinHolder((Object) alternate, alternate.content));
        try {
            fixture.ui(() -> {
                check(LivePinnedComment.from(holder, holder.LLJJJIL, Message.class) == null,
                        "a pin is not incorrectly accepted as the first unrelated model type");
                LivePinnedComment binding = holder.resolve(Message.class, AlternateMessage.class);
                check(binding != null && binding.message() == alternate,
                        "a pinned holder accepts the second discovered ChatMessage type");
                equal(alternate.content, LiveTranslationHooks.content(binding.message()),
                        "the accepted alternate model exposes content for translation binding");
            });
        } finally {
            fixture.ui(() -> activity.content.removeView(holder.body));
        }
    }

    // The 48.3.3 pinned chat holder can replace the card without a preceding hide callback.
    private static final class PinModel {
        final Object LJIL;
        String content;

        PinModel(Object message) {
            LJIL = message;
            content = LiveTranslationHooks.content(message);
        }
        public CharSequence getContent() { return content; }
    }

    private static final class PinWrapper {
        boolean LIZJ = true, LJFF, LJIIL;
        final PinModel LJIIJJI;
        PinWrapper(Object message) { LJIIJJI = new PinModel(message); }
        public PinModel LIZ() { return LJIIJJI; }
    }

    private static final class AlternateMessage {
        final String content;
        final LiveTranslationInstrumentation.BaseMessage baseMessage =
                new LiveTranslationInstrumentation.BaseMessage(1L, 100001L);
        AlternateMessage(String content) { this.content = content; }
    }

    private final class PinHolder {
        final PinBody body = new PinBody(activity);
        TextView currentBody = body;
        PinWrapper LLJJJIL;
        PinModel LLJLIL;
        Object LLJLILLLLZIIL;

        PinHolder(Message chat) { this(chat, 152); }

        PinHolder(Message chat, int top) {
            show(chat);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            params.topMargin = fixture.dp(top);
            activity.content.addView(body, params);
        }

        PinHolder(Object chat, String content) {
            show(chat, content);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            params.topMargin = fixture.dp(152);
            activity.content.addView(body, params);
        }

        public TextView v6() { return currentBody; }
        public Runnable B6() { return body.foldTask; }
        public Handler C6() { return body.foldHandler; }

        void show(Message chat) {
            show(chat, chat.content);
        }

        void show(Object chat, String content) {
            LLJJJIL = new PinWrapper(chat);
            LLJLIL = LLJJJIL.LIZ();
            LLJLILLLLZIIL = chat;
            body.foldModel = LLJJJIL;
            body.setOriginText(content);
            body.setAutoExpand(true);
            body.expand();
        }

        void bind() {
            LivePinnedComment pin = resolve(Message.class, AlternateMessage.class);
            check(pin != null && pin.view() == body && pin.message() == LLJLILLLLZIIL,
                    "48.3.3 wrapper resolves its native holder, body and original chat");
            LiveTranslation.bindIncoming(pin.view(), pin.message(), LiveTranslationHooks.content(pin.message()),
                    LiveTranslation.currentRoomId(), pin);
        }

        LivePinnedComment resolve(Class<?>... chatTypes) {
            return LivePinnedComment.from(this, LLJJJIL, chatTypes);
        }
    }

    private static final class PinBody extends TextView {
        private static final String FOLDED_TEXT = "Please send…";
        interface MeasureListener { void invoke(); }

        private CharSequence origin;
        private int foldedLines = 2;
        public final int LLLLLL;
        private boolean needsMeasurement = true;
        public boolean LLLLIIL = true;
        public boolean LLLLLLLZIL;
        public boolean LLLLLZL;
        boolean autoFoldEnabled;
        PinWrapper foldModel;
        int nativeMeasureCalls;
        int nativeFoldUiUpdates;
        boolean nativeFoldArrowExpanded;
        final Handler foldHandler = new Handler(Looper.getMainLooper());
        final Runnable foldTask = () -> {
            if (!PinBody.this.LLLLLLLZIL) autoCollapse();
        };
        final Runnable measureTask = () -> {
            if (foldModel != null) foldModel.LIZJ = LLLLLLLZIL;
            if (getCanFold()) {
                nativeFoldUiUpdates++;
                nativeFoldArrowExpanded = !LLLLLLLZIL;
            }
            if (autoFoldEnabled && getCanFold() && !PinBody.this.LLLLLLLZIL) {
                foldHandler.postDelayed(foldTask, 1800);
            }
        };
        private MeasureListener measureListener;
        boolean failNextOriginUpdate;
        boolean routePinnedTouch;
        int nativeTouchEvents;

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (routePinnedTouch && TranslationAction.pinnedTouch(this, event)) return true;
            nativeTouchEvents++;
            return super.onTouchEvent(event);
        }

        PinBody(Activity activity) {
            super(activity);
            LLLLLL = 5;
            armMeasureListener();
        }

        void armMeasureListener() {
            measureListener = () -> {
                nativeMeasureCalls++;
                // The one-shot listener posts the arrow update and delayed fold to the next UI turn.
                setMeasureListener(null);
                post(measureTask);
            };
        }
        public CharSequence getOriginText() { return origin; }
        private CharSequence suffix = " · Pinned";
        public CharSequence getSuffix() { return suffix; }
        public void setSuffix(CharSequence value) { suffix = value; requestLayout(); }
        public MeasureListener getMeasureListener() { return measureListener; }
        public void setMeasureListener(MeasureListener value) { measureListener = value; }
        public boolean getCanFold() {
            if (origin == null) return false;
            String text = origin.toString();
            return text.split("\\n", -1).length > foldedLines || text.length() > foldedLines * 24;
        }
        public void setOriginText(CharSequence value) {
            if (failNextOriginUpdate) {
                failNextOriginUpdate = false;
                throw new IllegalStateException("Native pin setter failed once");
            }
            if (!java.util.Objects.equals(origin, value)) {
                LLLLLZL = false;
                LLLLIIL = true;
                needsMeasurement = true;
            }
            origin = value;
            requestLayout();
        }
        public boolean getAutoExpand() { return LLLLLZL; }
        public void setAutoExpand(boolean value) { LLLLLZL = value; }
        public void LJJLJ() {
            if (LLLLIIL) LLLLLLLZIL = getCanFold();
            if (LLLLLZL) LLLLLLLZIL = false;
            if (LLLLLLLZIL) showPreview();
            else expand();
        }
        void expand() {
            CharSequence visible = origin;
            int lines = 1;
            for (int i = 0; i < origin.length(); i++) {
                if (origin.charAt(i) == '\n' && ++lines > LLLLLL) {
                    visible = origin.subSequence(0, i);
                    break;
                }
            }
            setText(android.text.TextUtils.concat(visible, getSuffix()));
        }

        void showPreview() {
            setText(android.text.TextUtils.concat(FOLDED_TEXT, getSuffix()));
        }

        void manualFold(boolean folded) {
            LLLLLZL = false;
            LLLLIIL = false;
            LLLLLLLZIL = folded;
            nativeFoldArrowExpanded = !folded;
            if (foldModel != null) foldModel.LIZJ = folded;
            needsMeasurement = true;
            requestLayout();
        }

        void autoCollapse() {
            LLLLLZL = false;
            LLLLIIL = false;
            LLLLLLLZIL = true;
            nativeFoldArrowExpanded = false;
            if (foldModel != null) foldModel.LIZJ = true;
            needsMeasurement = true;
            requestLayout();
        }

        void reuseExpandedHolderForFoldedPin() {
            // The native binder sets initialize and autoExpand for a new item, but can retain the
            // previous expanded card's stale folded flag until its first measurement.
            LLLLLZL = false;
            LLLLIIL = true;
            LLLLLLLZIL = false;
            if (foldModel != null) foldModel.LIZJ = true;
            nativeFoldUiUpdates = 0;
            armMeasureListener();
            needsMeasurement = true;
            requestLayout();
        }

        boolean hasPendingFold() {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && foldHandler.hasCallbacks(foldTask);
        }

        void clearFoldTasks() {
            foldHandler.removeCallbacksAndMessages(null);
        }

        @Override protected void onMeasure(int width, int height) {
            if (needsMeasurement && origin != null) {
                if (measureListener != null) measureListener.invoke();
                LJJLJ();
                needsMeasurement = false;
            }
            super.onMeasure(width, height);
        }

        private void measureNative() {
            int width = getWidth() > 0 ? getWidth() : ((android.view.View) getParent()).getWidth();
            measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        }

        void assertManualFold(boolean folded, String stage) {
            measureNative();
            equal(folded, LLLLLLLZIL, stage + " preserves the user's fold state");
            check(!LLLLIIL && !getAutoExpand(), stage + " keeps the manual native state");
            equal((folded ? FOLDED_TEXT : origin.toString()) + getSuffix(), getText().toString(),
                    stage + " renders the selected native fold state");
        }

        void assertExpanded(String expected) {
            measureNative();
            equal(expected, incomingText(origin), "pin retains one complete translation");
            assertIcons((Spanned) origin, TranslationIcon.Retranslate.class, TranslationCopyIcon.class);
            equal(origin.toString() + getSuffix(), getText().toString(), "native pin suffix follows the translation");
            Spanned text = (Spanned) getText();
            equal(1, text.getSpans(0, text.length(), TranslationCopyIcon.class).length, "expanded pin keeps its copy icon");
            check(getAutoExpand(), "rendering preserves native auto-expand");
        }

        void assertExpandedStatus(String expected, String stage) {
            measureNative();
            equal(expected, incomingText(origin), stage + " pin retains the complete status");
            equal(origin.toString() + getSuffix(), getText().toString(),
                    stage + " keeps the status visible instead of the folded preview");
            check(getAutoExpand(), stage + " temporarily expands a folded pin while status text is visible");
        }
    }

}
