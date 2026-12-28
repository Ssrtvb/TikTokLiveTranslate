package com.ssrtvb.tiktoklivetranslate.caption;

/** Bounded retry delay for a LIVE audio connection that keeps ending. */
final class LiveCaptionReconnectBackoff {
    private static final long INITIAL_DELAY_MILLIS = 1000L;
    private static final long MAX_DELAY_MILLIS = 15_000L;
    private static final long STABLE_AUDIO_MILLIS = 30_000L;
    private static final int MAX_BACKOFF_LEVEL = 4;

    private int consecutiveFailures;

    long nextDelayMillis(boolean decodedAudio, long decodedAudioDurationMillis) {
        // This exceeds the stream's 25-second read timeout, so one decoded frame
        // followed by a quick disconnect cannot reset the accumulated backoff.
        if (decodedAudio && decodedAudioDurationMillis >= STABLE_AUDIO_MILLIS) consecutiveFailures = 0;

        long delay = Math.min(MAX_DELAY_MILLIS, INITIAL_DELAY_MILLIS << consecutiveFailures);
        consecutiveFailures = Math.min(MAX_BACKOFF_LEVEL, consecutiveFailures + 1);
        return delay;
    }
}
