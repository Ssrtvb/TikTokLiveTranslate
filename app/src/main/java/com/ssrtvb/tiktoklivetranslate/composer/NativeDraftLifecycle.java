package com.ssrtvb.tiktoklivetranslate.composer;

/** Associates a native submission event with the exact comment send call that emitted it. */
public final class NativeDraftLifecycle<T> {
    private final ThreadLocal<Send<T>> sending = new ThreadLocal<>();

    public void begin(Object call, Object channel, T draft) {
        sending.set(new Send<>(call, channel, draft, sending.get()));
    }

    public void finish(Object call) {
        Send<T> current = sending.get();
        if (current == null || current.call != call) return;
        if (current.parent == null) sending.remove();
        else sending.set(current.parent);
    }

    /** Early returns, other channels/events and events outside the send call preserve the draft. */
    public T submitted(Object channel, Object event, Class<?> submittedEvent, String trigger) {
        Send<T> current = sending.get();
        if (current == null || current.submitted || current.channel == null
                || current.channel != channel || submittedEvent == null || event != submittedEvent
                || !"gbl_did_send_comment".equals(trigger)) return null;
        current.submitted = true;
        return current.draft;
    }

    private static final class Send<T> {
        final Object call;
        final Object channel;
        final T draft;
        final Send<T> parent;
        boolean submitted;

        Send(Object call, Object channel, T draft, Send<T> parent) {
            this.call = call;
            this.channel = channel;
            this.draft = draft;
            this.parent = parent;
        }
    }
}
