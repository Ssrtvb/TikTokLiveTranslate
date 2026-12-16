package com.ssrtvb.tiktoklivetranslate;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.graphics.PointF;
import android.os.Build;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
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
            fixture.await("acceptance adds the copy icon", () -> activity.comment.getText().toString().endsWith(TranslationCopyIcon.SUFFIX));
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
            fixture.ui(() -> {
                fixture.dispatchCommentGesture(activity.comment.length() - 1, true, "the copy icon handles a tap");
                assertClipboard(translated, "copy preserves line breaks and emoji codes and omits native text and the icon");
                equal(8, nativeMovement.touches.get(), "native movement gets both events of each text tap, and no icon events");
                equal(draft, activity.composer.getText().toString(), "copy preserves the unsent draft");
                equal(2, activity.composer.getSelectionStart(), "copy preserves the selection start");
                equal(5, activity.composer.getSelectionEnd(), "copy preserves the selection end");
                equal(original, model.content, "copy preserves the native model");
                equal(1, stream.requests.get(), "copy reuses the displayed translation");
            });
            fixture.waitForIdleSync();
            equal(4, clicks.get(), "tapping the icon never opens the native comment action");
            fixture.ui(() -> {
                LiveTranslation.leaveRoom();
                check(activity.comment.getMovementMethod() == nativeMovement, "cleanup restores native movement");
                fixture.assertIncomingPresentation(original, null, 2);
            });
        } finally {
            stream.finishStream.countDown();
            fixture.ui(() -> {
                LiveTranslation.leaveRoom();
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

            float edge = activity.comment.getTotalPaddingLeft() - activity.comment.getScrollX()
                    + activity.comment.getLayout().getPrimaryHorizontal(iconOffset);
            PointF inside = new PointF(edge + 1, icon.y), outside = new PointF(edge - 1, icon.y);
            check(inside.x - outside.x < slop, "crossing the edge stays below touch slop");
            check(!fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, outside), "the adjacent text belongs to the parent");
            fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, inside);
            assertClipboard(CLIP_BEFORE_COPY, "sliding onto the icon cannot copy");

            check(fixture.commentEvent(now, 0, MotionEvent.ACTION_DOWN, inside), "the inner edge belongs to the icon");
            fixture.commentEvent(now, 1, MotionEvent.ACTION_UP, outside);
            assertClipboard(CLIP_BEFORE_COPY, "releasing just outside the icon cannot copy");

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
                LiveTranslation.leaveRoom();
                check(activity.comment.getMovementMethod() == later, "cleanup restores the latest native movement");
                check(!activity.comment.isClickable() && activity.comment.isLongClickable()
                        && activity.comment.isFocusable() && activity.comment.isFocusableInTouchMode(),
                        "cleanup restores the latest native touch and focus flags");
                equal(1, response.requests.get(), "refreshing native movement does not request another translation");
            });
        } finally {
            fixture.ui(() -> {
                LiveTranslation.leaveRoom();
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
        fixture.await("host introduction is complete", () ->
                activity.comment.getText().toString().endsWith(TranslationCopyIcon.SUFFIX));
        fixture.incomingScreenshot("incoming-host-intro.png");
        fixture.ui(() -> {
            fixture.assertIncomingPresentation(original, translated, 5);
            AiTranslationSettings.setReceiveEnabled(false);
            fixture.assertIncomingPresentation(original, null, 2);
            LiveTranslation.bindIncoming(activity.comment, lateModel, original, 1L);
            fixture.assertIncomingPresentation(original, null, 2);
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
                    && holder.body.getText().toString().endsWith(TranslationCopyIcon.SUFFIX));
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
                folded.body.assertManualFold(true, "pending");
            });
            response.release.countDown();
            fixture.await("all pins expose the stream preview", () ->
                    incomingText(body.getOriginText()).equals(chat.content + "\n" + partial)
                    && incomingText(expanded.body.getOriginText()).equals(chat.content + "\n" + partial)
                    && incomingText(folded.body.getOriginText()).equals(chat.content + "\n" + partial));
            fixture.ui(() -> {
                expanded.body.assertManualFold(false, "stream preview");
                folded.body.assertManualFold(true, "stream preview");
                AiTranslationSettings.setTranslationColor("#6A4E9B");
                expanded.body.assertManualFold(false, "preview color change");
                folded.body.assertManualFold(true, "preview color change");
            });
            response.finishStream.countDown();
            String expected = chat.content + "\n" + translated;
            fixture.await("chat and all pins finish", () -> fixture.incomingBody(chat.content).equals(translated)
                    && incomingText(body.getOriginText()).equals(expected)
                    && body.getOriginText().toString().endsWith(TranslationCopyIcon.SUFFIX)
                    && incomingText(expanded.body.getOriginText()).equals(expected)
                    && expanded.body.getOriginText().toString().endsWith(TranslationCopyIcon.SUFFIX)
                    && incomingText(folded.body.getOriginText()).equals(expected)
                    && folded.body.getOriginText().toString().endsWith(TranslationCopyIcon.SUFFIX));
            fixture.ui(() -> {
                fixture.assertIncomingPresentation(chat.content, translated, 5);
                body.assertExpanded(expected);
                expanded.body.assertManualFold(false, "completed translation");
                folded.body.assertManualFold(true, "completed translation");
                AiTranslationSettings.setTranslationColor("#3B7857");
                expanded.body.assertManualFold(false, "completed color change");
                folded.body.assertManualFold(true, "completed color change");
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
                holder.LLJJJ.LJFF = true;
                check(LivePinnedComment.from(holder, holder.LLJJJ, Message.class) == null, "removed pin is ignored");
                holder.LLJJJ.LJFF = false;
                holder.LLJJJ.LJIIJJI = true;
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
                LivePinnedComment binding = LivePinnedComment.from(holder, holder.LLJJJ, Message.class);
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

    // The 47.7.3 pinned chat holder can replace the card without a preceding hide callback.
    private static final class PinModel { boolean LJFF, LJIIJJI; }

    private final class PinHolder {
        final PinBody body = new PinBody(activity);
        TextView currentBody = body;
        PinModel LLJJJ;
        Message LLJLIL;

        PinHolder(Message chat) { this(chat, 152); }

        PinHolder(Message chat, int top) {
            show(chat);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            params.topMargin = fixture.dp(top);
            activity.content.addView(body, params);
        }

        public TextView V5() { return currentBody; }

        void show(Message chat) {
            LLJJJ = new PinModel();
            LLJLIL = chat;
            body.setOriginText(chat.content);
            body.setAutoExpand(true);
            body.expand();
        }

        void bind() {
            LivePinnedComment pin = LivePinnedComment.from(this, LLJJJ, Message.class);
            check(pin != null && pin.view() == body && pin.message() == LLJLIL, "pin resolves body and original chat");
            LiveTranslation.bindIncoming(pin.view(), pin.message(), LiveTranslationHooks.content(pin.message()),
                    LLJLIL.baseMessage.roomId, pin);
        }
    }

    private static final class PinBody extends TextView {
        private static final String FOLDED_TEXT = "Please send…";
        private CharSequence origin;
        private boolean autoExpand;
        private boolean needsMeasurement = true;
        // Native 13xV resets its folded state during measurement when origin changes.
        public boolean LLLL = true;
        public boolean LLLLLLL = true;
        boolean failNextOriginUpdate;

        PinBody(Activity activity) { super(activity); }
        public CharSequence getOriginText() { return origin; }
        public CharSequence getSuffix() { return " · Pinned"; }
        public boolean getCanFold() { return true; } // This fixture is a foldable song-request card.
        public void setOriginText(CharSequence value) {
            if (failNextOriginUpdate) {
                failNextOriginUpdate = false;
                throw new IllegalStateException("Native pin setter failed once");
            }
            if (!java.util.Objects.equals(origin, value)) {
                LLLL = true;
                autoExpand = false;
                needsMeasurement = true;
            }
            origin = value;
            requestLayout();
        }
        public boolean getAutoExpand() { return autoExpand; }
        public void setAutoExpand(boolean value) { autoExpand = value; }
        void expand() { setText(android.text.TextUtils.concat(origin, getSuffix())); }

        void manualFold(boolean folded) {
            autoExpand = false;
            LLLL = false;
            LLLLLLL = folded;
            needsMeasurement = true;
            requestLayout();
        }

        @Override protected void onMeasure(int width, int height) {
            if (needsMeasurement && origin != null) {
                if (LLLL) LLLLLLL = getCanFold();
                if (autoExpand) LLLLLLL = false;
                if (LLLLLLL) setText(FOLDED_TEXT);
                else expand();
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
            equal(folded, LLLLLLL, stage + " preserves the user's fold state");
            check(!LLLL && !autoExpand, stage + " keeps the manual native state");
            equal(folded ? FOLDED_TEXT : origin.toString() + getSuffix(), getText().toString(),
                    stage + " renders the selected native fold state");
        }

        void assertExpanded(String expected) {
            measureNative();
            equal(expected, incomingText(origin), "pin retains one complete translation");
            equal(origin.toString() + getSuffix(), getText().toString(), "native pin suffix follows the translation");
            Spanned text = (Spanned) getText();
            equal(1, text.getSpans(0, text.length(), TranslationCopyIcon.class).length, "expanded pin keeps its copy icon");
            check(autoExpand, "rendering preserves native auto-expand");
        }
    }

}
