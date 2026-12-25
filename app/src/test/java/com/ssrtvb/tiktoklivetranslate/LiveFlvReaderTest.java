package com.ssrtvb.tiktoklivetranslate;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

public final class LiveFlvReaderTest {
    @Test public void readsAudioOnlyHeaderAndSkipsVideoAndMetadataTags() throws Exception {
        ByteArrayOutputStream flv = header(4, new byte[] {1, 2, 3});
        tag(flv, 18, new byte[] {7, 8, 9});
        tag(flv, 9, new byte[] {1, 2, 3, 4});
        tag(flv, 8, new byte[] {(byte) 0xaf, 0, 0x11, (byte) 0x90});
        byte[] accessUnit = {(byte) 0xaf, 1, 21, 34, 55};
        tag(flv, 8, accessUnit);

        LiveFlvReader reader = new LiveFlvReader(new ByteArrayInputStream(flv.toByteArray()));
        assertArrayEquals(new byte[] {21, 34, 55}, reader.nextAacFrame());
        assertArrayEquals(new byte[] {0x11, (byte) 0x90}, reader.audioSpecificConfig());
        assertEquals(48000, reader.sampleRate());
        assertEquals(2, reader.channelCount());
        assertNull(reader.nextAacFrame());
    }

    @Test public void parsesConfiguredAudioSampleRate() throws Exception {
        // AAC-LC, indexed 24 kHz, two channels.
        byte[] config = {0x13, 0x10};
        int[] audio = LiveFlvReader.parseAudioSpecificConfig(config);
        assertEquals(24000, audio[0]);
        assertEquals(2, audio[1]);
    }

    @Test public void rejectsBrokenHeaderOversizedAudioAndBadPreviousTagSize() throws Exception {
        ByteArrayOutputStream wrongHeader = header(0, new byte[0]);
        try {
            new LiveFlvReader(new ByteArrayInputStream(wrongHeader.toByteArray())).nextAacFrame();
            fail("Expected a FLV without audio to be rejected");
        } catch (IOException expected) { }

        ByteArrayOutputStream badPrevious = header(4, new byte[0]);
        tag(badPrevious, 8, new byte[] {(byte) 0xaf, 0, 0x11, (byte) 0x90});
        byte[] bytes = badPrevious.toByteArray();
        bytes[bytes.length - 1] = 1;
        try {
            new LiveFlvReader(new ByteArrayInputStream(bytes)).nextAacFrame();
            fail("Expected the mismatched PreviousTagSize to be rejected");
        } catch (IOException expected) { }

        byte[] config = new byte[LiveFlvReader.MAX_TAG_BYTES + 1];
        ByteArrayOutputStream largeAudio = header(4, new byte[0]);
        tagHeaderAndBody(largeAudio, 8, config, false);
        try {
            new LiveFlvReader(new ByteArrayInputStream(largeAudio.toByteArray())).nextAacFrame();
            fail("Expected an oversized AAC tag to be rejected");
        } catch (IOException expected) { }
    }

    @Test public void associatesOnlyOneRecentMicWithTheSameRoomsDisplayName() throws Exception {
        LiveCaptionSpeakers speakers = new LiveCaptionSpeakers();
        ByteArrayOutputStream flv = header(5, new byte[0]);
        byte[] metadata = "{\"grids\":[{\"uid_str\":\"guest\",\"talk_volume\":1}]}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ByteArrayOutputStream sei = new ByteArrayOutputStream();
        sei.write(new byte[]{0x17, 1, 0, 0, 0, 0, 0, 0, (byte) (metadata.length + 1), 6});
        sei.write(metadata);
        tag(flv, 9, sei.toByteArray());
        tag(flv, 8, new byte[] {(byte) 0xaf, 0, 0x11, (byte) 0x90});
        tag(flv, 8, new byte[] {(byte) 0xaf, 1, 13});
        LiveFlvReader reader = new LiveFlvReader(new ByteArrayInputStream(flv.toByteArray()), speakers);
        assertArrayEquals(new byte[]{13}, reader.nextAacFrame());
        voice(speakers, 0);
        assertEquals("麦位 A", speakers.finish());
        speakers.windows(java.util.Collections.singletonMap("guest", "Guest"));
        voice(speakers, 300);
        assertEquals("Guest", speakers.finish());
        voice(speakers, 2300);
        assertNull(speakers.finish());
        speakers.metadata("{\"infos\":[{\"uid\":\"guest\",\"talk\":1},{\"uid\":\"other\",\"talk\":1}]}", 2500);
        voice(speakers, 2500);
        assertNull(speakers.finish());
        speakers.metadata("{\"infos\":[{\"uid\":\"guest\",\"talk\":1}]}", 2800);
        voice(speakers, 2800);
        speakers.metadata("{\"infos\":[{\"uid\":\"other\",\"talk\":1}]}", 3200);
        voice(speakers, 3200);
        assertEquals("Guest · 麦位 B", speakers.finish());
        speakers.reset();
        voice(speakers, 3300);
        assertNull(speakers.finish());
    }

    @Test public void layoutRefreshDoesNotEraseSpeechButMuteAndLeaveDo() {
        LiveCaptionSpeakers speakers = new LiveCaptionSpeakers();
        speakers.windows(java.util.Collections.singletonMap("abc", "Alex"));
        speakers.metadata("{\"infos\":[{\"uid\":\"abc\",\"talk\":1}]}", 100);
        speakers.metadata("{\"grids\":[{\"uid_str\":\"abc\"}]}", 2000);
        voice(speakers, 3100);
        assertEquals("Alex", speakers.finish());
        speakers.metadata("{\"grids\":[{\"uid_str\":\"abc\",\"mute_a\":1}]}", 3500);
        voice(speakers, 3600);
        assertNull(speakers.finish());
        speakers.metadata("{\"infos\":[{\"uid\":\"abc\",\"talk\":1}]}", 4100);
        speakers.metadata("{\"grids\":[{\"uid_str\":\"new\"}]}", 4400);
        voice(speakers, 4600);
        assertNull(speakers.finish());
    }

    @Test public void intermittentActivityIsTentativeAndNeverCarriesToAnUnmarkedSegment() {
        LiveCaptionSpeakers speakers = new LiveCaptionSpeakers();
        speakers.windows(java.util.Collections.singletonMap("a", "Alex"));
        speakers.metadata("{\"infos\":[{\"uid\":\"a\",\"talk\":1}]}", 0);
        voice(speakers, 0);
        voice(speakers, 200);
        speakers.metadata("{\"infos\":[{\"uid\":\"a\",\"talk\":0}]}", 400);
        for (int t = 400; t < 1200; t += 200) voice(speakers, t);
        assertEquals("可能是 Alex", speakers.finish());
        voice(speakers, 1200);
        assertNull(speakers.finish());

        speakers.metadata("{\"infos\":[{\"uid\":\"a\",\"talk\":1}]}", 1400);
        voice(speakers, 1400);
        voice(speakers, 1600);
        speakers.metadata("{\"infos\":[{\"uid\":\"a\",\"talk\":1},{\"uid\":\"b\",\"talk\":1}]}", 1800);
        voice(speakers, 1800);
        voice(speakers, 2000);
        assertNull(speakers.finish());
    }

    @Test public void decoderLagCannotAssignTheNextSpeakerToThePreviousSentence() {
        LiveCaptionSpeakers speakers = new LiveCaptionSpeakers();
        speakers.windows(java.util.Collections.singletonMap("a", "Alex"));
        speakers.metadata("{\"infos\":[{\"uid\":\"a\",\"talk\":1}]}", 0);
        voice(speakers, 0);
        assertEquals("Alex", speakers.finish());
        speakers.metadata("{\"infos\":[{\"uid\":\"b\",\"talk\":1}]}", 200);
        voice(speakers, 200);
        assertEquals("麦位 A", speakers.finish());
    }

    private static void voice(LiveCaptionSpeakers speakers, int timestamp) {
        for (int i = 0; i < 10; i++) speakers.vote(speakers.signal(timestamp + i * 20L, 0));
    }

    private static ByteArrayOutputStream header(int flags, byte[] extra) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(new byte[] {'F', 'L', 'V', 1, (byte) flags, 0, 0, 0, (byte) (9 + extra.length)});
        output.write(extra);
        output.write(new byte[] {0, 0, 0, 0});
        return output;
    }

    private static void tag(ByteArrayOutputStream output, int type, byte[] payload) throws IOException {
        tagHeaderAndBody(output, type, payload, true);
    }

    private static void tagHeaderAndBody(ByteArrayOutputStream output, int type, byte[] payload, boolean validPrevious) throws IOException {
        int size = payload.length;
        output.write(type);
        output.write((size >>> 16) & 255);
        output.write((size >>> 8) & 255);
        output.write(size & 255);
        output.write(new byte[] {0, 0, 0, 0, 0, 0, 0});
        output.write(payload);
        int previous = validPrevious ? size + 11 : 0;
        output.write((previous >>> 24) & 255);
        output.write((previous >>> 16) & 255);
        output.write((previous >>> 8) & 255);
        output.write(previous & 255);
    }
}
