package com.ssrtvb.tiktoklivetranslate;

/** Limits expensive LIVE input-tree scans triggered by repeated global-layout callbacks. */
public final class LiveTranslationScanGate {
    public static final long MIN_INTERVAL_MS = 160;
    private long lastScanAt = -1L;
    private boolean deferred;

    boolean shouldScan(long uptimeMillis) {
        if (lastScanAt >= 0 && uptimeMillis >= lastScanAt
                && uptimeMillis - lastScanAt < MIN_INTERVAL_MS) return false;
        lastScanAt = uptimeMillis;
        deferred = false;
        return true;
    }

    long deferMillis(long uptimeMillis) {
        if (deferred) return -1L;
        deferred = true;
        return lastScanAt < 0 || uptimeMillis < lastScanAt ? 0L
                : Math.max(0L, MIN_INTERVAL_MS - (uptimeMillis - lastScanAt));
    }

    void cancelDeferred() { deferred = false; }
}
