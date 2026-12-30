package com.ssrtvb.tiktoklivetranslate.translation;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;

/** Device-local totals only. Never persist request content, service details or room identifiers. */
public final class ApiUsage {
    public enum Source { COMMENT, DRAFT, BACK_TRANSLATION, CAPTION, SPEECH }

    private static SharedPreferences store;
    private static long generation;

    private ApiUsage() { }

    public static synchronized void init(Context context) {
        if (store == null && context != null) {
            store = context.getSharedPreferences("tlt_api_usage", Context.MODE_PRIVATE);
        }
    }

    static synchronized long generation() { return generation; }

    static synchronized void record(long epoch, Source source, boolean success, long elapsed,
                                    boolean fallback, long audioMillis) {
        if (epoch != generation || store == null) return;
        update(source, counters -> {
            counters.requests++;
            if (success) counters.succeeded++;
            if (fallback) counters.fallbacks++;
            counters.elapsed += Math.max(0, elapsed);
            counters.audioMillis += Math.max(0, audioMillis);
        });
    }

    /** Capture the reset boundary before scheduling. Each accepted result counts at most once. */
    public static synchronized Delivery delivery(Source source) {
        return new Delivery(source, generation);
    }

    public static final class Delivery {
        private final Source source;
        private final long epoch;
        private boolean accepted;

        private Delivery(Source source, long epoch) {
            this.source = source;
            this.epoch = epoch;
        }

        public void accept(boolean cached) {
            synchronized (ApiUsage.class) {
                if (accepted || epoch != generation || store == null) return;
                accepted = true;
                update(source, counters -> {
                    counters.deliveries++;
                    if (cached) counters.hits++;
                });
            }
        }
    }

    private static void update(Source source, java.util.function.Consumer<Counts> increment) {
        long day = LocalDate.now().toEpochDay();
        SharedPreferences.Editor editor = store.edit();
        String key = source.name();
        Counts all = read(key);
        increment.accept(all);
        write(editor, key, all);
        boolean sameDay = store.getLong("day", -1) == day;
        if (!sameDay) {
            for (Source previous : Source.values()) write(editor, "today." + previous.name(), new Counts());
            editor.putLong("day", day);
        }
        Counts today = sameDay ? read("today." + key) : new Counts();
        increment.accept(today);
        write(editor, "today." + key, today);
        editor.apply();
    }

    public static synchronized Map<Source, Counts> snapshot(boolean today) {
        Map<Source, Counts> data = new EnumMap<>(Source.class);
        boolean empty = store == null || (today && store.getLong("day", -1) != LocalDate.now().toEpochDay());
        for (Source source : Source.values()) {
            data.put(source, empty ? new Counts() : read((today ? "today." : "") + source.name()));
        }
        return data;
    }

    public static synchronized void clear() {
        generation++;
        if (store != null) store.edit().clear().apply();
    }

    private static void write(SharedPreferences.Editor editor, String key, Counts counts) {
        editor.putLong(key + ".attempts", counts.requests).putLong(key + ".success", counts.succeeded)
                .putLong(key + ".deliveries", counts.deliveries).putLong(key + ".hits", counts.hits)
                .putLong(key + ".elapsed", counts.elapsed).putLong(key + ".fallbacks", counts.fallbacks)
                .putLong(key + ".audio", counts.audioMillis);
    }

    private static Counts read(String key) {
        Counts counts = new Counts();
        counts.requests = store.getLong(key + ".attempts", 0);
        counts.succeeded = store.getLong(key + ".success", 0);
        counts.deliveries = store.getLong(key + ".deliveries", 0);
        counts.hits = store.getLong(key + ".hits", 0);
        counts.elapsed = store.getLong(key + ".elapsed", 0);
        counts.fallbacks = store.getLong(key + ".fallbacks", 0);
        counts.audioMillis = store.getLong(key + ".audio", 0);
        return counts;
    }

    public static final class Counts {
        public long requests, succeeded, deliveries, hits, elapsed, fallbacks, audioMillis;
    }
}
