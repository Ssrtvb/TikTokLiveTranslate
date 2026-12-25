package com.ssrtvb.tiktoklivetranslate;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

import org.junit.Test;

public final class LiveCaptionPipelineTest implements LiveCaptionPipeline.Listener {
    private final BlockingQueue<String> events = new LinkedBlockingQueue<>();

    @Override public void recognized(long id, String source, String speaker) {
        events.add(id + " " + speaker + " " + source);
    }

    @Override public void recognitionFailed(Exception error) {
        events.add("ASR error");
    }

    @Override public void translated(long id, String target, Throwable error) {
        events.add(id + " " + (error == null ? target : "error"));
    }

    private String next() throws InterruptedException {
        String value = events.poll(4, TimeUnit.SECONDS);
        assertNotNull("Expected caption event", value);
        return value;
    }

    @Test public void shortCorrectionRevisesOneCaptionButNamesakesStaySeparate() throws Exception {
        LiveCaptionSpeakers speakers = new LiveCaptionSpeakers();
        HashMap<String, String> names = new HashMap<>();
        names.put("mic-a", "Alex");
        names.put("mic-b", "Alex");
        speakers.windows(names);
        ArrayDeque<String> fragments = new ArrayDeque<>(Arrays.asList("Friday", "sorry, Saturday", "Really?", "Yes"));
        List<String> requests = Collections.synchronizedList(new ArrayList<>());
        List<List<LiveCaptionPipeline.ContextLine>> contexts = Collections.synchronizedList(new ArrayList<>());
        try (LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> fragments.removeFirst(),
                (source, speaker, context, remaining) -> {
                    requests.add(speaker + " " + source);
                    contexts.add(context);
                    return "translated " + source;
                }, 1, 8000, this)) {
            LiveSpeechBuffer buffer = new LiveSpeechBuffer(speakers, pipeline);
            shortClip(buffer, speakers, "mic-a");
            shortClip(buffer, speakers, "mic-a");
            assertEquals("1 Alex Friday", next());
            assertEquals("1 Alex Friday sorry, Saturday", next());
            assertEquals("1 translated Friday sorry, Saturday", next());

            shortClip(buffer, speakers, "mic-b");
            shortClip(buffer, speakers, "mic-a");
            pipeline.endPhrase();
            // Translation of the question can finish before or after recognition of the reply.
            List<String> replies = Arrays.asList(next(), next(), next(), next());
            assertTrue(replies.toString(), replies.containsAll(Arrays.asList("2 Alex Really?", "3 Alex Yes",
                    "2 translated Really?", "3 translated Yes")));
            assertEquals(Arrays.asList("说话人 A Friday sorry, Saturday", "说话人 B Really?", "说话人 A Yes"), requests);
            assertEquals(1, contexts.get(1).size());
            assertEquals("Friday sorry, Saturday", contexts.get(1).get(0).source);
            assertEquals("说话人 A", contexts.get(1).get(0).speaker);
        }
    }

    private long timestamp;

    private void shortClip(LiveSpeechBuffer buffer, LiveCaptionSpeakers speakers, String mic) {
        speakers.metadata("{\"infos\":[{\"uid\":\"" + mic + "\",\"talk\":1}]}", timestamp);
        short[] voice = new short[LiveSpeechBuffer.BLOCK];
        Arrays.fill(voice, (short) 900);
        short[] quiet = new short[LiveSpeechBuffer.BLOCK];
        // 14 voiced blocks, then the 900 ms natural pause and another 100 ms of quiet.
        for (int i = 0; i < 14 + 45 + 5; i++) {
            buffer.accept(i < 14 ? voice : quiet, timestamp, timestamp);
            timestamp += 20;
        }
    }

    @Test public void overdueCorrectionGetsANewIdAndCannotRewriteTheFirstTranslation() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> {
            if (wav[0] == 1) return "Friday";
            if (!release.await(6, TimeUnit.SECONDS)) throw new IOException();
            return "sorry, Saturday";
        }, (source, speaker, context, remaining) -> "translated " + source, 1, 8000, this)) {
            pipeline.enqueue(new byte[]{1}, null, LiveCaptionSpeakers.SOLO, true);
            pipeline.resumed();
            assertEquals("1 null Friday", next());
            pipeline.enqueue(new byte[]{2}, null, LiveCaptionSpeakers.SOLO, true);
            assertEquals("1 translated Friday", events.poll(2500, TimeUnit.MILLISECONDS));
            release.countDown();
            assertEquals("2 null sorry, Saturday", next());
            assertEquals("2 translated sorry, Saturday", next());
            assertTrue(events.isEmpty());
        } finally {
            release.countDown();
        }
    }

    @Test public void reconnectSealsAQueuedPairEvenIfContinuationRecognitionIsStillRunning() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> {
            if (wav[0] == 2) {
                started.countDown();
                if (!release.await(6, TimeUnit.SECONDS)) throw new IOException();
            }
            return "part" + wav[0];
        }, (source, speaker, context, remaining) -> "translated " + source, 1, 8000, this)) {
            pipeline.enqueue(new byte[]{1}, "Alex", "a", true);
            pipeline.resumed();
            pipeline.enqueue(new byte[]{2}, "Alex", "a", true);
            assertTrue(started.await(4, TimeUnit.SECONDS));
            assertEquals("1 Alex part1", next());
            pipeline.streamEnded();
            // Do not rely on the normal 1.5 s grace period to release part1.
            assertEquals("1 translated part1", events.poll(1000, TimeUnit.MILLISECONDS));
            pipeline.enqueue(new byte[]{3}, "Alex", "a", true);
            pipeline.endPhrase();
            release.countDown();
            assertEquals("2 Alex part2", next());
            List<String> rest = Arrays.asList(next(), next(), next());
            assertTrue(rest.toString(), rest.containsAll(Arrays.asList(
                    "2 translated part2", "3 Alex part3", "3 translated part3")));
            assertTrue(events.isEmpty());
        } finally {
            release.countDown();
        }
    }

    @Test public void transcriptOnlyExtendsTheSameLineButNeverAcrossAStreamBoundary() throws Exception {
        try (LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> "part" + wav[0],
                null, 1, 4000, this)) {
            pipeline.enqueue(new byte[]{1}, null, LiveCaptionSpeakers.SOLO, true);
            pipeline.resumed();
            assertEquals("1 null part1", next());
            pipeline.enqueue(new byte[]{2}, null, LiveCaptionSpeakers.SOLO, true);
            assertEquals("1 null part1 part2", next());
            pipeline.enqueue(new byte[]{3}, null, LiveCaptionSpeakers.SOLO, true);
            pipeline.resumed();
            assertEquals("2 null part3", next());
            pipeline.streamEnded();
            pipeline.enqueue(new byte[]{4}, null, LiveCaptionSpeakers.SOLO, true);
            pipeline.endPhrase();
            assertEquals("3 null part4", next());
            assertTrue(events.isEmpty());
        }
    }

    @Test public void queueEvictionReleasesTheFirstCaptionBeforeTheNextRecognitionCompletes() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch later = new CountDownLatch(1);
        try (LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> {
            if (wav[0] == 1) {
                started.countDown();
                if (!release.await(6, TimeUnit.SECONDS)) throw new IOException();
            } else if (wav[0] > 2 && !later.await(6, TimeUnit.SECONDS)) throw new IOException();
            return "part" + wav[0];
        }, (source, speaker, context, remaining) -> "translated " + source, 1, 8000, this)) {
            pipeline.enqueue(new byte[]{1}, "Alex", "a", true);
            pipeline.resumed();
            assertTrue(started.await(4, TimeUnit.SECONDS));
            pipeline.enqueue(new byte[]{2}, "Alex", "a", true);
            for (byte i = 3; i <= 6; i++) pipeline.enqueue(new byte[]{i}, "Emma", "b", false);
            release.countDown();
            assertEquals("1 Alex part1", next());
            assertEquals("1 translated part1", events.poll(1000, TimeUnit.MILLISECONDS));
            later.countDown();
            assertEquals("2 Emma part3", next());
        } finally {
            release.countDown();
            later.countDown();
        }
    }

    @Test public void slowTranslationCannotBlockRecognitionOrReplaceAFasterResult() throws Exception {
        CountDownLatch first = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> "line" + wav[0], (source, speaker, context, remaining) -> {
            if (source.equals("line1")) {
                first.countDown();
                if (!release.await(8, TimeUnit.SECONDS)) throw new IOException();
            }
            return "translated-" + source;
        }, 1, 10000, this)) {
            pipeline.enqueue(new byte[]{1}, "Alex", null, false);
            assertTrue(first.await(4, TimeUnit.SECONDS));
            pipeline.enqueue(new byte[]{2}, "Emma", null, false);
            assertEquals("1 Alex line1", next());
            assertEquals("2 Emma line2", next());
            pipeline.setConcurrency(2);
            assertEquals("2 translated-line2", next());
            release.countDown();
            assertEquals("1 translated-line1", next());
        } finally {
            release.countDown();
        }
    }

    @Test public void failureOfOneStageDoesNotStrandLaterLines() throws Exception {
        try (LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> {
            if (wav[0] == 0) throw new IOException();
            return "source" + wav[0];
        }, (source, speaker, context, remaining) -> {
            if (source.equals("source1")) throw new IOException();
            return "ok";
        }, 1, 4000, this)) {
            pipeline.enqueue(new byte[]{0}, "A", null, false);
            pipeline.enqueue(new byte[]{1}, "B", null, false);
            assertEquals("ASR error", next());
            assertEquals("1 B source1", next());
            assertEquals("1 error", next());
            pipeline.enqueue(new byte[]{2}, "A", null, false);
            assertEquals("2 A source2", next());
            assertEquals("2 ok", next());
        }
    }

    @Test public void transcriptOnlySkipsEmptyAudioAndKeepsIdenticalTurnsSeparate() throws Exception {
        try (LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> wav[0] == 0 ? " " : "hello",
                null, 1, 4000, this)) {
            pipeline.enqueue(new byte[]{0}, "A", null, false);
            pipeline.enqueue(new byte[]{1}, "A", null, false);
            pipeline.enqueue(new byte[]{1}, "B", null, false);
            assertEquals("1 A hello", next());
            assertEquals("2 B hello", next());
            assertTrue(events.isEmpty());
        }
    }

    @Test public void translationReceivesOnlyThreePreviousLinesWithAnonymousStableSpeakers() throws Exception {
        List<List<LiveCaptionPipeline.ContextLine>> contexts = Collections.synchronizedList(new ArrayList<>());
        List<String> speakers = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch translated = new CountDownLatch(5);
        try (LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> "line" + wav[0],
                (source, speaker, context, remaining) -> {
                    speakers.add(speaker);
                    contexts.add(new ArrayList<>(context));
                    translated.countDown();
                    return "translated";
                }, 1, 8000, this)) {
            pipeline.enqueue(new byte[]{1}, "Real Name A", "private-a", false);
            pipeline.enqueue(new byte[]{2}, "Real Name B", "private-b", false);
            pipeline.enqueue(new byte[]{3}, "Real Name A", "private-a", false);
            pipeline.enqueue(new byte[]{4}, "Real Name B", "private-b", false);
            pipeline.enqueue(new byte[]{5}, "Real Name A", "private-a", false);
            assertTrue(translated.await(4, TimeUnit.SECONDS));
            assertEquals("说话人 A", speakers.get(0));
            assertEquals("说话人 B", speakers.get(1));
            assertEquals(0, contexts.get(0).size());
            assertEquals(3, contexts.get(4).size());
            assertEquals("line2", contexts.get(4).get(0).source);
            assertEquals("line3", contexts.get(4).get(1).source);
            assertEquals("line4", contexts.get(4).get(2).source);
            assertEquals("说话人 B", contexts.get(4).get(0).speaker);
            assertEquals("说话人 A", contexts.get(4).get(1).speaker);
            assertEquals("说话人 B", contexts.get(4).get(2).speaker);
            assertTrue("Display names and mic IDs must stay local",
                    contexts.get(4).stream().noneMatch(line -> line.speaker.contains("Real Name")
                            || line.speaker.contains("private-")));
        }
    }

    @Test public void leavingRoomCancelsQueuedAndInFlightWork() throws Exception {
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch stopped = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        LiveCaptionPipeline pipeline = new LiveCaptionPipeline(wav -> {
            if (wav[0] == 2) {
                started.countDown();
                try { release.await(8, TimeUnit.SECONDS); }
                catch (InterruptedException ignored) { }
                finally { stopped.countDown(); }
            }
            return "source";
        }, (source, speaker, context, remaining) -> {
            started.countDown();
            try { release.await(8, TimeUnit.SECONDS); }
            catch (InterruptedException ignored) { }
            finally { stopped.countDown(); }
            return "late";
        }, 1, 10000, this);
        try {
            pipeline.enqueue(new byte[]{1}, "A", null, false);
            pipeline.enqueue(new byte[]{2}, "B", null, false);
            pipeline.enqueue(new byte[]{3}, "C", null, false);
            assertTrue(started.await(4, TimeUnit.SECONDS));
            assertEquals("1 A source", next());
            pipeline.close();
            assertTrue(stopped.await(4, TimeUnit.SECONDS));
            assertNull(events.poll(150, TimeUnit.MILLISECONDS));
        } finally {
            pipeline.close();
            release.countDown();
        }
    }
}
