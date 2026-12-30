package com.ssrtvb.tiktoklivetranslate.translation;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.Profile;
import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage.Source;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** One task, one monotonic budget and at most one switch, across both translation and speech. */
public final class ServiceRequest {
    public interface Call {
        String run(Profile model, int remainingMillis, Runnable sending) throws IOException;
    }

    private static final ServiceHealth HEALTH = new ServiceHealth();
    private final Profile primary, fallback;
    private final String primaryKey, fallbackKey;
    private final Source source;
    private final LongSupplier clock;
    private final ServiceHealth health;

    public ServiceRequest(Source source, Profile primary) {
        this(source, primary, AiTranslationSettings.fallback(source == Source.SPEECH), HEALTH,
                () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    ServiceRequest(Source source, Profile primary, Profile fallback, ServiceHealth health, LongSupplier clock) {
        this.source = source;
        this.primary = primary;
        this.clock = clock;
        this.health = health;
        String kind = source == Source.SPEECH ? "speech:" : "text:";
        primaryKey = kind + primary.fingerprint();
        this.fallback = fallback == null || primary.id.equals(fallback.id) ? null : fallback;
        fallbackKey = this.fallback == null ? "" : kind + this.fallback.fingerprint();
    }

    public String execute(long budgetMillis, long audioMillis, Call call) throws IOException {
        if (!primary.ready()) throw new AiTranslationClient.TranslationException(401, "Check the model and API key", 0);
        long started = clock.getAsLong();
        long wait = health.waitMillis(primaryKey, started);
        if (wait == 0) {
            try {
                return attempt(primary, primaryKey, false, started, budgetMillis, audioMillis, call);
            } catch (IOException failure) {
                if (Thread.currentThread().isInterrupted()) throw failure;
                if (!health.failed(primaryKey, clock.getAsLong(), failure, fallback != null) || fallback == null) {
                    throw failure;
                }
            }
        } else if (fallback == null || !health.failover(primaryKey, started)) {
            throw limited(wait);
        }
        long blocked = health.waitMillis(fallbackKey, clock.getAsLong());
        if (blocked > 0) throw limited(blocked);
        try {
            return attempt(fallback, fallbackKey, true, started, budgetMillis, audioMillis, call);
        } catch (IOException failure) {
            if (!Thread.currentThread().isInterrupted()) health.failed(fallbackKey, clock.getAsLong(), failure, false);
            throw failure;
        }
    }

    private String attempt(Profile model, String key, boolean secondary, long started, long budget,
                           long audioMillis, Call call) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Request cancelled");
        long remaining = budget - (clock.getAsLong() - started);
        if (remaining <= 0) throw new SocketTimeoutException("Service deadline expired");
        if (!model.ready()) throw new AiTranslationClient.TranslationException(401, "Check the model and API key", 0);
        long epoch = ApiUsage.generation();
        long[] sent = {Long.MIN_VALUE};
        boolean success = false;
        try {
            String result = call.run(model, (int) Math.min(Integer.MAX_VALUE, remaining), () -> sent[0] = clock.getAsLong());
            if (clock.getAsLong() - started > budget) throw new SocketTimeoutException("Service deadline expired");
            success = true;
            if (sent[0] != Long.MIN_VALUE) health.success(key, clock.getAsLong());
            return result;
        } finally {
            if (sent[0] != Long.MIN_VALUE) {
                ApiUsage.record(epoch, source, success, clock.getAsLong() - sent[0], secondary, audioMillis);
            }
        }
    }

    private static IOException limited(long millis) {
        return new AiTranslationClient.TranslationException(429, "Service cooling down", millis);
    }
}
