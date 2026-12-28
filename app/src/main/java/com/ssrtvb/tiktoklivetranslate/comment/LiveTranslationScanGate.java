package com.ssrtvb.tiktoklivetranslate.comment;

/** Limits expensive LIVE input-tree scans triggered by repeated global-layout callbacks. */
public final class LiveTranslationScanGate {
    public static final long MIN_INTERVAL_MS = 160;
    private long lastScanAt = -1L;
    private boolean deferred;

    public boolean shouldScan(long uptimeMillis) {
        if (lastScanAt >= 0 && uptimeMillis >= lastScanAt
                && uptimeMillis - lastScanAt < MIN_INTERVAL_MS) return false;
        lastScanAt = uptimeMillis;
        deferred = false;
        return true;
    }

    public long deferMillis(long uptimeMillis) {
        if (deferred) return -1L;
        deferred = true;
        return lastScanAt < 0 || uptimeMillis < lastScanAt ? 0L
                : Math.max(0L, MIN_INTERVAL_MS - (uptimeMillis - lastScanAt));
    }

    public void cancelDeferred() { deferred = false; }
}
