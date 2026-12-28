package com.ssrtvb.tiktoklivetranslate.caption;

import com.ssrtvb.tiktoklivetranslate.caption.LiveCaptionSpeakers.Signal;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Short, volatile speech segments for the live transcription request queue. */
final class LiveSpeechBuffer {
    static final int RATE = 16000;
    static final int BLOCK = 320;
    private static final int BLOCK_MS = BLOCK * 1000 / RATE;
    private static final int TURN_BLOCKS = 10; // 200 ms of continuous voiced audio
    private static final int MAX_SAMPLES = 8 * RATE;
    private static final int SHORT_BLOCKS = 80;
    static final int CONTINUATION_MS = 300;
    private final LiveCaptionSpeakers speakers;
    interface Sink {
        void enqueue(byte[] wav, String speaker, String speakerKey, boolean shortPause);
        default void resumed() { }
        default void endPhrase() { }
    }
    private final Sink sink;
    private String continuationKey;
    private long pauseAt, lastTimestamp;
    private int gapBlocks;
    private final short[][] pending = new short[TURN_BLOCKS][BLOCK];
    private final Signal[] pendingMics = new Signal[TURN_BLOCKS];
    private int held, consecutive;
    private boolean conflictingMic;
    private String established, previous;
    private final short[] samples = new short[MAX_SAMPLES];
    private int size, voiced, silence;
    private long meanSquare;

    LiveSpeechBuffer(LiveCaptionSpeakers speakers, Sink sink) {
        this.speakers = speakers;
        this.sink = sink;
    }

    float meterLevel() { return (float) Math.min(1, Math.sqrt(meanSquare) / 3000); }

    // A decoder restart has no trailing silence. Keep the final voiced blocks,
    // including any unconfirmed mic change, but never join across a restart.
    void flushTail() {
        drainPending(false);
        emit(false);
    }

    private static long power(short[] frame) {
        long power = 0;
        for (short sample : frame) power += (long) sample * sample;
        return power;
    }

    // Hold a possible new turn before changing either the WAV or its speaker
    // votes. On confirmation the first syllable belongs to the new segment.
    boolean accept(short[] frame, long timestamp, long now) {
        long energy = power(frame);
        meanSquare = energy / BLOCK;
        boolean loud = energy > 110L * 110 * BLOCK;
        Signal mic = loud ? speakers.signal(timestamp, now) : null;
        if (continuationKey != null) checkContinuation(timestamp, loud, mic);
        lastTimestamp = timestamp;
        String id = mic == null ? null : mic.id;
        if (held > 0 && !pendingMics[0].id.equals(id)) drainPending(false);
        if (established != null && id != null && !established.equals(id)) {
            System.arraycopy(frame, 0, pending[held], 0, BLOCK);
            pendingMics[held++] = mic;
            if (held < TURN_BLOCKS) return false;
            emit(false);
            drainPending(true);
            return true;
        }
        append(frame, loud, mic);
        return false;
    }

    // The second WAV may take seconds to produce. Decide when speech starts,
    // on the audio timeline, then recheck its complete attribution at enqueue.
    private void checkContinuation(long timestamp, boolean loud, Signal mic) {
        // Until a second clip has enough speech, a spike buys at most one more
        // quiet window. Count PCM blocks too, since timestamps can repeat.
        if (!loud) gapBlocks++;
        long gapMs = Math.max(timestamp - pauseAt, gapBlocks * BLOCK_MS);
        boolean gapExpired = voiced < TURN_BLOCKS
                && (loud ? gapMs > CONTINUATION_MS : gapMs >= CONTINUATION_MS);
        boolean stale = timestamp < lastTimestamp - 100 || timestamp - lastTimestamp > CONTINUATION_MS;
        boolean incompatible = loud && (voiced + 1 >= SHORT_BLOCKS || !speakers.matches(continuationKey, mic));
        if (stale || gapExpired || incompatible) {
            continuationKey = null;
            sink.endPhrase();
        } else if (loud) {
            pauseAt = timestamp;
            gapBlocks = 0;
            if (voiced == 0) sink.resumed();
        }
    }

    private void drainPending(boolean confirmed) {
        for (int i = 0; i < held; i++) {
            // A rejected switch keeps its audio and the original local label.
            // Mark every affected clip in case append crosses the eight-second cap.
            if (!confirmed) conflictingMic = true;
            append(pending[i], true, confirmed ? pendingMics[i] : null);
            pendingMics[i] = null;
        }
        held = 0;
    }

    private void append(short[] frame, boolean loud, Signal mic) {
        String id = mic == null ? null : mic.id;
        consecutive = id == null ? 0 : id.equals(previous) ? consecutive + 1 : 1;
        previous = id;
        if (consecutive == TURN_BLOCKS) established = id;
        if (loud) {
            silence = 0;
            voiced++;
            speakers.vote(mic);
        } else if (voiced == 0 && size >= BLOCK) {
            size -= BLOCK;
        } else silence++;
        System.arraycopy(frame, 0, samples, size, BLOCK);
        size += BLOCK;
        if (size >= MAX_SAMPLES) emit(false);
        else if (voiced > 0 && silence >= pauseBlocks()) emit(voiced < SHORT_BLOCKS);
    }

    // Short clauses get a longer chance to continue. Long phrases close sooner
    // after a natural pause. A continuation before this endpoint stays in the
    // same WAV, so ASR sees a self-correction as one utterance.
    private int pauseBlocks() {
        if (voiced < SHORT_BLOCKS) return 45; // 900 ms
        if (voiced < 200) return 30; // 600 ms
        return 20; // 400 ms
    }

    private void emit(boolean shortPause) {
        LiveCaptionSpeakers.Attribution speaker = speakers.finishAttribution();
        String key = conflictingMic ? null : speaker.key;
        boolean valid = voiced >= TURN_BLOCKS;
        if (!valid && continuationKey != null) sink.endPhrase();
        continuationKey = valid && shortPause ? key : null;
        pauseAt = lastTimestamp;
        gapBlocks = 0;
        if (valid) sink.enqueue(wav(), speaker.label, key, continuationKey != null);
        conflictingMic = false;
        size = voiced = silence = consecutive = 0;
        previous = established = null;
    }

    private byte[] wav() {
        int bytes = size * 2;
        ByteBuffer out = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN);
        out.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + bytes);
        out.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        out.putShort((short) 1).putShort((short) 1).putInt(RATE).putInt(RATE * 2);
        out.putShort((short) 2).putShort((short) 16).put("data".getBytes(StandardCharsets.US_ASCII)).putInt(bytes);
        out.asShortBuffer().put(samples, 0, size);
        return out.array();
    }
}
