package com.ssrtvb.tiktoklivetranslate.caption;

import com.ssrtvb.tiktoklivetranslate.translation.TranslationDispatcher;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One ordered transcript per room. Translation can finish in any order. */
public final class LiveCaptionPipeline implements LiveSpeechBuffer.Sink, AutoCloseable {
    // Recording a short continuation includes the trailing 900 ms of quiet.
    private static final long CAPTURE_TIMEOUT_MS = 3000;
    private static final long ASR_GRACE_MS = 1500;

    private static final class Phrase {
        final String key;
        boolean resumed;
        int timeoutVersion;
        ScheduledFuture<?> deadline;
        long id;
        String source;

        Phrase(String key) { this.key = key; }
    }

    interface Recognizer {
        String recognize(byte[] wav) throws Exception;
    }

    interface Translator {
        String translate(String source, String speaker, List<ContextLine> context,
                         long remainingMillis) throws Exception;
    }

    public static final class ContextLine {
        public final String speaker;
        public final String source;
        public ContextLine(String speaker, String source) {
            this.speaker = speaker;
            int points = source.codePointCount(0, source.length());
            this.source = points <= 800 ? source : source.substring(0, source.offsetByCodePoints(0, 800));
        }
    }

    interface Listener {
        void recognized(long id, String source, String speaker);
        void recognitionFailed(Exception error);
        void translated(long id, String target, Throwable error);
    }

    private final class Clip implements Runnable {
        final byte[] wav;
        final String speaker;
        final Phrase phrase;
        final boolean continuation;

        Clip(byte[] wav, String speaker, Phrase phrase, boolean continuation) {
            this.wav = wav;
            this.speaker = speaker;
            this.phrase = phrase;
            this.continuation = continuation;
        }

        @Override public void run() { transcribe(wav, speaker, phrase, continuation); }
    }

    // enqueue holds the pipeline lock. Dropping either half closes its merge
    // window immediately, including when the other half is still being decoded.
    private final ThreadPoolExecutor audio = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4), runnable -> new Thread(runnable, "tlt-caption-asr"),
            (job, executor) -> {
                if (executor.isShutdown()) return;
                Clip dropped = (Clip) executor.getQueue().poll();
                if (dropped != null) finish(dropped.phrase);
                executor.execute(job);
            });
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1,
            runnable -> new Thread(runnable, "tlt-caption-pause"));
    // The decoder can already be collecting a later phrase while ASR is working.
    private final Set<Phrase> pending = new HashSet<>();
    private Phrase collecting;
    private Phrase displayed;
    private final TranslationDispatcher translations;
    private final Recognizer recognizer;
    private final Translator translator;
    private final Listener listener;
    private final long timeoutMillis;
    private final ArrayDeque<ContextLine> recent = new ArrayDeque<>(3);
    private final Map<String, String> anonymousSpeakers = new HashMap<>();
    private long nextId;
    private volatile boolean closed;

    LiveCaptionPipeline(Recognizer recognizer, Translator translator, int concurrency,
                        long timeoutMillis, Listener listener) {
        this.recognizer = recognizer;
        this.translator = translator;
        this.listener = listener;
        this.timeoutMillis = timeoutMillis;
        timer.setRemoveOnCancelPolicy(true);
        translations = translator == null ? null : new TranslationDispatcher(concurrency);
    }

    void setConcurrency(int value) {
        if (translations != null) translations.setConcurrency(value);
    }

    @Override public synchronized void enqueue(byte[] wav, String speaker, String key, boolean shortPause) {
        if (closed) return;
        boolean eligible = shortPause && key != null;
        boolean continuation = eligible && collecting != null && collecting.resumed && collecting.key.equals(key);
        Phrase phrase;
        if (continuation) {
            phrase = collecting;
            collecting = null;
            arm(phrase, ASR_GRACE_MS);
        } else {
            endPhrase();
            phrase = new Phrase(key);
            if (eligible) {
                collecting = phrase;
                arm(phrase, LiveSpeechBuffer.CONTINUATION_MS);
            }
        }
        audio.execute(new Clip(wav, speaker, phrase, continuation));
    }

    @Override public synchronized void resumed() {
        if (collecting == null || collecting.resumed) return;
        collecting.resumed = true;
        arm(collecting, CAPTURE_TIMEOUT_MS);
    }

    @Override public synchronized void endPhrase() {
        if (collecting != null) finish(collecting);
    }

    synchronized void streamEnded() {
        // A queued pair no longer occupies collecting. Seal those pairs too.
        for (Phrase phrase : new ArrayList<>(pending)) finish(phrase);
    }

    private void arm(Phrase phrase, long delay) {
        if (phrase.deadline != null) phrase.deadline.cancel(false);
        pending.add(phrase);
        int version = ++phrase.timeoutVersion;
        phrase.deadline = timer.schedule(() -> {
            synchronized (LiveCaptionPipeline.this) {
                // A cancelled timer can already have started waiting for the lock.
                if (!closed && phrase.deadline != null && phrase.timeoutVersion == version) finish(phrase);
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    private void transcribe(byte[] wav, String speaker, Phrase phrase, boolean continuation) {
        if (closed) return;
        String source;
        try {
            source = recognizer.recognize(wav).trim();
        } catch (Exception error) {
            synchronized (this) {
                if (closed) return;
                finish(phrase);
                listener.recognitionFailed(error);
            }
            return;
        }
        recognized(phrase, continuation, speaker, source);
    }

    private synchronized void recognized(Phrase phrase, boolean continuation, String speaker, String source) {
        if (closed) return;
        if (displayed != null && displayed != phrase) finish(displayed);
        if (source.isEmpty()) {
            finish(phrase);
            return;
        }
        if (continuation && displayed == phrase) {
            phrase.source = join(phrase.source, source);
        } else {
            phrase.id = ++nextId;
            phrase.source = source;
            displayed = phrase;
        }
        listener.recognized(phrase.id, phrase.source, speaker);
        if (continuation || phrase.deadline == null) finish(phrase);
    }

    private static String join(String first, String second) {
        int left = first.codePointBefore(first.length());
        int right = second.codePointAt(0);
        boolean space = !Character.isIdeographic(left) && !Character.isIdeographic(right)
                && ",.!?，。！？、".indexOf(right) < 0;
        return first + (space ? " " : "") + second;
    }

    // Only the pending tail may be extended. Commit its final text once, before
    // taking any later context snapshots, even when translations finish out of order.
    private void finish(Phrase phrase) {
        if (collecting == phrase) collecting = null;
        if (phrase.deadline != null) {
            pending.remove(phrase);
            phrase.deadline.cancel(false);
            phrase.deadline = null;
        }
        if (displayed != phrase) return;
        displayed = null;
        if (translations == null || closed) return;
        long id = phrase.id;
        String source = phrase.source;
        String contextSpeaker = anonymousSpeaker(phrase.key);
        List<ContextLine> context = Collections.unmodifiableList(new ArrayList<>(recent));
        recent.addLast(new ContextLine(contextSpeaker, source));
        while (recent.size() > 3) recent.removeFirst();
        try {
            translations.submit(Long.toString(id), false, () -> !closed, timeoutMillis,
                    remaining -> translator.translate(source, contextSpeaker, context, remaining), (value, error) -> {
                        if (!closed) listener.translated(id, value == null ? "" : value.trim(), error);
                    });
        } catch (RejectedExecutionException error) {
            if (!closed) listener.translated(id, "", error);
        }
    }

    private String anonymousSpeaker(String key) {
        if (key == null || key.isEmpty()) return null;
        String existing = anonymousSpeakers.get(key);
        if (existing != null) return existing;
        if (anonymousSpeakers.size() >= 26) return null;
        String value = "说话人 " + (char) ('A' + anonymousSpeakers.size());
        anonymousSpeakers.put(key, value);
        return value;
    }

    @Override public synchronized void close() {
        closed = true;
        displayed = collecting = null;
        pending.clear();
        recent.clear();
        anonymousSpeakers.clear();
        timer.shutdownNow();
        audio.shutdownNow();
        if (translations != null) translations.close();
    }
}
