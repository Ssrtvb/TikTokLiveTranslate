package com.ssrtvb.tiktoklivetranslate;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class LiveCaptionReconnectBackoffTest {
    @Test public void failuresIncreaseDelayUpToFifteenSeconds() {
        LiveCaptionReconnectBackoff backoff = new LiveCaptionReconnectBackoff();

        assertEquals(1000L, backoff.nextDelayMillis(false, 0));
        assertEquals(2000L, backoff.nextDelayMillis(false, 0));
        assertEquals(4000L, backoff.nextDelayMillis(false, 0));
        assertEquals(8000L, backoff.nextDelayMillis(false, 0));
        assertEquals(15_000L, backoff.nextDelayMillis(false, 0));
        assertEquals(15_000L, backoff.nextDelayMillis(false, 0));
    }

    @Test public void stableDecodedAudioResetsDelayButShortLivedAudioDoesNot() {
        LiveCaptionReconnectBackoff backoff = new LiveCaptionReconnectBackoff();

        assertEquals(1000L, backoff.nextDelayMillis(false, 0));
        assertEquals(2000L, backoff.nextDelayMillis(false, 0));
        assertEquals(4000L, backoff.nextDelayMillis(true, 29_999L));
        assertEquals(1000L, backoff.nextDelayMillis(true, 30_000L));
        assertEquals(2000L, backoff.nextDelayMillis(false, 0));
    }
}
