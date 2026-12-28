package com.ssrtvb.tiktoklivetranslate.caption;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/** Bounded streaming reader for the AAC tags in TikTok's HTTP-FLV live pull. */
final class LiveFlvReader {
    static final int MAX_TAG_BYTES = 2 * 1024 * 1024;
    private final InputStream input;
    private final LiveCaptionSpeakers speakers;
    private long timestamp;
    private boolean headerRead;
    private byte[] audioSpecificConfig;
    private int sampleRate;
    private int channelCount;

    LiveFlvReader(InputStream input) {
        this(input, null);
    }

    LiveFlvReader(InputStream input, LiveCaptionSpeakers speakers) {
        this.speakers = speakers;
        if (input == null) throw new IllegalArgumentException("input");
        this.input = input;
    }

    byte[] audioSpecificConfig() { return audioSpecificConfig == null ? null : audioSpecificConfig.clone(); }
    long timestamp() { return timestamp; }
    int sampleRate() { return sampleRate; }
    int channelCount() { return channelCount; }

    /** Returns one raw AAC access unit, skipping video, metadata and unrelated FLV tags. */
    byte[] nextAacFrame() throws IOException {
        readHeader();
        byte[] tagHeader = new byte[11];
        byte[] previous = new byte[4];
        for (;;) {
            if (!readMaybe(tagHeader)) return null;
            int type = tagHeader[0] & 0xff;
            int size = ((tagHeader[1] & 0xff) << 16) | ((tagHeader[2] & 0xff) << 8) | (tagHeader[3] & 0xff);
            if (size < 0 || size > 16 * 1024 * 1024) throw new IOException("FLV tag exceeds limit");
            if (size > MAX_TAG_BYTES && type != 8) {
                skipFully(size);
                readFully(previous, 0, 4);
                if (unsignedInt(previous, 0) != size + 11L) throw new IOException("invalid FLV previous tag size");
                continue;
            }
            if (size > MAX_TAG_BYTES) throw new IOException("AAC tag exceeds limit");
            byte[] payload = new byte[size];
            readFully(payload, 0, size);
            readFully(previous, 0, 4);
            long previousSize = unsignedInt(previous, 0);
            if (previousSize != size + 11L) throw new IOException("invalid FLV previous tag size");
            timestamp = ((long) (tagHeader[7] & 255) << 24) | (unsignedInt(tagHeader, 3) & 0xffffffL);
            if (type == 9 && speakers != null) speakers.video(payload, timestamp);
            if (type != 8 || size < 2 || ((payload[0] >>> 4) & 0x0f) != 10) continue;
            int packetType = payload[1] & 0xff;
            if (packetType == 0) {
                if (size < 4) throw new IOException("short AAC configuration tag");
                byte[] config = new byte[size - 2];
                System.arraycopy(payload, 2, config, 0, config.length);
                int[] audio = parseAudioSpecificConfig(config);
                audioSpecificConfig = config;
                sampleRate = audio[0];
                channelCount = audio[1];
                continue;
            }
            if (packetType == 1 && audioSpecificConfig != null) {
                byte[] frame = new byte[size - 2];
                System.arraycopy(payload, 2, frame, 0, frame.length);
                if (frame.length == 0) continue;
                return frame;
            }
        }
    }

    private void readHeader() throws IOException {
        if (headerRead) return;
        byte[] header = new byte[9];
        readFully(header, 0, header.length);
        if (header[0] != 'F' || header[1] != 'L' || header[2] != 'V' || (header[4] & 5) == 0) {
            throw new IOException("not an audio/video FLV stream");
        }
        long offset = unsignedInt(header, 5);
        if (offset < 9 || offset > 64 * 1024) throw new IOException("invalid FLV header offset");
        skipFully(offset - 9);
        byte[] firstPrevious = new byte[4];
        readFully(firstPrevious, 0, firstPrevious.length);
        if (unsignedInt(firstPrevious, 0) != 0) throw new IOException("invalid initial FLV tag size");
        headerRead = true;
    }

    private boolean readMaybe(byte[] bytes) throws IOException {
        int first = input.read();
        if (first < 0) return false;
        bytes[0] = (byte) first;
        readFully(bytes, 1, bytes.length - 1);
        return true;
    }

    private void readFully(byte[] bytes, int offset, int length) throws IOException {
        int end = offset + length;
        while (offset < end) {
            int count = input.read(bytes, offset, end - offset);
            if (count < 0) throw new EOFException("truncated FLV stream");
            if (count == 0) continue;
            offset += count;
        }
    }

    private void skipFully(long amount) throws IOException {
        byte[] scratch = new byte[4096];
        while (amount > 0) {
            long skipped = input.skip(amount);
            if (skipped <= 0) {
                int count = input.read(scratch, 0, (int) Math.min(scratch.length, amount));
                if (count < 0) throw new EOFException("truncated FLV stream");
                skipped = count;
            }
            amount -= skipped;
        }
    }

    private static long unsignedInt(byte[] bytes, int offset) {
        return ((long) (bytes[offset] & 0xff) << 24)
                | ((long) (bytes[offset + 1] & 0xff) << 16)
                | ((long) (bytes[offset + 2] & 0xff) << 8)
                | (bytes[offset + 3] & 0xffL);
    }

    /** Returns the AAC output rate and channel count from an MPEG-4 AudioSpecificConfig. */
    static int[] parseAudioSpecificConfig(byte[] config) throws IOException {
        if (config == null || config.length < 2) throw new IOException("invalid AAC AudioSpecificConfig");
        BitReader bits = new BitReader(config);
        int objectType = bits.read(5);
        if (objectType == 31) objectType = 32 + bits.read(6);
        int frequencyIndex = bits.read(4);
        int rate;
        if (frequencyIndex == 15) {
            rate = bits.read(24);
        } else {
            int[] rates = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350};
            if (frequencyIndex >= rates.length) throw new IOException("unsupported AAC sample rate");
            rate = rates[frequencyIndex];
        }
        int channels = bits.read(4);
        if (objectType <= 0 || rate < 8000 || rate > 192000 || channels <= 0 || channels > 7) {
            throw new IOException("unsupported AAC configuration");
        }
        return new int[]{rate, channels};
    }

    private static final class BitReader {
        private final byte[] bytes;
        private int bit;
        BitReader(byte[] bytes) { this.bytes = bytes; }
        int read(int count) throws IOException {
            if (count < 0 || count > 24 || bit + count > bytes.length * 8) throw new IOException("truncated AAC configuration");
            int value = 0;
            for (int index = 0; index < count; index++, bit++) {
                value = (value << 1) | ((bytes[bit >>> 3] >>> (7 - (bit & 7))) & 1);
            }
            return value;
        }
    }
}
