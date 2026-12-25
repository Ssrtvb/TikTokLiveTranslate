package com.ssrtvb.tiktoklivetranslate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class LiveSpeechBufferTest {
    private final LiveCaptionSpeakers speakers = new LiveCaptionSpeakers();
    private final List<byte[]> clips = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private final List<String> speakerKeys = new ArrayList<>();
    private final List<Boolean> shortPauses = new ArrayList<>();
    private final List<String> events = new ArrayList<>();
    private final LiveSpeechBuffer buffer = new LiveSpeechBuffer(speakers, new LiveSpeechBuffer.Sink() {
        @Override public void enqueue(byte[] wav, String name, String key, boolean shortPause) {
            events.add("enqueue");
            clips.add(wav);
            labels.add(name);
            speakerKeys.add(key);
            shortPauses.add(shortPause);
        }

        @Override public void resumed() { events.add("resumed"); }
        @Override public void endPhrase() { events.add("endPhrase"); }
    });
    private long timestamp;

    @Test public void silenceDoesNotCreateSpeechRequests() {
        feed(40, 0);
        assertTrue(clips.isEmpty());
    }

    @Test public void speechAndPauseBecomeMono16kWav() {
        assertNaturalPause(14, 45);
        assertNull(labels.get(0));
        assertEquals(LiveCaptionSpeakers.SOLO, speakerKeys.get(0));
        assertTrue(shortPauses.get(0));
        byte[] wav = clips.get(0);
        assertEquals("RIFF", ascii(wav, 0, 4));
        assertEquals("WAVE", ascii(wav, 8, 4));
        assertEquals("fmt ", ascii(wav, 12, 4));
        assertEquals("data", ascii(wav, 36, 4));
        ByteBuffer header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, header.getShort(20));
        assertEquals(1, header.getShort(22));
        assertEquals(LiveSpeechBuffer.RATE, header.getInt(24));
        assertEquals(16, header.getShort(34));
    }

    @Test public void naturalPauseShortensAt1600And4000MillisOfSpeech() {
        assertNaturalPause(79, 45);  // 900 ms
        assertNaturalPause(80, 30);  // 600 ms
        assertNaturalPause(199, 30);
        assertNaturalPause(200, 20); // 400 ms
        assertEquals(Arrays.asList(true, false, false, false), shortPauses);
    }

    @Test public void staleMicDataDoesNotMakeAnUnknownSpeakerSolo() {
        mic("a");
        timestamp += 3000;
        assertNaturalPause(14, 45);
        assertNull(labels.get(0));
        assertNull(speakerKeys.get(0));
    }

    @Test public void briefPauseAndSpokenCorrectionStayInOneRecognitionClip() {
        feed(14, 1200);
        feed(20, 0); // 400 ms pause, shorter than the dynamic 900 ms close for a short phrase.
        feed(10, 900); // The speaker resumes and corrects the sentence.
        assertTrue(clips.isEmpty());
        feed(45, 0);
        assertEquals(1, clips.size());
        samples(0, 14, 1200, 20, 0, 10, 900, 45, 0);
    }

    @Test public void noiseSpikeEndsContinuationAfter300MillisOfQuietAndKeepsLaterSpeech() {
        assertNaturalPause(14, 45);
        feed(1, 500);
        feed(14, 0);
        assertEquals(Arrays.asList("enqueue", "resumed"), events);
        feed(1, 0);
        assertEquals(Arrays.asList("enqueue", "resumed", "endPhrase"), events);
        feed(12, 900);
        feed(45, 0);
        assertEquals(Arrays.asList("enqueue", "resumed", "endPhrase", "enqueue"), events);
        samples(1, 1, 500, 15, 0, 12, 900, 45, 0);
    }

    @Test public void nineBlockBurstExpiresOnceEvenWhenTimestampsRepeat() {
        assertNaturalPause(14, 45);
        feed(9, 900);
        short[] quiet = new short[LiveSpeechBuffer.BLOCK];
        for (int i = 0; i < 15; i++) buffer.accept(quiet, timestamp, timestamp);
        assertEquals(Arrays.asList("enqueue", "resumed", "endPhrase"), events);
        feed(30, 0);
        assertEquals(Arrays.asList("enqueue", "resumed", "endPhrase"), events);
    }

    @Test public void tenthVoicedBlockAtDeadlineKeepsContinuationOpenUntilNaturalPause() {
        assertNaturalPause(14, 45);
        feed(14, 0);
        feed(9, 900);
        feed(14, 0);
        feed(1, 800);
        feed(45, 0);
        assertEquals(Arrays.asList("enqueue", "resumed", "enqueue"), events);
        samples(1, 1, 0, 9, 900, 14, 0, 1, 800, 45, 0);
    }

    @Test public void streamEndKeepsTheLastUtteranceAndUnconfirmedMicAudioExactlyOnce() {
        mic("a");
        feed(50, 900);
        mic("b");
        feed(6, 700);
        assertTrue(clips.isEmpty());
        buffer.flushTail();
        buffer.flushTail();
        assertEquals(Arrays.asList(false), shortPauses);
        assertNull(speakerKeys.get(0));
        samples(0, 50, 900, 6, 700);
    }

    @Test public void streamEndRejectsNoiseAndKeepsAShortUtteranceWithoutWaitingForSilence() {
        feed(9, 800);
        buffer.flushTail();
        assertTrue(clips.isEmpty());
        feed(10, 1200);
        feed(3, 0);
        buffer.flushTail();
        assertEquals(Arrays.asList(false), shortPauses);
        samples(0, 10, 1200, 3, 0);
    }

    @Test public void uninterruptedSpeechIsCappedAtEightSeconds() {
        mic("a");
        feed(8 * LiveSpeechBuffer.RATE / LiveSpeechBuffer.BLOCK, 1200);
        assertEquals(1, clips.size());
        assertEquals(44 + 8 * LiveSpeechBuffer.RATE * 2, clips.get(0).length);
        samples(0, 8 * LiveSpeechBuffer.RATE / LiveSpeechBuffer.BLOCK, 1200);
    }

    @Test public void splitsAtFirstDifferentBlockAndKeepsEverySample() {
        mic("a");
        feed(25, 800);
        mic("b");
        feed(9, 1600);
        assertTrue(clips.isEmpty());
        feed(1, 1600);
        assertEquals(1, clips.size());
        mic("a");
        feed(15, 600);
        feed(45, 0);
        assertEquals(Arrays.asList("麦位 A", "麦位 B", "麦位 A"), labels);
        assertEquals(Arrays.asList("a", "b", "a"), speakerKeys);
        assertEquals(Arrays.asList(false, false, true), shortPauses);
        samples(0, 25, 800);
        samples(1, 10, 1600);
        samples(2, 15, 600, 45, 0);
    }

    @Test public void flickerOverlapAndSilenceDoNotTriggerATurn() {
        mic("a");
        feed(30, 900);
        mic("b");
        feed(9, 400);
        speakers.metadata("{\"infos\":[{\"uid\":\"a\",\"talk\":1},{\"uid\":\"b\",\"talk\":1}]}", timestamp);
        feed(12, 600);
        mic("b");
        feed(5, 400);
        feed(45, 0);
        assertEquals(Arrays.asList("可能是 麦位 A"), labels);
        assertNull(speakerKeys.get(0));
        samples(0, 30, 900, 9, 400, 12, 600, 5, 400, 45, 0);
    }

    @Test public void unconfirmedMicSwitchKeepsLabelAndSamplesButPreventsMerging() {
        mic("a");
        feed(20, 900);
        mic("b");
        feed(8, 500);
        feed(45, 0);
        mic("a");
        feed(12, 800);
        feed(45, 0);
        assertEquals(Arrays.asList("enqueue", "enqueue"), events);
        assertEquals(Arrays.asList("麦位 A", "麦位 A"), labels);
        assertEquals(Arrays.asList(null, "a"), speakerKeys);
        assertEquals(Arrays.asList(false, true), shortPauses);
        samples(0, 20, 900, 8, 500, 45, 0);
        samples(1, 12, 800, 45, 0);
    }

    @Test public void switchNearEightSecondLimitKeepsNewTurnTogether() {
        // Refresh SEI throughout 7.9 s of speech, leaving five blocks before the cap.
        for (int i = 0; i < 5; i++) {
            mic("a");
            feed(79, 1200);
        }
        mic("b");
        feed(9, 800);
        assertTrue(clips.isEmpty());
        feed(7, 800);
        feed(45, 0);
        assertEquals(2, clips.size());
        assertEquals(Arrays.asList("a", "b"), speakerKeys);
        samples(0, 395, 1200);
        samples(1, 16, 800, 45, 0);
    }

    @Test public void nativeFallbackRequiresStableVolumeAndExpiresAcrossResetOrSilence() {
        speakers.windows(java.util.Collections.singletonMap("a", "Alex"));
        nativeMic(1000, 20);
        assertNull(speakers.signal(0, 1200));
        nativeMic(1150, 20);
        timestamp = 1200;
        feed(13, 700);
        feed(45, 0);
        assertEquals(Arrays.asList("可能是 Alex"), labels);
        assertNull(speakerKeys.get(0));
        assertNull(speakers.signal(500, 1700));
        nativeMic(1800, 20);
        nativeMic(2000, 20);
        nativeMic(2010, 0);
        assertNull(speakers.signal(600, 2020));
        nativeMic(2100, 20);
        nativeMic(2300, 20);
        speakers.reset();
        assertNull(speakers.signal(700, 2310));
    }

    @Test public void directSignalOverlapAndMutedLayoutsOverrideUi() {
        speakers.windows(java.util.Collections.singletonMap("a", "Alex"));
        nativeMic(100, 30);
        nativeMic(300, 30);
        speakers.metadata("{\"grids\":[{\"uid_str\":\"a\",\"mute_a\":1}]}", 50000);
        assertNull(speakers.signal(50000, 320));
        speakers.metadata("{\"grids\":[{\"uid_str\":\"a\"}]}", 50020);
        assertEquals("a", speakers.signal(50020, 340).id);
        speakers.metadata("{\"infos\":[{\"uid\":\"b\",\"talk\":1}]}", 50040);
        assertEquals("b", speakers.signal(50040, 360).id);
        speakers.metadata("{\"infos\":[{\"uid\":\"a\",\"talk\":1},{\"uid\":\"b\",\"talk\":1}]}", 50060);
        assertNull(speakers.signal(50060, 380).id);
        speakers.metadata("{\"infos\":[{\"uid\":\"a\",\"talk\":0}]}", 50080);
        assertNull(speakers.signal(50080, 400));
    }

    @Test public void nativeOnlySwitchProducesSeparateTentativeLabelsAndRejectsOverlap() {
        java.util.Map<String, String> names = new java.util.HashMap<>();
        names.put("a", "Alex");
        names.put("b", "Emma");
        speakers.windows(names);
        nativeMic(0, 42);
        nativeMic(130, 42);
        timestamp = 140;
        feed(16, 650);
        for (int t : new int[]{460, 590}) {
            speakers.nativeActivity(Arrays.asList("a", "b"), Arrays.asList(false, true), Arrays.asList(0, 22), t);
        }
        timestamp = 600;
        feed(13, 900);
        speakers.nativeActivity(Arrays.asList("a", "b"), Arrays.asList(true, true), Arrays.asList(8, 22), timestamp);
        assertNull(speakers.signal(timestamp, timestamp));
        feed(45, 0);
        assertEquals(Arrays.asList("可能是 Alex", "可能是 Emma"), labels);
        assertNull(speakerKeys.get(0));
        assertNull(speakerKeys.get(1));
        samples(0, 16, 650);
        samples(1, 13, 900, 45, 0);
    }

    @Test public void silentOpenMicsDoNotMaskTheSpeakingMic() {
        speakers.metadata("{\"infos\":[{\"uid\":\"a\",\"talk\":1,\"volume\":0},"
                + "{\"uid\":\"b\",\"talk\":1,\"volume\":31},{\"uid\":\"c\",\"talk\":0,\"volume\":20}]}", 100);
        assertEquals("b", speakers.signal(100, 5000).id);
    }

    private void nativeMic(long time, int volume) {
        speakers.nativeActivity(Arrays.asList("a", "b"), Arrays.asList(true, false), Arrays.asList(volume, 90), time);
    }

    private void mic(String id) {
        speakers.metadata("{\"infos\":[{\"uid\":\"" + id + "\",\"talk\":1}]}", timestamp);
    }

    private void assertNaturalPause(int voicedBlocks, int silentBlocks) {
        int clip = clips.size();
        feed(voicedBlocks, 1200);
        feed(silentBlocks - 1, 0);
        assertEquals(clip, clips.size());
        feed(1, 0);
        assertEquals(clip + 1, clips.size());
        samples(clip, voicedBlocks, 1200, silentBlocks, 0);
    }

    private void feed(int count, int value) {
        short[] frame = new short[LiveSpeechBuffer.BLOCK];
        Arrays.fill(frame, (short) value);
        for (int i = 0; i < count; i++) {
            buffer.accept(frame, timestamp, timestamp);
            timestamp += 20;
        }
    }

    private void samples(int clip, int... runs) {
        ByteBuffer bytes = ByteBuffer.wrap(clips.get(clip)).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(bytes.capacity() - 44, bytes.getInt(40));
        bytes.position(44);
        for (int i = 0; i < runs.length; i += 2) {
            for (int j = 0; j < runs[i] * LiveSpeechBuffer.BLOCK; j++) assertEquals(runs[i + 1], bytes.getShort());
        }
        assertEquals(0, bytes.remaining());
    }

    private static String ascii(byte[] value, int offset, int count) {
        return new String(value, offset, count, StandardCharsets.US_ASCII);
    }
}
