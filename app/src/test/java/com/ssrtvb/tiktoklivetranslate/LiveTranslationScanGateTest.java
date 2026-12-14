package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;
import static org.junit.Assert.*;

public class LiveTranslationScanGateTest {
    @Test public void repeatedImeLayoutEventsAreThrottledWithoutLosingLaterScans() {
        LiveTranslationScanGate gate = new LiveTranslationScanGate();
        assertTrue(gate.shouldScan(1000));
        assertFalse(gate.shouldScan(1016));
        assertEquals(144L, gate.deferMillis(1016));
        assertEquals(-1L, gate.deferMillis(1030));
        assertFalse(gate.shouldScan(1159));
        assertTrue(gate.shouldScan(1160));
        assertFalse(gate.shouldScan(1319));
        assertEquals(1L, gate.deferMillis(1319));
        assertTrue(gate.shouldScan(1320));
    }

    @Test public void aClockResetDoesNotSuppressAllFutureScans() {
        LiveTranslationScanGate gate = new LiveTranslationScanGate();
        assertTrue(gate.shouldScan(1000));
        assertTrue(gate.shouldScan(10));
        assertFalse(gate.shouldScan(20));
    }
}
