package com.ssrtvb.tiktoklivetranslate.comment;

import android.os.Looper;
import android.os.SystemClock;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import static com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation.*;

/** Main-thread view bindings and the shared, thread-safe progress frame queue. */
final class LiveCommentRows {
    private static final Map<TextView, WeakReference<LiveCommentRow>> ROWS = new WeakHashMap<>();
    private static final LinkedHashSet<LiveCommentRow> FRAMES = new LinkedHashSet<>();
    private static final int FRAME_MILLIS = 80;
    private static final int ROWS_PER_FRAME = 8;
    private static boolean frameScheduled;

    private LiveCommentRows() { }

    static List<LiveCommentRow> snapshot() {
        return LiveRoomRuntime.snapshot(ROWS);
    }

    static void clear() {
        for (LiveCommentRow row : snapshot()) row.remove();
        ROWS.clear();
    }

    static void refreshAppearance() {
        for (LiveCommentRow row : snapshot()) row.refreshAppearance();
    }

    private static LiveCommentRow bound(TextView text) {
        WeakReference<LiveCommentRow> reference = ROWS.get(text);
        return reference == null ? null : reference.get();
    }

    static void unbind(TextView text) {
        WeakReference<LiveCommentRow> reference = ROWS.remove(text);
        LiveCommentRow row = reference == null ? null : reference.get();
        if (row != null) row.remove();
    }

    static void bind(TextView text, Object message, String original, boolean ownComment,
            long currentRoomId, LivePinnedComment pin) {
        if (Looper.myLooper() != Looper.getMainLooper() || text == null) return;
        if (message == null || original == null
                || pin != null && (!pin.current() || pin.view() != text || pin.message() != message)) {
            unbind(text);
            return;
        }
        LiveCommentRow previous = bound(text);
        if (previous != null) {
            if (previous.rebind(text, message, original, ownComment, currentRoomId, pin)) return;
            previous.remove();
            ROWS.remove(text);
        }
        AiTranslationSettings.Profile profile = AiTranslationSettings.active(false);
        if (profile == null || !profile.ready()) return;
        CharSequence rendered = pin == null ? text.getText() : pin.origin();
        if (rendered == null) return;
        if (!matchesBody(rendered, original, pin)) return;
        if (!LiveTranslationPolicy.translatable(original)) return;
        LiveCommentRow row = new LiveCommentRow(text, message, original, rendered, profile, ownComment, currentRoomId, pin);
        ROWS.put(text, new WeakReference<>(row));
        row.observe();
    }

    private static boolean matchesBody(CharSequence rendered, String original, LivePinnedComment pin) {
        return pin == null ? rendered.toString().contains(original) : pin.matches(rendered, original);
    }

    static boolean hasAcceptedTranslation(TextView text) {
        LiveCommentRow row = bound(text);
        return row != null && row.hasAcceptedTranslation();
    }

    /** User-selected native row, validated again at the moment its command is invoked. */
    static void translate(TextView text, Object message, String original, long room,
            LivePinnedComment pin, boolean forceRefresh) {
        if (Looper.myLooper() != Looper.getMainLooper() || text == null || message == null
                || !manualActionEnabled(forceRefresh)
                || room <= 0 || room != currentRoomId() || !visible(text, false)
                || !LiveTranslationPolicy.translatable(original)) return;
        // A delayed tap must never recreate a row after the host has unbound it.
        LiveCommentRow row = bound(text);
        if (row != null) row.translateSelection(text, message, original, room, pin, forceRefresh);
    }

    private static boolean manualActionEnabled(boolean refresh) {
        return refresh ? AiTranslationSettings.retranslationEnabled() : AiTranslationSettings.manualTranslationEnabled();
    }

    static void cancelFrame(LiveCommentRow row) {
        synchronized (FRAMES) { FRAMES.remove(row); }
    }

    /** One bounded UI batch for all rows; provider tokens never post one task per fragment. */
    static void frame(LiveCommentRow row) {
        synchronized (FRAMES) {
            if (row.removed) return;
            FRAMES.add(row);
            if (frameScheduled) return;
            frameScheduled = true;
            MAIN.postDelayed(LiveCommentRows::drawFrames, FRAME_MILLIS);
        }
    }

    private static void drawFrames() {
        ArrayList<LiveCommentRow> batch = new ArrayList<>();
        synchronized (FRAMES) {
            Iterator<LiveCommentRow> rows = FRAMES.iterator();
            while (rows.hasNext() && batch.size() < ROWS_PER_FRAME) {
                batch.add(rows.next());
                rows.remove();
            }
            frameScheduled = !FRAMES.isEmpty();
            if (frameScheduled) MAIN.postDelayed(LiveCommentRows::drawFrames, FRAME_MILLIS);
        }
        long now = SystemClock.uptimeMillis();
        for (LiveCommentRow row : batch) row.drawFrame(now);
    }
}
