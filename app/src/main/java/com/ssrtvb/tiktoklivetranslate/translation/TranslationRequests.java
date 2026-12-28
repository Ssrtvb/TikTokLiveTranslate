package com.ssrtvb.tiktoklivetranslate.translation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * UI-thread ownership of shared, unfinished translations. Successful text belongs to history,
 * not this module. Callbacks run on the supplied UI executor and may commit history before the
 * in-flight group disappears. Public operations, including cancellation, belong to that thread.
 * Validity predicates retain the dispatcher contract: quick and safe on any thread.
 */
public final class TranslationRequests {
    private static final int SUBSCRIBER_LIMIT = 128;
    private static final AtomicLong NEXT_EXECUTION = new AtomicLong();
    private final TranslationDispatcher dispatcher;
    private final Consumer<Runnable> postToUi;
    private final Map<Object, Job> inFlight = new LinkedHashMap<>();
    private long generation;

    public TranslationRequests(TranslationDispatcher dispatcher, Consumer<Runnable> postToUi) {
        if (dispatcher == null || postToUi == null) throw new NullPointerException();
        this.dispatcher = dispatcher;
        this.postToUi = postToUi;
    }

    /** The first subscriber owns the work and its queue-inclusive timeout budget. */
    public TranslationDispatcher.Cancelable request(Object key, boolean outgoing, BooleanSupplier valid,
            long timeoutMillis, TranslationDispatcher.ProgressWork work, TranslationDispatcher.Callback callback) {
        if (key == null || valid == null || work == null || callback == null) {
            throw new IllegalArgumentException("Translation requires a key, validity, work and callback");
        }
        if (timeoutMillis <= 0 || timeoutMillis > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Translation timeout must be positive and finite");
        }
        pruneInvalid();
        Job job = inFlight.get(key);
        Subscription subscriber = new Subscription(valid, callback);
        if (!subscriber.alive()) { subscriber.cancelled = true; return subscriber; }
        if (job != null) {
            if (job.size() >= SUBSCRIBER_LIMIT) {
                reject(subscriber, "Too many subscribers for this translation");
                return subscriber;
            }
            if (outgoing && !job.outgoing && !job.completing && !dispatcher.promote(job.executionKey)) {
                reject(subscriber, "Outgoing translation queue is full");
                return subscriber;
            }
            job.outgoing |= outgoing;
            subscriber.job = job;
            job.add(subscriber);
            if (job.latestProgress != null && !job.completing) {
                deliverProgress(job, subscriber, job.latestProgress, job.progressSequence);
            }
            return subscriber;
        }
        job = new Job(key, outgoing, generation);
        subscriber.job = job;
        job.add(subscriber);
        inFlight.put(key, job);
        Job submitted = job;
        try {
            job.request = dispatcher.submit(job.executionKey, outgoing, job::hasSubscribers, timeoutMillis, work,
                    new TranslationDispatcher.Callback() {
                        @Override public void completed(String value, Throwable error) {
                            postToUi.accept(() -> complete(submitted, value, error));
                        }
                        @Override public void progressed(String value) { queueProgress(submitted, value); }
                    });
            // A direct executor or synchronous rejection can complete during submit().
            if (!job.active) job.request.cancel();
        } catch (RejectedExecutionException failure) {
            postToUi.accept(() -> complete(submitted, null, failure));
        }
        return subscriber;
    }

    /** A settings test must execute work and cannot join any business or previous test request. */
    public TranslationDispatcher.Cancelable requestIsolated(boolean outgoing, BooleanSupplier valid, long timeoutMillis,
            TranslationDispatcher.ProgressWork work, TranslationDispatcher.Callback callback) {
        return request(new Object(), outgoing, valid, timeoutMillis, work, callback);
    }

    /** Cancels runtime only; the caller owns and retains successful history independently. */
    public void clear() {
        generation++;
        List<Job> jobs = new ArrayList<>(inFlight.values());
        // Invalidate every group before cancelling any scheduler subscription. Cancellation can
        // dispatch another queued job, so invalidating one group at a time would leave a gap.
        for (Job job : jobs) job.active = false;
        inFlight.clear();
        dispatcher.clear();
        for (Job job : jobs) retire(job);
    }

    private void reject(Subscription subscriber, String message) {
        long submittedGeneration = generation;
        postToUi.accept(() -> {
            if (submittedGeneration != generation || !subscriber.alive()) return;
            subscriber.completed = true;
            try { subscriber.callback.completed(null, new RejectedExecutionException(message)); }
            catch (Throwable ignored) { /* A view callback cannot stop other translations. */ }
        });
    }

    private void pruneInvalid() {
        for (Job job : new ArrayList<>(inFlight.values())) {
            job.prune();
            if (!job.completing && job.size() == 0) retire(job);
        }
    }

    private boolean current(Job job) {
        return job.active && job.generation == generation && inFlight.get(job.key) == job;
    }

    private void retire(Job job) {
        job.active = false;
        if (inFlight.get(job.key) == job) inFlight.remove(job.key);
        for (Subscription subscriber : job.snapshot()) subscriber.cancelled = true;
        job.clear();
        if (job.request != null) job.request.cancel();
    }

    private void queueProgress(Job job, String value) {
        synchronized (job) {
            if (!job.active) return;
            job.queuedProgress = value;
            if (job.progressPosted) return;
            job.progressPosted = true;
        }
        postToUi.accept(() -> {
            String snapshot;
            synchronized (job) {
                snapshot = job.queuedProgress;
                job.queuedProgress = null;
                job.progressPosted = false;
            }
            if (!current(job) || job.completing || snapshot == null || snapshot.equals(job.latestProgress)) return;
            job.latestProgress = snapshot;
            long sequence = ++job.progressSequence;
            for (Subscription subscriber : job.snapshot()) deliverProgress(job, subscriber, snapshot, sequence);
            job.prune();
            if (current(job) && job.size() == 0) retire(job);
        });
    }

    private void deliverProgress(Job job, Subscription subscriber, String value, long sequence) {
        if (!current(job) || !subscriber.alive() || subscriber.progressSequence >= sequence) return;
        subscriber.progressSequence = sequence;
        try { subscriber.callback.progressed(value); }
        catch (Throwable ignored) { /* Optional progress cannot prevent the final result. */ }
    }

    private void complete(Job job, String value, Throwable error) {
        if (!current(job) || job.completing) return;
        job.completing = true;
        // Failed work has no history commit to bridge. An immediate retry starts a new task.
        if (error != null) inFlight.remove(job.key);
        try {
            while (job.active && job.generation == generation) {
                List<Subscription> subscribers = job.snapshot();
                boolean delivered = false;
                for (Subscription subscriber : subscribers) {
                    if (!job.active || job.generation != generation) return;
                    if (!subscriber.alive()) continue;
                    subscriber.completed = true;
                    delivered = true;
                    try { subscriber.callback.completed(value, error); }
                    catch (Throwable ignored) { /* Keep completing the remaining valid views. */ }
                }
                // A success callback may add another subscriber before it commits history.
                // Include it in this completion rather than starting a second HTTP request.
                job.prune();
                if (!delivered || job.size() == 0) break;
            }
        } finally {
            retire(job);
        }
    }

    private static final class Job {
        final Object key;
        final String executionKey = "translation-request:" + NEXT_EXECUTION.incrementAndGet();
        final long generation;
        final ArrayList<Subscription> subscribers = new ArrayList<>();
        volatile boolean active = true;
        boolean outgoing, completing;
        String latestProgress, queuedProgress;
        long progressSequence;
        boolean progressPosted;
        TranslationDispatcher.Cancelable request;

        Job(Object key, boolean outgoing, long generation) {
            this.key = key; this.outgoing = outgoing; this.generation = generation;
        }
        synchronized void add(Subscription subscriber) { subscribers.add(subscriber); }
        synchronized int size() { return subscribers.size(); }
        synchronized List<Subscription> snapshot() { return new ArrayList<>(subscribers); }
        synchronized void remove(Subscription subscriber) { subscribers.remove(subscriber); }
        synchronized void prune() { subscribers.removeIf(subscriber -> !subscriber.alive()); }
        synchronized void clear() {
            subscribers.clear();
            latestProgress = queuedProgress = null;
        }
        boolean hasSubscribers() {
            if (!active) return false;
            for (Subscription subscriber : snapshot()) if (subscriber.alive()) return true;
            return false;
        }
    }

    private final class Subscription implements TranslationDispatcher.Cancelable {
        final BooleanSupplier valid;
        final TranslationDispatcher.Callback callback;
        volatile boolean cancelled, completed;
        long progressSequence;
        Job job;

        Subscription(BooleanSupplier valid, TranslationDispatcher.Callback callback) {
            this.valid = valid; this.callback = callback;
        }
        boolean alive() {
            if (cancelled || completed) return false;
            try { return valid.getAsBoolean(); }
            catch (Throwable ignored) { return false; }
        }
        @Override public void cancel() {
            cancelled = true;
            if (job == null) return;
            job.remove(this);
            job.prune();
            if (!job.completing && job.size() == 0) retire(job);
        }
    }
}
