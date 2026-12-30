package com.ssrtvb.tiktoklivetranslate.translation;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Small, process-local circuit breaker. Only fingerprints are retained across calls. */
final class ServiceHealth {
    private static final int LIMIT = 64;
    private static final long COOLDOWN = 60_000;
    private final Map<String, State> services = new LinkedHashMap<>(16, .75f, true);

    private static final class State {
        int failures;
        long until;
        boolean failover;
    }

    synchronized long waitMillis(String key, long now) {
        State state = services.get(key);
        return state == null ? 0 : Math.max(0, state.until - now);
    }

    synchronized boolean failover(String key, long now) {
        State state = services.get(key);
        return state != null && state.failover && state.until > now;
    }

    synchronized void success(String key, long now) {
        // An older in-flight request must not undo a more recent Retry-After.
        if (waitMillis(key, now) == 0) services.remove(key);
    }

    synchronized boolean failed(String key, long now, IOException error, boolean hasFallback) {
        if (!RetryPolicy.retryable(error) || error instanceof javax.net.ssl.SSLException
                || error instanceof AiTranslationClient.TranslationException
                && ((AiTranslationClient.TranslationException) error).requiresConfiguration()) {
            success(key, now);
            return false;
        }
        State state = services.computeIfAbsent(key, ignored -> new State());
        if (services.size() > LIMIT) services.remove(services.keySet().iterator().next());
        if (state.failover && state.until <= now) {
            state.failures = 0;
            state.failover = false;
        }
        state.failures++;
        if (error instanceof AiTranslationClient.TranslationException) {
            AiTranslationClient.TranslationException failure = (AiTranslationClient.TranslationException) error;
            if (failure.status == 429) {
                state.until = Math.max(state.until, now + Math.max(1_000, failure.retryAfterMillis));
            }
        }
        // Without a fallback, preserve the user's existing automatic retry budget.
        if (hasFallback && state.failures >= 2) {
            state.failover = true;
            state.until = Math.max(state.until, now + COOLDOWN);
            return true;
        }
        return false;
    }
}
