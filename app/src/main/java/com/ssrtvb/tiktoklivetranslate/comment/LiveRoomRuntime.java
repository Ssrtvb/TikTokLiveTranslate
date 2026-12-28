package com.ssrtvb.tiktoklivetranslate.comment;

import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.ssrtvb.tiktoklivetranslate.composer.LiveComposer;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import static com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation.*;

/** UI lifetime of the active LIVE room, including transient host recreation. */
final class LiveRoomRuntime {
    private final LiveTranslationRoomHistory rooms;
    private final Map<EditText, WeakReference<LiveComposer>> composers = new WeakHashMap<>();

    LiveRoomRuntime(LiveTranslationRoomHistory rooms) {
        this.rooms = rooms;
    }

    // A listener can drop a binding while processing the snapshot.
    static <T> List<T> snapshot(Map<?, WeakReference<T>> bindings) {
        List<T> result = new ArrayList<>(bindings.size());
        for (WeakReference<T> reference : bindings.values()) {
            T value = reference.get();
            if (value != null) result.add(value);
        }
        return result;
    }

    /** Called by the LIVE composer lifecycle hook; one toolbar per native input. */
    void attachComposer(EditText input) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> attachComposer(input)); return; }
        if (input == null) return;
        LiveComposer existing = composer(input);
        if (existing != null && !existing.removed) return;
        View root = input.getRootView();
        if (!(root instanceof FrameLayout)) return;
        LiveComposer composer = new LiveComposer(input, (FrameLayout) root);
        composers.put(input, new WeakReference<>(composer));
        composer.attach();
    }

    LiveComposer composer(EditText input) {
        WeakReference<LiveComposer> saved = composers.get(input);
        return saved == null ? null : saved.get();
    }

    void refreshComposers(boolean changed) {
        for (LiveComposer composer : snapshot(composers)) composer.settingsChanged(changed);
    }

    /** Confirmed host identity, independent of temporary Activity/Fragment ownership. */
    void selectRoom(long next) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> selectRoom(next)); return; }
        if (next <= 0) { stopRuntime(); return; }
        if (rooms.roomId() == next) return;
        if (rooms.lastRoomId() != next) {
            LiveComposer.clearRoomState();
        }
        stopRuntime();
        if (rooms.selectRoom(next, AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit())) HISTORY.clear();
    }

    void onRoomActivityDestroyed(boolean finishing, boolean changingConfigurations) {
        if (LiveTranslationRoomHistory.isConfirmedExit(finishing, changingConfigurations)) {
            finishRoom(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit());
        } else {
            stopRuntime();
        }
    }

    void finishRoom(boolean clearHistory) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> finishRoom(clearHistory)); return; }
        LiveComposer.clearRoomState();
        stopRuntime();
        rooms.finishRoom();
        if (clearHistory) HISTORY.clear();
    }

    /** Release Views and unfinished work without discarding successful history. */
    void stopRuntime() {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(this::stopRuntime); return; }
        invalidateRequestsAndRows();
        for (LiveComposer composer : snapshot(composers)) composer.remove();
        composers.clear();
        rooms.clearActiveRoom();
        trimHistory();
    }
}
