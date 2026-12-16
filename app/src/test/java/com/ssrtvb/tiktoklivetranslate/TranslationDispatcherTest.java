package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class TranslationDispatcherTest {
    private static final TranslationDispatcher.Callback IGNORE = (value, error) -> { };

    @Test public void sharedWorkEndsWithoutRetainingSuccessfulResults() throws Exception {
        ScheduledExecutorService workers = Executors.newScheduledThreadPool(2);
        AtomicLong now = new AtomicLong(1_000);
        try (TranslationDispatcher queue = new TranslationDispatcher(1, workers, now::get)) {
            Semaphore finish = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            AtomicInteger calls = new AtomicInteger();
            ProgressRecorder first = new ProgressRecorder();
            queue.submit("metadata", false, () -> true, 5_000, (remaining, progress) -> {
                calls.incrementAndGet();
                started.countDown();
                finish.acquire();
                return "first";
            }, first);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            ProgressRecorder shared = new ProgressRecorder();
            queue.submit("metadata", false, () -> true, 5_000,
                    (remaining, progress) -> { calls.incrementAndGet(); return "wrong"; }, shared);
            finish.release();
            assertEquals("first", first.result.get(2, TimeUnit.SECONDS));
            assertEquals("first", shared.result.get(2, TimeUnit.SECONDS));
            assertEquals("concurrent subscribers share one execution", 1, calls.get());

            ProgressRecorder fresh = new ProgressRecorder();
            queue.submit("metadata", false, () -> true, 5_000,
                    (remaining, progress) -> { calls.incrementAndGet(); return "second"; }, fresh);
            assertEquals("second", fresh.result.get(2, TimeUnit.SECONDS));
            assertEquals("the scheduler does not retain completed results", 2, calls.get());
            assertTrue(fresh.progress.isEmpty());

            now.addAndGet(TimeUnit.DAYS.toMillis(1) + 1);
            ProgressRecorder later = new ProgressRecorder();
            queue.submit("metadata", false, () -> true, 5_000,
                    (remaining, progress) -> { calls.incrementAndGet(); return "third"; }, later);
            assertEquals("third", later.result.get(2, TimeUnit.SECONDS));
            assertEquals(3, calls.get());
            assertTrue(later.progress.isEmpty());

            assertEquals("result 4", request(queue, "other metadata", calls));
            assertEquals("result 5", request(queue, "metadata", calls));
        } finally { workers.shutdownNow(); }
    }

    @Test public void progressIsSharedReplayedAndNeverLeaksIntoLaterExecutions() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            Semaphore finish = new Semaphore(0);
            AtomicReference<Consumer<String>> emit = new AtomicReference<>();
            CountDownLatch started = new CountDownLatch(1);
            AtomicInteger calls = new AtomicInteger();
            ProgressRecorder first = new ProgressRecorder();
            TranslationDispatcher.Cancelable subscription = queue.submit("progress shared", false, () -> true,
                    5_000, (remaining, progress) -> {
                        calls.incrementAndGet();
                        emit.set(progress);
                        progress.accept("Bon");
                        started.countDown();
                        finish.acquire();
                        return "Bonjour";
                    }, first);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            assertEquals("Bon", take(first.progress));
            assertFalse(first.result.isDone());

            ProgressRecorder second = new ProgressRecorder();
            queue.submit("progress shared", false, () -> true, 5_000, (remaining, progress) -> {
                fail("A partial snapshot must share the in-flight work, not start another request");
                return "wrong";
            }, second);
            assertEquals("Bon", take(second.progress));
            assertFalse(second.result.isDone());
            subscription.cancel();
            emit.get().accept("Bonjour");
            assertEquals("Bonjour", take(second.progress));
            assertTrue(first.progress.isEmpty());
            finish.release();
            assertEquals("Bonjour", second.result.get(2, TimeUnit.SECONDS));
            emit.get().accept("late snapshot");
            assertTrue(second.progress.isEmpty());
            assertFalse(first.result.isDone());

            ProgressRecorder fresh = new ProgressRecorder();
            queue.submit("progress shared", false, () -> true, 5_000,
                    (remaining, progress) -> { calls.incrementAndGet(); return "fresh"; }, fresh);
            assertEquals("fresh", fresh.result.get(2, TimeUnit.SECONDS));
            assertTrue(fresh.progress.isEmpty());
            assertEquals(2, calls.get());
        }
    }

    @Test public void progressAfterCancellationInvalidBindingOrClearIsDiscarded() throws Exception {
        for (String action : new String[]{"cancel", "invalid", "clear"}) {
            try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
                Semaphore finish = new Semaphore(0);
                CountDownLatch started = new CountDownLatch(1);
                AtomicBoolean valid = new AtomicBoolean(true);
                AtomicReference<Consumer<String>> emit = new AtomicReference<>();
                ProgressRecorder callback = new ProgressRecorder();
                TranslationDispatcher.Cancelable subscription = queue.submit("obsolete", false, valid::get,
                        5_000, (remaining, progress) -> {
                            emit.set(progress);
                            progress.accept("first");
                            started.countDown();
                            finish.acquire();
                            return "obsolete final";
                        }, callback);
                assertTrue(action, started.await(2, TimeUnit.SECONDS));
                assertEquals(action, "first", take(callback.progress));
                if (action.equals("cancel")) subscription.cancel();
                else if (action.equals("invalid")) valid.set(false);
                else queue.clear();
                emit.get().accept("must not render");
                finish.release();
                assertEquals("result 1", request(queue, "barrier", new AtomicInteger()));
                assertTrue(action, callback.progress.isEmpty());
                assertFalse(action, callback.result.isDone());
            }
        }
    }

    @Test public void progressPastDeadlineAndAfterTimeoutCannotBecomeAFinalResult() throws Exception {
        ScheduledExecutorService workers = Executors.newScheduledThreadPool(2);
        AtomicLong now = new AtomicLong(1_000);
        try (TranslationDispatcher queue = new TranslationDispatcher(1, workers, now::get)) {
            Semaphore finish = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            AtomicReference<Consumer<String>> emit = new AtomicReference<>();
            ProgressRecorder callback = new ProgressRecorder();
            queue.submit("deadline progress", false, () -> true, 150, (remaining, progress) -> {
                emit.set(progress);
                progress.accept("partial");
                started.countDown();
                finish.acquire();
                return "late final";
            }, callback);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            assertEquals("partial", take(callback.progress));
            // Suppress progress on the budget itself even before the scheduled timer gets CPU.
            now.addAndGet(151);
            emit.get().accept("after budget");
            try { callback.result.get(2, TimeUnit.SECONDS); fail("Expected timeout"); }
            catch (java.util.concurrent.ExecutionException error) {
                assertTrue(error.getCause() instanceof SocketTimeoutException);
            }
            emit.get().accept("after timeout");
            assertTrue(callback.progress.isEmpty());
            finish.release();
            AtomicInteger calls = new AtomicInteger();
            assertEquals("result 1", request(queue, "deadline progress", calls));
            assertEquals(1, calls.get());
        } finally { workers.shutdownNow(); }
    }

    @Test public void progressCallbacksRunOutsideTheDispatcherLockAndMayClearSharedWork() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            Semaphore finish = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            AtomicReference<Consumer<String>> emit = new AtomicReference<>();
            AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
            AtomicInteger staleCallbacks = new AtomicInteger();
            CompletableFuture<String> fresh = new CompletableFuture<>();
            queue.submit("reentrant progress", false, () -> true, 5_000, (remaining, progress) -> {
                emit.set(progress);
                started.countDown();
                finish.acquire();
                return "stale final";
            }, new TranslationDispatcher.Callback() {
                @Override public void progressed(String value) {
                    try {
                        assertFalse("A UI callback must not hold the queue lock", Thread.holdsLock(queue));
                        queue.clear();
                        queue.submit("reentrant progress", false, () -> true, () -> "fresh",
                                (result, error) -> fresh.complete(result));
                    } catch (Throwable error) { callbackFailure.set(error); }
                }
                @Override public void completed(String value, Throwable error) { staleCallbacks.incrementAndGet(); }
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));
            queue.submit("reentrant progress", false, () -> true, 5_000,
                    (remaining, progress) -> "wrong", new TranslationDispatcher.Callback() {
                        @Override public void progressed(String value) { staleCallbacks.incrementAndGet(); }
                        @Override public void completed(String value, Throwable error) { staleCallbacks.incrementAndGet(); }
                    });
            emit.get().accept("partial");
            finish.release();
            assertEquals("fresh", fresh.get(2, TimeUnit.SECONDS));
            assertNull(callbackFailure.get());
            assertEquals(0, staleCallbacks.get());
        }
    }

    @Test public void progressCompletionWaitsForAnActiveCallbackAndRejectsLaterSnapshots() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(2)) {
            Semaphore finish = new Semaphore(0);
            Semaphore releaseProgress = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch enteredProgress = new CountDownLatch(1);
            AtomicReference<Consumer<String>> emit = new AtomicReference<>();
            BlockingQueue<String> events = new LinkedBlockingQueue<>();
            CompletableFuture<String> result = new CompletableFuture<>();
            queue.submit("serialized progress", false, () -> true, 5_000, (remaining, progress) -> {
                emit.set(progress);
                started.countDown();
                finish.acquire();
                return "final";
            }, new TranslationDispatcher.Callback() {
                @Override public void progressed(String value) {
                    events.add("progress starts");
                    enteredProgress.countDown();
                    try { releaseProgress.acquire(); }
                    catch (InterruptedException error) { Thread.currentThread().interrupt(); }
                    events.add("progress ends");
                }
                @Override public void completed(String value, Throwable error) {
                    events.add("completed");
                    if (error == null) result.complete(value);
                    else result.completeExceptionally(error);
                }
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));
            CompletableFuture<Void> producer = CompletableFuture.runAsync(() -> emit.get().accept("partial"));
            assertTrue(enteredProgress.await(2, TimeUnit.SECONDS));
            finish.release();
            // Work completion releases its slot before waiting for its subscriber callback.
            // Another independent request must still be able to run while that callback is blocked.
            assertEquals("result 1", request(queue, "independent", new AtomicInteger()));
            assertFalse(result.isDone());
            releaseProgress.release();
            producer.get(2, TimeUnit.SECONDS);
            assertEquals("final", result.get(2, TimeUnit.SECONDS));
            emit.get().accept("late");
            assertEquals("progress starts", take(events));
            assertEquals("progress ends", take(events));
            assertEquals("completed", take(events));
            assertTrue(events.isEmpty());
        }
    }

    @Test public void queuedDeadlineReportsTimeoutWithoutRequestingOrFreeingRunningSlots() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            Semaphore hold = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            queue.submit("occupied", false, () -> true, () -> {
                started.countDown();
                hold.acquire();
                return "occupied";
            }, IGNORE);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            AtomicInteger calls = new AtomicInteger();
            CompletableFuture<Throwable> expired = new CompletableFuture<>();
            queue.submit("queued with deadline", false, () -> true, 100, remaining -> {
                calls.incrementAndGet();
                return "must not request";
            }, (value, error) -> expired.complete(error));
            assertTrue(expired.get(2, TimeUnit.SECONDS) instanceof SocketTimeoutException);
            assertEquals(0, calls.get());
            CountDownLatch nextStarted = new CountDownLatch(1);
            CompletableFuture<String> next = new CompletableFuture<>();
            queue.submit("after expiration", false, () -> true, () -> {
                nextStarted.countDown();
                return "next";
            }, (value, error) -> next.complete(value));
            assertFalse(nextStarted.await(75, TimeUnit.MILLISECONDS));
            hold.release();
            assertEquals("next", next.get(2, TimeUnit.SECONDS));
            assertEquals(0, calls.get());
        }
    }

    @Test public void networkReceivesOnlyTheBudgetRemainingAfterQueueing() throws Exception {
        ScheduledExecutorService workers = Executors.newScheduledThreadPool(2);
        AtomicLong now = new AtomicLong(1_000);
        try (TranslationDispatcher queue = new TranslationDispatcher(1, workers, now::get)) {
            Semaphore hold = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            queue.submit("occupied", false, () -> true, () -> {
                started.countDown();
                hold.acquire();
                return "occupied";
            }, IGNORE);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            CompletableFuture<Long> budget = new CompletableFuture<>();
            CompletableFuture<String> result = new CompletableFuture<>();
            queue.submit("remaining budget", true, () -> true, 15_000, remaining -> {
                budget.complete(remaining);
                return "translated";
            }, (value, error) -> result.complete(value));
            now.addAndGet(4_321);
            hold.release();
            assertEquals(Long.valueOf(10_679), budget.get(2, TimeUnit.SECONDS));
            assertEquals("translated", result.get(2, TimeUnit.SECONDS));
        } finally { workers.shutdownNow(); }
    }

    @Test public void runningDeadlineSuppressesLateSuccessAndKeepsSlotUntilWorkFinishes() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            Semaphore hold = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            AtomicInteger callbacks = new AtomicInteger();
            CompletableFuture<Throwable> expired = new CompletableFuture<>();
            queue.submit("late", true, () -> true, 100, remaining -> {
                started.countDown();
                hold.acquire();
                return "obsolete";
            }, (value, error) -> {
                callbacks.incrementAndGet();
                expired.complete(error);
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));
            assertTrue(expired.get(2, TimeUnit.SECONDS) instanceof SocketTimeoutException);
            CountDownLatch nextStarted = new CountDownLatch(1);
            CompletableFuture<String> fresh = new CompletableFuture<>();
            queue.submit("late", true, () -> true, 2_000, remaining -> {
                nextStarted.countDown();
                return "fresh";
            }, (value, error) -> fresh.complete(value));
            assertFalse(nextStarted.await(75, TimeUnit.MILLISECONDS));
            hold.release();
            assertEquals("fresh", fresh.get(2, TimeUnit.SECONDS));
            assertEquals(1, callbacks.get());
            AtomicInteger laterCalls = new AtomicInteger();
            assertEquals("result 1", request(queue, "late", laterCalls));
            assertEquals(1, laterCalls.get());
        }
    }

    @Test public void deadlinesRunEvenWhenAllTenHttpSlotsAreBlocked() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(10)) {
            Semaphore hold = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(10);
            BlockingQueue<Throwable> expired = new LinkedBlockingQueue<>();
            for (int index = 0; index < 10; index++) {
                queue.submit("blocked " + index, false, () -> true, 250, remaining -> {
                    started.countDown();
                    hold.acquire();
                    return "late";
                }, (value, error) -> expired.add(error));
            }
            assertTrue(started.await(2, TimeUnit.SECONDS));
            for (int index = 0; index < 10; index++) assertTrue(take(expired) instanceof SocketTimeoutException);
            hold.release(10);
        }
    }

    @Test public void cancellingOrClearingTimedWorkRemovesDeadlinesAndSuppressesCallbacks() throws Exception {
        ScheduledThreadPoolExecutor workers = new ScheduledThreadPoolExecutor(2);
        workers.setRemoveOnCancelPolicy(true);
        try (TranslationDispatcher queue = new TranslationDispatcher(1, workers,
                () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))) {
            Semaphore hold = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            queue.submit("occupied", false, () -> true, () -> {
                started.countDown();
                hold.acquire();
                return "occupied";
            }, IGNORE);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            AtomicInteger callbacks = new AtomicInteger();
            TranslationDispatcher.Cancelable cancelled = queue.submit("cancelled", true, () -> true,
                    30_000, remaining -> "must not run", (value, error) -> callbacks.incrementAndGet());
            assertEquals(1, workers.getQueue().size());
            cancelled.cancel();
            assertTrue(workers.getQueue().isEmpty());
            queue.submit("cleared", true, () -> true, 30_000,
                    remaining -> "must not run", (value, error) -> callbacks.incrementAndGet());
            assertEquals(1, workers.getQueue().size());
            queue.clear();
            assertTrue(workers.getQueue().isEmpty());
            hold.release();
            assertEquals("result 1", request(queue, "barrier", new AtomicInteger()));
            assertEquals(0, callbacks.get());
        } finally { workers.shutdownNow(); }
    }

    @Test public void cancellingOneSharedSubscriberKeepsTheOtherSubscribersDeadline() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            Semaphore hold = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            AtomicInteger cancelledCallbacks = new AtomicInteger();
            AtomicInteger duplicateCalls = new AtomicInteger();
            TranslationDispatcher.Cancelable first = queue.submit("shared deadline", true, () -> true,
                    150, remaining -> {
                        started.countDown();
                        hold.acquire();
                        return "late";
                    }, (value, error) -> cancelledCallbacks.incrementAndGet());
            assertTrue(started.await(2, TimeUnit.SECONDS));
            CompletableFuture<Throwable> second = new CompletableFuture<>();
            queue.submit("shared deadline", true, () -> true, 150, remaining -> {
                duplicateCalls.incrementAndGet();
                return "unexpected duplicate";
            }, (value, error) -> second.complete(error));
            first.cancel();
            assertTrue(second.get(2, TimeUnit.SECONDS) instanceof SocketTimeoutException);
            assertEquals(0, cancelledCallbacks.get());
            assertEquals(0, duplicateCalls.get());
            hold.release();
        }
    }

    @Test public void completionPastDeadlineCannotWinAgainstADelayedTimer() throws Exception {
        ScheduledExecutorService workers = Executors.newScheduledThreadPool(2);
        AtomicLong now = new AtomicLong(1_000);
        try (TranslationDispatcher queue = new TranslationDispatcher(1, workers, now::get)) {
            CompletableFuture<Throwable> expired = new CompletableFuture<>();
            queue.submit("late before timer", true, () -> true, 5_000, remaining -> {
                now.addAndGet(5_001);
                return "too late";
            }, (value, error) -> expired.complete(error));
            assertTrue(expired.get(2, TimeUnit.SECONDS) instanceof SocketTimeoutException);
            AtomicInteger calls = new AtomicInteger();
            assertEquals("result 1", request(queue, "late before timer", calls));
            assertEquals(1, calls.get());
        } finally { workers.shutdownNow(); }
    }

    @Test public void changingConcurrencyAppliesWithoutAbortingRunningRequests() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(2)) {
            BlockingQueue<Integer> starts = new LinkedBlockingQueue<>();
            BlockingQueue<Integer> finishes = new LinkedBlockingQueue<>();
            List<Semaphore> permits = new ArrayList<>();
            AtomicInteger active = new AtomicInteger();
            AtomicInteger peak = new AtomicInteger();
            for (int index = 0; index < 7; index++) {
                final int id = index;
                Semaphore permit = new Semaphore(0);
                permits.add(permit);
                queue.submit("key" + id, false, () -> true, () -> {
                    int count = active.incrementAndGet();
                    peak.accumulateAndGet(count, Math::max);
                    starts.add(id);
                    try { permit.acquire(); return "translated"; }
                    finally { active.decrementAndGet(); }
                }, (value, error) -> finishes.add(id));
            }
            int first = take(starts);
            int second = take(starts);
            assertNull(starts.poll(100, TimeUnit.MILLISECONDS));
            queue.setConcurrency(4);
            int third = take(starts);
            int fourth = take(starts);
            assertEquals(4, peak.get());
            queue.setConcurrency(1);
            permits.get(first).release();
            take(finishes);
            assertNull(starts.poll(100, TimeUnit.MILLISECONDS));
            permits.get(second).release();
            permits.get(third).release();
            take(finishes);
            take(finishes);
            assertNull(starts.poll(100, TimeUnit.MILLISECONDS));
            permits.get(fourth).release();
            take(finishes);
            int fifth = take(starts);
            assertEquals(1, active.get());
            assertNull(starts.poll(100, TimeUnit.MILLISECONDS));
            permits.get(fifth).release();
            take(finishes);
            int sixth = take(starts);
            permits.get(sixth).release();
            take(finishes);
            int seventh = take(starts);
            permits.get(seventh).release();
            take(finishes);
            queue.setConcurrency(-100);
            assertEquals(1, queue.concurrency());
            queue.setConcurrency(100);
            assertEquals(10, queue.concurrency());
        }
    }

    @Test public void loweringConcurrencyBeforeExecutorStartsPreventsReservedCallsFromExceedingNewLimit() throws Exception {
        PausedExecutor executor = new PausedExecutor();
        ExecutorService workers = Executors.newFixedThreadPool(4);
        Semaphore permits = new Semaphore(0);
        try (TranslationDispatcher queue = new TranslationDispatcher(4, executor, () -> 0L)) {
            BlockingQueue<Integer> starts = new LinkedBlockingQueue<>();
            BlockingQueue<Integer> finishes = new LinkedBlockingQueue<>();
            AtomicInteger active = new AtomicInteger();
            AtomicInteger peak = new AtomicInteger();
            for (int index = 0; index < 5; index++) {
                final int id = index;
                queue.submit("reserved " + id, false, () -> true, () -> {
                    peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                    starts.add(id);
                    try { permits.acquire(); return "translated"; }
                    finally { active.decrementAndGet(); }
                }, (value, error) -> finishes.add(id));
            }
            List<Runnable> reserved = new ArrayList<>();
            for (int index = 0; index < 4; index++) reserved.add(take(executor.tasks));
            queue.setConcurrency(1);
            for (Runnable task : reserved) workers.execute(task);
            take(starts);
            assertNull(starts.poll(100, TimeUnit.MILLISECONDS));
            assertEquals(1, peak.get());
            assertTrue(executor.tasks.isEmpty());
            permits.release(5);
            take(finishes);
            for (int index = 1; index < 5; index++) {
                workers.execute(take(executor.tasks));
                take(starts);
                take(finishes);
            }
            assertEquals(1, peak.get());
            assertTrue(executor.tasks.isEmpty());
        } finally {
            permits.release(5);
            workers.shutdownNow();
            executor.shutdownNow();
        }
    }

    @Test public void explicitOutgoingWorkRunsBeforeWaitingIncomingComments() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            Semaphore hold = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            queue.submit("first", false, () -> true, () -> {
                started.countDown();
                hold.acquire();
                return "first";
            }, IGNORE);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            BlockingQueue<String> order = new LinkedBlockingQueue<>();
            queue.submit("incoming one", false, () -> true, () -> "incoming one",
                    (value, error) -> order.add(value));
            queue.submit("outgoing", true, () -> true, () -> "outgoing",
                    (value, error) -> order.add(value));
            queue.submit("incoming two", false, () -> true, () -> "incoming two",
                    (value, error) -> order.add(value));
            hold.release();
            assertEquals("outgoing", take(order));
            assertEquals("incoming one", take(order));
            assertEquals("incoming two", take(order));
        }
    }

    @Test public void cooldownAlsoStopsReservedIncomingWorkThatHasNotStartedYet() throws Exception {
        PausedExecutor executor = new PausedExecutor();
        try (TranslationDispatcher queue = new TranslationDispatcher(2, executor,
                () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))) {
            AtomicInteger requests = new AtomicInteger();
            CompletableFuture<String> result = new CompletableFuture<>();
            queue.submit("reserved incoming", false, () -> true, () -> {
                requests.incrementAndGet();
                return "translated";
            }, (value, error) -> result.complete(value));
            Runnable reserved = take(executor.tasks);
            queue.pauseIncoming(200);
            reserved.run();
            assertEquals(0, requests.get());
            assertNull(executor.tasks.poll(75, TimeUnit.MILLISECONDS));
            assertFalse(result.isDone());
            take(executor.tasks).run();
            assertEquals("translated", result.get(2, TimeUnit.SECONDS));
            assertEquals(1, requests.get());
        } finally { executor.shutdownNow(); }
    }

    @Test public void sharedRequestSurvivesOneSubscriberCancelling() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(2)) {
            CountDownLatch started = new CountDownLatch(1);
            Semaphore hold = new Semaphore(0);
            AtomicInteger calls = new AtomicInteger();
            AtomicInteger cancelledCallback = new AtomicInteger();
            TranslationDispatcher.Cancelable first = queue.submit("profile/zh/hello", false, () -> true, () -> {
                calls.incrementAndGet();
                started.countDown();
                hold.acquire();
                return "你好";
            }, (value, error) -> cancelledCallback.incrementAndGet());
            assertTrue(started.await(2, TimeUnit.SECONDS));
            CompletableFuture<String> second = new CompletableFuture<>();
            queue.submit("profile/zh/hello", false, () -> true, () -> {
                fail("The same in-flight request must be shared");
                return "wrong";
            }, (value, error) -> second.complete(value));
            first.cancel();
            hold.release();
            assertEquals("你好", second.get(2, TimeUnit.SECONDS));
            assertEquals(0, cancelledCallback.get());
            assertEquals("result 2", request(queue, "profile/zh/hello", calls));
            assertEquals(2, calls.get());
            assertEquals("result 3", request(queue, "other-profile/zh/hello", calls));
            assertEquals("result 4", request(queue, "profile/en/hello", calls));
        }
    }

    @Test public void repeatedCompletedKeysAlwaysExecuteFreshWork() throws Exception {
        ScheduledExecutorService executor = Executors.newScheduledThreadPool(2);
        try (TranslationDispatcher queue = new TranslationDispatcher(2, executor, () -> 100L)) {
            AtomicInteger calls = new AtomicInteger();
            for (int index = 0; index < 3; index++) {
                assertEquals("result " + (index + 1), request(queue, "same key", calls));
            }
            assertEquals(3, calls.get());
            queue.clear();
            assertEquals("result 4", request(queue, "same key", calls));
        } finally { executor.shutdownNow(); }
    }

    @Test public void outgoingSubscriberPromotesAQueuedSharedRequest() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            CountDownLatch started = new CountDownLatch(1);
            Semaphore hold = new Semaphore(0);
            queue.submit("first", false, () -> true, () -> {
                started.countDown();
                hold.acquire();
                return "first";
            }, IGNORE);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            BlockingQueue<String> order = new LinkedBlockingQueue<>();
            AtomicInteger sharedCalls = new AtomicInteger();
            queue.submit("older incoming", false, () -> true, () -> "older",
                    (value, error) -> order.add(value));
            queue.submit("shared", false, () -> true, () -> {
                sharedCalls.incrementAndGet();
                return "shared";
            }, (value, error) -> order.add("incoming " + value));
            queue.submit("shared", true, () -> true, () -> "wrong",
                    (value, error) -> order.add("outgoing " + value));
            hold.release();
            assertEquals("incoming shared", take(order));
            assertEquals("outgoing shared", take(order));
            assertEquals("older", take(order));
            assertEquals(1, sharedCalls.get());
        }
    }

    @Test public void explicitPromotionRunsQueuedIncomingDuringCooldownWithoutAnotherSubscriber() throws Exception {
        PausedExecutor executor = new PausedExecutor();
        try (TranslationDispatcher queue = new TranslationDispatcher(1, executor, () -> 100L)) {
            queue.pauseIncoming(5_000);
            AtomicInteger olderCalls = new AtomicInteger();
            queue.submit("older", false, () -> true, () -> {
                olderCalls.incrementAndGet();
                return "older";
            }, IGNORE);
            CompletableFuture<String> promoted = new CompletableFuture<>();
            queue.submit("promoted", false, () -> true, () -> "promoted",
                    (value, error) -> promoted.complete(value));
            assertTrue(executor.tasks.isEmpty());
            assertTrue(queue.promote("promoted"));
            assertTrue(queue.promote("promoted"));
            take(executor.tasks).run();
            assertEquals("promoted", promoted.get(2, TimeUnit.SECONDS));
            assertEquals(0, olderCalls.get());
            assertTrue(queue.promote("already completed"));
            queue.clear();
        } finally { executor.shutdownNow(); }
    }

    @Test public void failedPromotionPreservesIncomingWorkWhenOutgoingQueueIsFull() throws Exception {
        PausedExecutor executor = new PausedExecutor();
        try (TranslationDispatcher queue = new TranslationDispatcher(1, executor, () -> 100L)) {
            queue.submit("reserved", false, () -> true, () -> "reserved", IGNORE);
            CompletableFuture<String> incoming = new CompletableFuture<>();
            queue.submit("incoming", false, () -> true, () -> "incoming",
                    (value, error) -> incoming.complete(value));
            List<TranslationDispatcher.Cancelable> queued = new ArrayList<>();
            for (int index = 0; index < TranslationDispatcher.OUTGOING_LIMIT; index++) {
                queued.add(queue.submit("outgoing " + index, true, () -> true, () -> "unused", IGNORE));
            }
            assertFalse(queue.promote("incoming"));
            assertFalse(incoming.isDone());
            for (TranslationDispatcher.Cancelable subscription : queued) subscription.cancel();
            take(executor.tasks).run();
            take(executor.tasks).run();
            assertEquals("incoming", incoming.get(2, TimeUnit.SECONDS));
            assertTrue(executor.tasks.isEmpty());
        } finally { executor.shutdownNow(); }
    }

    @Test public void cancellingAllSubscribersFreesAWaitingQueueSlot() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            CountDownLatch started = new CountDownLatch(1);
            Semaphore hold = new Semaphore(0);
            queue.submit("first", false, () -> true, () -> {
                started.countDown();
                hold.acquire();
                return "first";
            }, IGNORE);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            TranslationDispatcher.Cancelable removable = queue.submit("removed", false, () -> true,
                    () -> { throw new AssertionError("Cancelled work was requested"); }, IGNORE);
            for (int index = 0; index < 31; index++) {
                queue.submit("other " + index, false, () -> true, () -> "other", IGNORE);
            }
            removable.cancel();
            CompletableFuture<String> replacement = new CompletableFuture<>();
            queue.submit("replacement", false, () -> true, () -> "replacement", (value, error) -> {
                if (error != null) replacement.completeExceptionally(error);
                else replacement.complete(value);
            });
            hold.release();
            assertEquals("replacement", replacement.get(2, TimeUnit.SECONDS));
        }
    }

    @Test public void clearKeepsHttpSlotsAndPreventsOldCallbacks() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            Semaphore hold = new Semaphore(0);
            CountDownLatch oldStarted = new CountDownLatch(1);
            AtomicInteger oldCallbacks = new AtomicInteger();
            queue.submit("same key", false, () -> true, () -> {
                oldStarted.countDown();
                hold.acquire();
                return "old";
            }, (value, error) -> oldCallbacks.incrementAndGet());
            assertTrue(oldStarted.await(2, TimeUnit.SECONDS));
            queue.clear();
            CompletableFuture<String> fresh = new CompletableFuture<>();
            CountDownLatch freshStarted = new CountDownLatch(1);
            queue.submit("same key", false, () -> true, () -> {
                freshStarted.countDown();
                return "new";
            }, (value, error) -> fresh.complete(value));
            assertFalse(freshStarted.await(100, TimeUnit.MILLISECONDS));
            hold.release();
            assertEquals("new", fresh.get(2, TimeUnit.SECONDS));
            assertEquals(0, oldCallbacks.get());
            assertEquals("result 1", request(queue, "same key", new AtomicInteger()));
        }
    }

    @Test public void offscreenQueuedCommentsAreDiscardedBeforeRequesting() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            CountDownLatch started = new CountDownLatch(1);
            Semaphore hold = new Semaphore(0);
            queue.submit("first", false, () -> true, () -> {
                started.countDown();
                hold.acquire();
                return "first";
            }, IGNORE);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            AtomicBoolean visible = new AtomicBoolean(true);
            AtomicInteger calls = new AtomicInteger();
            AtomicInteger callbacks = new AtomicInteger();
            queue.submit("offscreen", false, visible::get, () -> {
                calls.incrementAndGet();
                return "offscreen";
            }, (value, error) -> callbacks.incrementAndGet());
            visible.set(false);
            CompletableFuture<String> finalResult = new CompletableFuture<>();
            queue.submit("last", false, () -> true, () -> "last",
                    (value, error) -> finalResult.complete(value));
            hold.release();
            assertEquals("last", finalResult.get(2, TimeUnit.SECONDS));
            assertEquals(0, calls.get());
            assertEquals(0, callbacks.get());
        }
    }

    @Test public void changedBindingSuppressesAnAlreadyRunningResult() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            CountDownLatch started = new CountDownLatch(1);
            Semaphore hold = new Semaphore(0);
            AtomicBoolean bound = new AtomicBoolean(true);
            AtomicInteger callbacks = new AtomicInteger();
            queue.submit("old cell", false, bound::get, () -> {
                started.countDown();
                hold.acquire();
                return "old cell";
            }, (value, error) -> callbacks.incrementAndGet());
            assertTrue(started.await(2, TimeUnit.SECONDS));
            bound.set(false);
            hold.release();
            assertEquals("result 1", request(queue, "barrier", new AtomicInteger()));
            assertEquals(0, callbacks.get());
        }
    }

    @Test public void incomingAndOutgoingQueuesHaveSeparateBounds() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            CountDownLatch started = new CountDownLatch(1);
            Semaphore hold = new Semaphore(0);
            queue.submit("first", false, () -> true, () -> {
                started.countDown();
                hold.acquire();
                return "first";
            }, IGNORE);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            for (int index = 0; index < 32; index++) {
                queue.submit("incoming " + index, false, () -> true, () -> "value", IGNORE);
            }
            CompletableFuture<Throwable> incomingError = new CompletableFuture<>();
            queue.submit("incoming overflow", false, () -> true, () -> "wrong",
                    (value, error) -> incomingError.complete(error));
            assertNotNull(incomingError.get(2, TimeUnit.SECONDS));
            for (int index = 0; index < 8; index++) {
                queue.submit("outgoing " + index, true, () -> true, () -> "value", IGNORE);
            }
            CompletableFuture<Throwable> outgoingError = new CompletableFuture<>();
            queue.submit("outgoing overflow", true, () -> true, () -> "wrong",
                    (value, error) -> outgoingError.complete(error));
            assertNotNull(outgoingError.get(2, TimeUnit.SECONDS));
            queue.clear();
            hold.release();
        }
    }

    @Test public void cooldownDelaysIncomingButAllowsOutgoingAndResumesAutomatically() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(2)) {
            queue.pauseIncoming(250);
            CompletableFuture<String> incoming = new CompletableFuture<>();
            CompletableFuture<String> outgoing = new CompletableFuture<>();
            queue.submit("incoming", false, () -> true, () -> "incoming",
                    (value, error) -> incoming.complete(value));
            queue.submit("outgoing", true, () -> true, () -> "outgoing",
                    (value, error) -> outgoing.complete(value));
            assertEquals("outgoing", outgoing.get(150, TimeUnit.MILLISECONDS));
            assertFalse(incoming.isDone());
            assertEquals("incoming", incoming.get(2, TimeUnit.SECONDS));
        }
    }

    @Test public void failuresAreNotRetriedAndCannotBreakOtherCallbacks() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            AtomicInteger calls = new AtomicInteger();
            CompletableFuture<Throwable> failure = new CompletableFuture<>();
            queue.submit("failed", false, () -> true, () -> {
                calls.incrementAndGet();
                throw new IOException("offline");
            }, (value, error) -> {
                failure.complete(error);
                throw new IllegalStateException("Callback failed");
            });
            assertTrue(failure.get(2, TimeUnit.SECONDS) instanceof IOException);
            assertEquals("result 2", request(queue, "failed", calls));
            assertEquals(2, calls.get());
        }
    }

    @Test public void callbackCanClearResizeAndResubmitWithoutDeliveringOldSubscribers() throws Exception {
        try (TranslationDispatcher queue = new TranslationDispatcher(1)) {
            Semaphore hold = new Semaphore(0);
            CountDownLatch started = new CountDownLatch(1);
            AtomicInteger staleCallbacks = new AtomicInteger();
            AtomicInteger staleWork = new AtomicInteger();
            CompletableFuture<String> replacement = new CompletableFuture<>();
            queue.submit("shared", false, () -> true, () -> {
                started.countDown();
                hold.acquire();
                return "old";
            }, (value, error) -> {
                queue.clear();
                queue.setConcurrency(3);
                queue.submit("shared", true, () -> true, () -> "fresh",
                        (fresh, failure) -> replacement.complete(fresh));
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));
            queue.submit("shared", false, () -> true, () -> "wrong",
                    (value, error) -> staleCallbacks.incrementAndGet());
            queue.submit("queued old room", false, () -> true, () -> {
                staleWork.incrementAndGet();
                return "wrong";
            }, IGNORE);
            hold.release();
            assertEquals("fresh", replacement.get(2, TimeUnit.SECONDS));
            assertEquals("result 1", request(queue, "shared", new AtomicInteger()));
            assertEquals(0, staleCallbacks.get());
            assertEquals(0, staleWork.get());
            assertEquals(3, queue.concurrency());
        }
    }

    private static String request(TranslationDispatcher queue, String key, AtomicInteger calls) throws Exception {
        CompletableFuture<String> result = new CompletableFuture<>();
        queue.submit(key, false, () -> true, () -> "result " + calls.incrementAndGet(),
                (value, error) -> {
                    if (error == null) result.complete(value);
                    else result.completeExceptionally(error);
                });
        return result.get(2, TimeUnit.SECONDS);
    }

    private static <T> T take(BlockingQueue<T> queue) throws InterruptedException {
        T value = queue.poll(2, TimeUnit.SECONDS);
        assertNotNull("Timed out waiting for work", value);
        return value;
    }

    private static final class ProgressRecorder implements TranslationDispatcher.Callback {
        final BlockingQueue<String> progress = new LinkedBlockingQueue<>();
        final CompletableFuture<String> result = new CompletableFuture<>();

        @Override public void progressed(String value) { progress.add(value); }

        @Override public void completed(String value, Throwable error) {
            if (error == null) result.complete(value);
            else result.completeExceptionally(error);
        }
    }

    private static final class PausedExecutor extends ScheduledThreadPoolExecutor {
        final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
        PausedExecutor() { super(1); }
        @Override public void execute(Runnable task) { tasks.add(task); }
    }
}
