package com.huayu.tiktoklivetranslate;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Bounded, Android-free translation scheduling. Callbacks can run on any thread; callers post
 * results to the UI and recheck their binding there. Changing the limit never cancels an HTTP
 * request already running. clear() also retains those slots until their work actually finishes.
 */
final class TranslationDispatcher implements AutoCloseable {
    static final int DEFAULT_CONCURRENCY = 2;
    static final int MAX_CONCURRENCY = 10;
    static final int INCOMING_LIMIT = 32;
    static final int OUTGOING_LIMIT = 8;
    private static final int SUBSCRIBER_LIMIT = 128;
    private static final int CACHE_LIMIT = 512;
    private static final long CACHE_TTL_MS = 10 * 60_000L;

    interface Callback {
        void completed(String value, Throwable error);
        default void completed(String value, Throwable error, boolean fromCache) { completed(value, error); }
        default void progressed(String value) { }
    }

    interface Cancelable {
        void cancel();
    }

    interface TimedWork {
        String call(long remainingMillis) throws Exception;
    }

    interface ProgressWork {
        String call(long remainingMillis, Consumer<String> progress) throws Exception;
    }

    private final ScheduledExecutorService executor;
    private final boolean ownsExecutor;
    private final LongSupplier clock;
    private final Map<String, Job> pending = new LinkedHashMap<>();
    private final ArrayDeque<Job> outgoing = new ArrayDeque<>();
    private final ArrayDeque<Job> incoming = new ArrayDeque<>();
    private final LinkedHashMap<String, Cached> cache = new LinkedHashMap<>(16, .75f, true);
    private int concurrency;
    private int running;
    private long generation;
    private long incomingPausedUntil = Long.MIN_VALUE;
    private ScheduledFuture<?> wake;
    private boolean closed;

    TranslationDispatcher() { this(DEFAULT_CONCURRENCY); }

    TranslationDispatcher(int concurrency) {
        this(concurrency, newExecutor(),
                () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()), true);
    }

    /** The injected executor belongs to its caller, including after close(). */
    TranslationDispatcher(int concurrency, ScheduledExecutorService executor, LongSupplier clock) {
        this(concurrency, executor, clock, false);
    }

    private TranslationDispatcher(int concurrency, ScheduledExecutorService executor,
                                  LongSupplier clock, boolean ownsExecutor) {
        if (executor == null || clock == null) throw new NullPointerException();
        this.executor = executor;
        this.clock = clock;
        this.ownsExecutor = ownsExecutor;
        this.concurrency = clampConcurrency(concurrency);
    }

    static int clampConcurrency(int value) { return Math.max(1, Math.min(MAX_CONCURRENCY, value)); }

    synchronized int concurrency() { return concurrency; }

    void setConcurrency(int value) {
        synchronized (this) { concurrency = clampConcurrency(value); }
        dispatch();
    }

    /**
     * key includes the model configuration, target language and exact original text. Work for an
     * existing key is shared; cancelling one subscriber does not cancel the others. A false valid
     * predicate drops that subscriber silently. Predicates must be quick and safe on any thread.
     */
    Cancelable submit(String key, boolean isOutgoing, BooleanSupplier valid,
                      Callable<String> work, Callback callback) {
        if (work == null) throw new IllegalArgumentException("Translation requires work");
        return submitInternal(key, isOutgoing, valid, 0, (remaining, progress) -> work.call(), callback);
    }

    /** The budget starts at submission and includes queueing as well as the HTTP request. */
    Cancelable submit(String key, boolean isOutgoing, BooleanSupplier valid, long timeoutMillis,
                      TimedWork work, Callback callback) {
        if (work == null) throw new IllegalArgumentException("Translation requires work");
        return submit(key, isOutgoing, valid, timeoutMillis, (remaining, progress) -> work.call(remaining), callback);
    }

    /** Progress contains the latest full snapshot, never a successful result or cache entry. */
    Cancelable submit(String key, boolean isOutgoing, BooleanSupplier valid, long timeoutMillis,
                      ProgressWork work, Callback callback) {
        if (timeoutMillis <= 0 || timeoutMillis > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Translation timeout must be positive and finite");
        }
        return submitInternal(key, isOutgoing, valid, timeoutMillis, work, callback);
    }

    private Cancelable submitInternal(String key, boolean isOutgoing, BooleanSupplier valid, long timeoutMillis,
                                      ProgressWork work, Callback callback) {
        if (key == null || key.isEmpty() || valid == null || work == null || callback == null) {
            throw new IllegalArgumentException("Translation requires a key, validity, work and callback");
        }
        Subscription subscription;
        String hit = null;
        Throwable rejected = null;
        Job replay = null;
        String snapshot = null;
        long sequence = 0;
        synchronized (this) {
            subscription = new Subscription(valid, callback, generation);
            if (closed) {
                throw new RejectedExecutionException("Translation dispatcher is closed");
            } else {
                if (!alive(subscription)) return subscription;
                pruneQueues();
                expireCache();
                Cached cached = cache.get(key);
                Job existing = pending.get(key);
                if (cached != null) {
                    hit = cached.value;
                } else if (existing != null) {
                    existing.subscribers.removeIf(item -> !alive(item));
                    if (existing.subscribers.size() >= SUBSCRIBER_LIMIT) {
                        rejected = new RejectedExecutionException("Too many subscribers for this translation");
                    } else if (isOutgoing && !existing.outgoing && !existing.started
                            && outgoing.size() >= OUTGOING_LIMIT) {
                        rejected = new RejectedExecutionException("Outgoing translation queue is full");
                    } else {
                        try {
                            scheduleDeadline(existing);
                            existing.subscribers.add(subscription);
                            subscription.job = existing;
                            replay = existing;
                            snapshot = existing.progress;
                            sequence = existing.progressSequence;
                            if (isOutgoing && !existing.outgoing) {
                                if (!existing.started) incoming.remove(existing);
                                existing.outgoing = true;
                                if (!existing.started) outgoing.addLast(existing);
                            }
                        } catch (RejectedExecutionException failure) {
                            rejected = failure;
                        }
                    }
                } else if ((isOutgoing ? outgoing.size() : incoming.size())
                        >= (isOutgoing ? OUTGOING_LIMIT : INCOMING_LIMIT)) {
                    rejected = new RejectedExecutionException(isOutgoing
                            ? "Outgoing translation queue is full" : "Incoming translation queue is full");
                } else {
                    long now = clock.getAsLong();
                    long deadline = timeoutMillis == 0 ? Long.MAX_VALUE
                            : now > Long.MAX_VALUE - timeoutMillis ? Long.MAX_VALUE : now + timeoutMillis;
                    Job job = new Job(key, isOutgoing, work, generation, deadline);
                    try {
                        scheduleDeadline(job);
                        job.subscribers.add(subscription);
                        subscription.job = job;
                        pending.put(key, job);
                        (isOutgoing ? outgoing : incoming).addLast(job);
                    } catch (RejectedExecutionException failure) {
                        rejected = failure;
                    }
                }
            }
        }
        if (hit != null || rejected != null) deliver(subscription, hit, rejected, hit != null);
        else if (snapshot != null) deliverProgress(subscription, replay, snapshot, sequence);
        dispatch();
        return subscription;
    }

    /** Pauses automatic incoming requests only. Explicit outgoing translations remain available. */
    void pauseIncoming(long millis) {
        synchronized (this) {
            if (closed || millis <= 0) return;
            long now = clock.getAsLong();
            long until = now > Long.MAX_VALUE - millis ? Long.MAX_VALUE : now + millis;
            incomingPausedUntil = Math.max(incomingPausedUntil, until);
            cancelWake();
        }
        dispatch();
    }

    /** Invalidates queued work, subscribers and cached results from the previous room/config. */
    synchronized void clear() {
        clearLocked();
    }

    private void clearLocked() {
        generation++;
        for (Job job : pending.values()) {
            job.terminal = true;
            cancelDeadline(job);
            for (Subscription item : job.subscribers) item.cancelled = true;
            job.subscribers.clear();
        }
        pending.clear();
        outgoing.clear();
        incoming.clear();
        cache.clear();
        incomingPausedUntil = Long.MIN_VALUE;
        cancelWake();
    }

    @Override public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            clearLocked();
        }
        if (ownsExecutor) executor.shutdownNow();
    }

    private void dispatch() {
        List<Job> start = new ArrayList<>();
        synchronized (this) {
            if (closed) return;
            pruneQueues();
            while (running < concurrency) {
                Job job = outgoing.pollFirst();
                if (job == null && clock.getAsLong() >= incomingPausedUntil) job = incoming.pollFirst();
                if (job == null) break;
                job.started = true;
                running++;
                start.add(job);
            }
            scheduleWake();
        }
        for (Job job : start) {
            try { executor.execute(() -> run(job)); }
            catch (RejectedExecutionException error) { finish(job, null, error); }
        }
    }

    private void run(Job job) {
        String value = null;
        Throwable error = null;
        try {
            final long remaining;
            synchronized (this) {
                if (closed || job.terminal || job.generation != generation || !hasSubscribers(job)) {
                    throw new CancellationException();
                }
                remaining = remaining(job);
                if (remaining <= 0) throw timeout();
                // execute() may not have run yet when the user lowers the setting. Slots
                // reserved by dispatch() are not HTTP calls until they pass this check.
                boolean paused = !job.outgoing && clock.getAsLong() < incomingPausedUntil;
                if (running > concurrency || paused) {
                    ArrayDeque<Job> queue = job.outgoing ? outgoing : incoming;
                    int limit = job.outgoing ? OUTGOING_LIMIT : INCOMING_LIMIT;
                    pruneQueues();
                    if (queue.size() >= limit) {
                        throw new RejectedExecutionException("Translation queue is full after changing concurrency");
                    }
                    running--;
                    job.started = false;
                    queue.addFirst(job);
                    if (paused) scheduleWake();
                    // Another reserved/running task still owns at least one allowed slot.
                    // Its completion (or the cooldown timer) dispatches this job; dispatching
                    // immediately here would spin.
                    return;
                }
            }
            value = job.work.call(remaining, snapshot -> progress(job, snapshot));
            if (value == null || value.trim().isEmpty()) throw new IOException("Translation returned empty text");
        } catch (Throwable failure) {
            error = failure;
        }
        finish(job, value, error);
    }

    private void finish(Job job, String value, Throwable error) {
        List<Subscription> subscribers;
        synchronized (this) {
            running--;
            cancelDeadline(job);
            if (pending.get(job.key) == job) pending.remove(job.key);
            if (!job.terminal && remaining(job) <= 0) {
                value = null;
                error = timeout();
            }
            subscribers = job.terminal ? new ArrayList<>() : new ArrayList<>(job.subscribers);
            job.subscribers.clear();
            if (!closed && !job.terminal && job.generation == generation && error == null) {
                expireCache();
                cache.put(job.key, new Cached(value, clock.getAsLong()));
                while (cache.size() > CACHE_LIMIT) cache.remove(cache.keySet().iterator().next());
            }
            job.terminal = true;
        }
        // Callers may apply a Retry-After pause here before more automatic work starts.
        for (Subscription item : subscribers) deliver(item, value, error, false);
        dispatch();
    }

    private void deliver(Subscription item, String value, Throwable error, boolean fromCache) {
        // A timeout may complete on a different worker while a progress callback is running.
        // Serialize each subscription without invoking client code under the dispatcher lock.
        synchronized (item.callbackLock) {
            synchronized (this) {
                if (closed || item.completed || item.generation != generation || !alive(item)) return;
                item.completed = true;
            }
            try { item.callback.completed(value, error, fromCache); }
            catch (Throwable ignored) { /* A UI callback must not stall the remaining requests. */ }
        }
    }

    private void progress(Job job, String value) {
        if (value == null) return;
        List<Subscription> subscribers;
        long sequence;
        synchronized (this) {
            if (!currentProgress(job) || value.equals(job.progress)) return;
            job.progress = value;
            sequence = ++job.progressSequence;
            job.subscribers.removeIf(item -> !alive(item));
            subscribers = new ArrayList<>(job.subscribers);
        }
        for (Subscription item : subscribers) deliverProgress(item, job, value, sequence);
    }

    private void deliverProgress(Subscription item, Job job, String value, long sequence) {
        synchronized (item.callbackLock) {
            synchronized (this) {
                if (!currentProgress(job) || item.completed || item.generation != generation
                        || !alive(item) || !job.subscribers.contains(item)
                        || sequence != job.progressSequence || sequence <= item.progressSequence) return;
                item.progressSequence = sequence;
            }
            try { item.callback.progressed(value); }
            catch (Throwable ignored) { /* Progress is optional; keep delivering the final result. */ }
        }
    }

    /** Call while holding the dispatcher lock; delayed timers must not permit late snapshots. */
    private boolean currentProgress(Job job) {
        return !closed && !job.terminal && job.generation == generation
                && pending.get(job.key) == job && remaining(job) > 0;
    }

    private boolean alive(Subscription item) {
        if (item.cancelled) return false;
        try { return item.valid.getAsBoolean(); }
        catch (Throwable ignored) { return false; }
    }

    private boolean hasSubscribers(Job job) {
        job.subscribers.removeIf(item -> !alive(item));
        return !job.subscribers.isEmpty();
    }

    private void pruneQueues() {
        prune(outgoing);
        prune(incoming);
    }

    private void prune(ArrayDeque<Job> queue) {
        Iterator<Job> iterator = queue.iterator();
        while (iterator.hasNext()) {
            Job job = iterator.next();
            if (!hasSubscribers(job)) {
                iterator.remove();
                if (pending.get(job.key) == job) pending.remove(job.key);
                job.terminal = true;
                cancelDeadline(job);
            }
        }
    }

    private long remaining(Job job) {
        return job.deadline == Long.MAX_VALUE ? Long.MAX_VALUE : job.deadline - clock.getAsLong();
    }

    private static SocketTimeoutException timeout() { return new SocketTimeoutException("Translation timed out"); }

    /** Every active job gets one timer; a cancelled final subscriber releases that timer. */
    private void scheduleDeadline(Job job) {
        if (job.deadline == Long.MAX_VALUE || job.deadlineTask != null || job.terminal) return;
        job.deadlineTask = executor.schedule(() -> expire(job), Math.max(0, remaining(job)), TimeUnit.MILLISECONDS);
    }

    private void cancelDeadline(Job job) {
        if (job.deadlineTask == null) return;
        job.deadlineTask.cancel(false);
        job.deadlineTask = null;
    }

    private void expire(Job job) {
        List<Subscription> subscribers;
        synchronized (this) {
            if (job.terminal || closed || job.generation != generation) return;
            job.terminal = true;
            cancelDeadline(job);
            if (pending.get(job.key) == job) pending.remove(job.key);
            outgoing.remove(job);
            incoming.remove(job);
            subscribers = new ArrayList<>(job.subscribers);
            job.subscribers.clear();
            // A running or reserved worker retains its slot until run()/finish() actually ends.
        }
        for (Subscription item : subscribers) deliver(item, null, timeout(), false);
        dispatch();
    }

    private void expireCache() {
        long now = clock.getAsLong();
        cache.values().removeIf(value -> now - value.at >= CACHE_TTL_MS);
    }

    private void scheduleWake() {
        long now = clock.getAsLong();
        if (incoming.isEmpty() || now >= incomingPausedUntil) {
            cancelWake();
            return;
        }
        if (wake != null) return;
        try {
            wake = executor.schedule(() -> {
                synchronized (TranslationDispatcher.this) { wake = null; }
                dispatch();
            }, incomingPausedUntil - now, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // A caller-owned executor can be shut down independently.
        }
    }

    private void cancelWake() {
        if (wake == null) return;
        wake.cancel(false);
        wake = null;
    }

    private static ScheduledExecutorService newExecutor() {
        AtomicInteger number = new AtomicInteger();
        // Up to MAX_CONCURRENCY workers may block in HTTP. Keep one thread available for timers.
        ScheduledThreadPoolExecutor pool = new ScheduledThreadPoolExecutor(MAX_CONCURRENCY + 1, runnable -> {
            Thread thread = new Thread(runnable, "tlt-live-translation-" + number.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        pool.setRemoveOnCancelPolicy(true);
        return pool;
    }

    private final class Subscription implements Cancelable {
        final BooleanSupplier valid;
        final Callback callback;
        final long generation;
        final Object callbackLock = new Object();
        volatile boolean cancelled;
        boolean completed;
        long progressSequence;
        Job job;

        Subscription(BooleanSupplier valid, Callback callback, long generation) {
            this.valid = valid;
            this.callback = callback;
            this.generation = generation;
        }

        @Override public void cancel() {
            synchronized (TranslationDispatcher.this) {
                cancelled = true;
                if (job != null) {
                    job.subscribers.remove(this);
                    if (!hasSubscribers(job)) cancelDeadline(job);
                }
            }
            dispatch();
        }
    }

    private static final class Job {
        final String key;
        boolean outgoing;
        final ProgressWork work;
        final long generation;
        final long deadline;
        final List<Subscription> subscribers = new ArrayList<>();
        boolean started;
        boolean terminal;
        String progress;
        long progressSequence;
        ScheduledFuture<?> deadlineTask;

        Job(String key, boolean outgoing, ProgressWork work, long generation, long deadline) {
            this.key = key;
            this.outgoing = outgoing;
            this.work = work;
            this.generation = generation;
            this.deadline = deadline;
        }
    }

    private static final class Cached {
        final String value;
        final long at;
        Cached(String value, long at) { this.value = value; this.at = at; }
    }
}
