package com.ssrtvb.tiktoklivetranslate;

import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class NativeDraftLifecycleTest {
    @Test public void lifecycleHooksMatchThe48_3_3CallbacksAndExactSignatures() throws Exception {
        assertTrue(NativeDraftCallbacks.restores(
                LifecycleCallbacks.class.getDeclaredMethod("onViewCreated", View.class, Bundle.class)));
        assertTrue(NativeDraftCallbacks.closes(
                LifecycleCallbacks.class.getDeclaredMethod("onDestroyView")));
        assertTrue(NativeDraftCallbacks.closes(
                LifecycleCallbacks.class.getDeclaredMethod("onDismiss", DialogInterface.class)));

        assertFalse(NativeDraftCallbacks.restores(
                LifecycleCallbacks.class.getDeclaredMethod("onViewCreated", View.class)));
        assertFalse(NativeDraftCallbacks.restores(
                LifecycleCallbacks.class.getDeclaredMethod("onDismiss", DialogInterface.class)));
        assertFalse(NativeDraftCallbacks.closes(
                LifecycleCallbacks.class.getDeclaredMethod("onDestroyView", Object.class)));
        assertFalse(NativeDraftCallbacks.closes(
                LifecycleCallbacks.class.getDeclaredMethod("onDismiss")));
        assertFalse(NativeDraftCallbacks.closes(
                NonVoidLifecycleCallback.class.getDeclaredMethod("onDismiss", DialogInterface.class)));
    }

    @Test public void earlyFailureLeavesTheOriginalAvailableToRestore() {
        DraftRestorationStore<Void> store = original();
        NativeDraftLifecycle<Runnable> lifecycle = new NativeDraftLifecycle<>();
        Object call = new Object(), channel = new Object();
        lifecycle.begin(call, channel, store::clear);
        // Authentication, protection and empty-input checks return without a submitted event.
        lifecycle.finish(call);
        assertNull(submitted(lifecycle, channel));
        store.suspend(1, 42, "plain", "Hello");
        assertNotNull(store.restore(2, 42, "plain", "Hello"));
    }

    @Test public void matchingSubmissionInvalidatesRestorationExactlyOnce() {
        DraftRestorationStore<Void> store = original();
        NativeDraftLifecycle<Runnable> lifecycle = new NativeDraftLifecycle<>();
        Object call = new Object(), channel = new Object();
        Runnable sent = store::clear;
        lifecycle.begin(call, channel, sent);
        Runnable accepted = submitted(lifecycle, channel);
        assertSame(sent, accepted);
        accepted.run();
        assertNull(submitted(lifecycle, channel));
        lifecycle.finish(call);
        store.suspend(1, 42, "plain", "Hello");
        assertNull(store.restore(2, 42, "plain", "Hello"));
    }

    @Test public void otherChannelsAndEventClassesCannotConsumeThePendingSubmission() {
        NativeDraftLifecycle<Object> lifecycle = new NativeDraftLifecycle<>();
        Object call = new Object(), channel = new Object(), draft = new Object();
        lifecycle.begin(call, channel, draft);
        assertNull(submitted(lifecycle, new Object()));
        assertNull(lifecycle.submitted(channel, String.class, Submitted.class, "gbl_did_send_comment"));
        assertNull(lifecycle.submitted(channel, Submitted.class, null, "gbl_did_send_comment"));
        assertNull(lifecycle.submitted(channel, Submitted.class, Submitted.class, "gbl_did_enter_room"));
        assertNull(lifecycle.submitted(channel, Submitted.class, Submitted.class, null));
        assertSame(draft, submitted(lifecycle, channel));
        lifecycle.finish(call);
    }

    @Test public void nestedSendAndMismatchedExitCannotInvalidateTheOuterDraft() {
        NativeDraftLifecycle<Object> lifecycle = new NativeDraftLifecycle<>();
        Object outer = new Object(), inner = new Object(), outerChannel = new Object(), innerChannel = new Object();
        Object outerDraft = new Object(), innerDraft = new Object();
        lifecycle.begin(outer, outerChannel, outerDraft);
        lifecycle.begin(inner, innerChannel, innerDraft);
        assertNull(submitted(lifecycle, outerChannel));
        lifecycle.finish(outer);
        assertSame(innerDraft, submitted(lifecycle, innerChannel));
        lifecycle.finish(inner);
        assertSame(outerDraft, submitted(lifecycle, outerChannel));
        lifecycle.finish(outer);
        assertNull(submitted(lifecycle, outerChannel));
    }

    @Test public void aNestedSendWithoutAnAttachedComposerStillMasksTheOuterDraft() {
        NativeDraftLifecycle<Object> lifecycle = new NativeDraftLifecycle<>();
        Object outer = new Object(), inner = new Object(), channel = new Object(), draft = new Object();
        lifecycle.begin(outer, channel, draft);
        lifecycle.begin(inner, channel, null);
        assertNull(submitted(lifecycle, channel));
        lifecycle.finish(inner);
        assertSame(draft, submitted(lifecycle, channel));
        lifecycle.finish(outer);
    }

    @Test public void aDifferentThreadAndMissingRoomChannelCannotClaimSubmission() throws Exception {
        NativeDraftLifecycle<Object> lifecycle = new NativeDraftLifecycle<>();
        Object call = new Object(), channel = new Object(), draft = new Object();
        lifecycle.begin(call, channel, draft);
        AtomicReference<Object> otherThread = new AtomicReference<>();
        Thread thread = new Thread(() -> otherThread.set(submitted(lifecycle, channel)));
        thread.start();
        thread.join();
        assertNull(otherThread.get());
        assertSame(draft, submitted(lifecycle, channel));
        lifecycle.finish(call);
        lifecycle.begin(call, null, draft);
        assertNull(submitted(lifecycle, null));
        lifecycle.finish(call);
    }

    private static <T> T submitted(NativeDraftLifecycle<T> lifecycle, Object channel) {
        return lifecycle.submitted(channel, Submitted.class, Submitted.class, "gbl_did_send_comment");
    }

    private DraftRestorationStore<Void> original() {
        DraftRestorationStore<Void> store = new DraftRestorationStore<>();
        store.accept(1, 42, "plain", "你好", "Hello", null);
        return store;
    }

    private static final class Submitted { }

    private static final class LifecycleCallbacks {
        private void onViewCreated(View view, Bundle state) { }
        private void onViewCreated(View view) { }
        private void onDestroyView() { }
        private void onDestroyView(Object argument) { }
        private void onDismiss(DialogInterface dialog) { }
        private void onDismiss() { }
    }

    private static final class NonVoidLifecycleCallback {
        private int onDismiss(DialogInterface dialog) { return 0; }
    }
}
