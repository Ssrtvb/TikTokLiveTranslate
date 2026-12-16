package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;

public class TranslationRequestsTest {
    @Test public void completedWorkRemainsSharedUntilUiCommitsHistory() throws Exception {
        try (Harness h = new Harness()) {
            Map<String, String> history = new HashMap<>();
            AtomicInteger calls = new AtomicInteger();
            List<String> shown = new ArrayList<>();
            TranslationDispatcher.Callback commit = (value, error) -> {
                assertNull(error);
                history.put("same", value);
                shown.add(value);
            };
            h.request("same", false, () -> true, (remaining, progress) -> {
                calls.incrementAndGet(); return "translated";
            }, commit);
            h.runWorker();
            assertTrue(history.isEmpty());
            assertEquals(1, h.ui.size());
            h.request(new String("same"), false, () -> true, (remaining, progress) -> {
                calls.incrementAndGet(); return "duplicate";
            }, commit);
            assertTrue(h.executor.tasks.isEmpty());
            h.drainUi();
            assertEquals(Arrays.asList("translated", "translated"), shown);
            assertEquals("translated", history.get("same"));
            assertEquals(1, calls.get());
        }
    }

    @Test public void finalCancellationDoesNotLetNewSubscriberJoinOldRunningWork() throws Exception {
        try (Harness h = new Harness()) {
            CountDownLatch started = new CountDownLatch(1);
            Semaphore finishOld = new Semaphore(0);
            List<String> shown = new ArrayList<>();
            TranslationDispatcher.Cancelable old = h.request("same", false, () -> true, (remaining, progress) -> {
                started.countDown(); finishOld.acquire(); return "old";
            }, (value, error) -> shown.add(value));
            Thread worker = new Thread(h.takeWorker());
            worker.start();
            try {
                assertTrue(started.await(2, TimeUnit.SECONDS));
                old.cancel();
                h.request("same", false, () -> true, (remaining, progress) -> "new",
                        (value, error) -> shown.add(value));
                assertTrue("The old HTTP call still owns its concurrency slot", h.executor.tasks.isEmpty());
            } finally { finishOld.release(); }
            worker.join(2000);
            assertFalse(worker.isAlive());
            h.runWorker();
            h.drainUi();
            assertEquals(Arrays.asList("new"), shown);
        }
    }

    @Test public void clearRejectsPostedOldCompletionWithoutTouchingCallerHistory() throws Exception {
        try (Harness h = new Harness()) {
            Map<String, String> history = new HashMap<>();
            history.put("retained", "previous success");
            h.request("same", false, () -> true, (remaining, progress) -> "old",
                    (value, error) -> history.put("same", value));
            h.runWorker();
            h.requests.clear();
            h.request("same", false, () -> true, (remaining, progress) -> "fresh",
                    (value, error) -> history.put("same", value));
            h.runWorker();
            h.drainUi();
            assertEquals("fresh", history.get("same"));
            assertEquals("previous success", history.get("retained"));
        }
    }

    @Test public void validityIsCheckedAgainBeforeUiDelivery() throws Exception {
        try (Harness h = new Harness()) {
            AtomicBoolean visible = new AtomicBoolean(true);
            AtomicInteger cancelledCallbacks = new AtomicInteger();
            List<String> shown = new ArrayList<>();
            h.request("same", false, visible::get, (remaining, progress) -> "translated",
                    (value, error) -> cancelledCallbacks.incrementAndGet());
            h.request("same", false, () -> true, (remaining, progress) -> "wrong",
                    (value, error) -> shown.add(value));
            h.runWorker();
            visible.set(false);
            h.drainUi();
            assertEquals(0, cancelledCallbacks.get());
            assertEquals(Arrays.asList("translated"), shown);
        }
    }

    @Test public void invalidQueuedWorkNeverCallsTheService() throws Exception {
        try (Harness h = new Harness()) {
            AtomicBoolean visible = new AtomicBoolean(true);
            AtomicInteger calls = new AtomicInteger();
            h.request("old", false, visible::get, (remaining, progress) -> {
                calls.incrementAndGet(); return "wrong";
            }, (value, error) -> calls.incrementAndGet());
            visible.set(false);
            h.runWorker();
            h.drainUi();
            h.request("new", false, () -> true, (remaining, progress) -> "new",
                    (value, error) -> { assertNull(error); assertEquals("new", value); });
            h.runWorker();
            h.drainUi();
            assertEquals(0, calls.get());
        }
    }

    @Test public void progressIsCoalescedAndReplayedOnlyOnTheUiThread() throws Exception {
        try (Harness h = new Harness()) {
            CountDownLatch progressReady = new CountDownLatch(1);
            Semaphore finish = new Semaphore(0);
            Recorder first = new Recorder(), later = new Recorder();
            Thread uiThread = Thread.currentThread();
            h.request("same", false, () -> true, (remaining, progress) -> {
                progress.accept("old preview");
                progress.accept("latest preview");
                progressReady.countDown();
                finish.acquire();
                return "complete result";
            }, first);
            Thread worker = new Thread(h.takeWorker());
            worker.start();
            try {
                assertTrue(progressReady.await(2, TimeUnit.SECONDS));
                assertTrue(first.progress.isEmpty());
                assertEquals(1, h.ui.size());
                h.drainUi();
                h.request("same", false, () -> true, (remaining, progress) -> "wrong", later);
                assertEquals(Arrays.asList("latest preview"), first.progress);
                assertEquals(first.progress, later.progress);
            } finally { finish.release(); }
            worker.join(2000);
            assertFalse(worker.isAlive());
            h.drainUi();
            assertEquals(Arrays.asList("complete result"), first.values);
            assertEquals(first.values, later.values);
            for (Thread thread : first.threads) assertSame(uiThread, thread);
            for (Thread thread : later.threads) assertSame(uiThread, thread);
        }
    }

    @Test public void isolatedTestsNeverJoinBusinessWorkOrPreviousTests() throws Exception {
        try (Harness h = new Harness()) {
            Recorder values = new Recorder();
            AtomicInteger calls = new AtomicInteger();
            TranslationDispatcher.ProgressWork work = (remaining, progress) -> "result " + calls.incrementAndGet();
            h.request("same", false, () -> true, work, values);
            h.requests.requestIsolated(true, () -> true, 60_000, work, values);
            h.requests.requestIsolated(true, () -> true, 60_000, work, values);
            h.runWorker(); h.runWorker(); h.runWorker();
            h.drainUi();
            assertEquals(3, calls.get());
            assertEquals(Arrays.asList("result 1", "result 2", "result 3"), values.values);
            h.request("same", false, () -> true, work, values);
            h.runWorker();
            h.drainUi();
            assertEquals("Completed results belong to caller history, not the coordinator", 4, calls.get());
        }
    }

    @Test public void outgoingSubscriberPromotesQueuedIncomingWithoutDuplicatingWork() throws Exception {
        try (Harness h = new Harness()) {
            List<String> order = new ArrayList<>();
            AtomicInteger sharedCalls = new AtomicInteger();
            h.request("occupies slot", false, () -> true, (remaining, progress) -> "first",
                    (value, error) -> { });
            h.request("older incoming", false, () -> true, (remaining, progress) -> "older",
                    (value, error) -> order.add(value));
            h.request("shared", false, () -> true, (remaining, progress) -> {
                sharedCalls.incrementAndGet(); return "shared";
            }, (value, error) -> order.add("incoming " + value));
            h.request("shared", true, () -> true, (remaining, progress) -> "duplicate",
                    (value, error) -> order.add("outgoing " + value));
            h.runWorker(); h.runWorker(); h.runWorker();
            h.drainUi();
            assertEquals(Arrays.asList("incoming shared", "outgoing shared", "older"), order);
            assertEquals(1, sharedCalls.get());
        }
    }

    @Test public void excessiveSharedSubscribersAreRejectedWithoutASecondTask() throws Exception {
        try (Harness h = new Harness()) {
            AtomicInteger delivered = new AtomicInteger();
            Recorder overflow = new Recorder();
            for (int index = 0; index < 128; index++) {
                h.request("shared", false, () -> true, (remaining, progress) -> "translated",
                        (value, error) -> { if (error == null && "translated".equals(value)) delivered.incrementAndGet(); });
            }
            h.request("shared", false, () -> true, (remaining, progress) -> "wrong", overflow);
            h.drainUi();
            assertEquals(1, overflow.errors.size());
            assertTrue(overflow.errors.get(0) instanceof RejectedExecutionException);
            h.runWorker();
            h.drainUi();
            assertEquals(128, delivered.get());
            assertTrue(h.executor.tasks.isEmpty());
        }
    }

    @Test public void callbackCanClearAndResubmitWithoutDeliveringOldSiblings() throws Exception {
        try (Harness h = new Harness()) {
            Recorder fresh = new Recorder(), stale = new Recorder();
            h.request("same", false, () -> true, (remaining, progress) -> "old", (value, error) -> {
                h.requests.clear();
                h.request("same", true, () -> true, (remaining, progress) -> "fresh", fresh);
            });
            h.request("same", false, () -> true, (remaining, progress) -> "wrong", stale);
            h.runWorker();
            h.drainUi();
            h.runWorker();
            h.drainUi();
            assertTrue(stale.values.isEmpty());
            assertTrue(stale.errors.isEmpty());
            assertEquals(Arrays.asList("fresh"), fresh.values);
        }
    }

    @Test public void failedCallbackCanRetryImmediatelyAndCannotBlockItsSibling() throws Exception {
        try (Harness h = new Harness()) {
            Recorder failedSibling = new Recorder(), fresh = new Recorder();
            h.request("same", false, () -> true, (remaining, progress) -> { throw new IOException("offline"); },
                    (value, error) -> {
                        h.request("same", true, () -> true, (remaining, progress) -> "fresh", fresh);
                        throw new IllegalStateException("callback broke");
                    });
            h.request("same", false, () -> true, (remaining, progress) -> "wrong", failedSibling);
            h.runWorker();
            h.drainUi();
            h.runWorker();
            h.drainUi();
            assertEquals(1, failedSibling.errors.size());
            assertTrue(failedSibling.errors.get(0) instanceof IOException);
            assertEquals(Arrays.asList("fresh"), fresh.values);
        }
    }

    private static final class Recorder implements TranslationDispatcher.Callback {
        final List<String> values = new ArrayList<>();
        final List<Throwable> errors = new ArrayList<>();
        final List<String> progress = new ArrayList<>();
        final List<Thread> threads = new ArrayList<>();
        @Override public void completed(String value, Throwable error) {
            threads.add(Thread.currentThread());
            if (error == null) values.add(value); else errors.add(error);
        }
        @Override public void progressed(String value) {
            threads.add(Thread.currentThread());
            progress.add(value);
        }
    }

    private static final class Harness implements AutoCloseable {
        final PausedExecutor executor = new PausedExecutor();
        final BlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
        final TranslationDispatcher dispatcher = new TranslationDispatcher(1, executor, () -> 0L);
        final TranslationRequests requests = new TranslationRequests(dispatcher, ui::add);
        TranslationDispatcher.Cancelable request(Object key, boolean outgoing, BooleanSupplier valid,
                TranslationDispatcher.ProgressWork work, TranslationDispatcher.Callback callback) {
            return requests.request(key, outgoing, valid, 60_000, work, callback);
        }
        Runnable takeWorker() throws InterruptedException {
            Runnable task = executor.tasks.poll(2, TimeUnit.SECONDS);
            assertNotNull("Expected scheduled translation", task);
            return task;
        }
        void runWorker() throws InterruptedException { takeWorker().run(); }
        void drainUi() {
            Runnable task;
            while ((task = ui.poll()) != null) task.run();
        }
        @Override public void close() { requests.clear(); dispatcher.close(); executor.shutdownNow(); }
    }

    private static final class PausedExecutor extends ScheduledThreadPoolExecutor {
        final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
        PausedExecutor() { super(1); setRemoveOnCancelPolicy(true); }
        @Override public void execute(Runnable task) { tasks.add(task); }
    }
}
