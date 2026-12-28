package com.ssrtvb.tiktoklivetranslate.composer;

/** A single unsent draft can cross input recreation; text edits relinquish its ownership. */
final class DraftRestorationStore<T> {
    static final class Entry<T> {
        final long room;
        final String context;
        final String original;
        final String translated;
        final T payload;

        Entry(long room, String context, String original, String translated, T payload) {
            this.room = room;
            this.context = context;
            this.original = original;
            this.translated = translated;
            this.payload = payload;
        }
    }

    private Entry<T> entry;
    private long owner;
    private long nextOwner;
    private boolean suspended;

    long newOwner() { return ++nextOwner; }

    void accept(long token, long room, String context, String original, String translated, T payload) {
        clear();
        if (room <= 0 || context == null || original == null || translated == null
                || original.isEmpty() || original.equals(translated)) return;
        entry = new Entry<>(room, context, original, translated, payload);
        owner = token;
    }

    void suspend(long token, long room, String context, String current) {
        if (entry == null || owner != token) return;
        if (matches(room, context, current)) suspended = true;
        else clear();
    }

    Entry<T> restore(long token, long room, String context, String current) {
        if (entry == null || !suspended || token < owner) return null;
        if (!matches(room, context, current)) { clear(); return null; }
        owner = token;
        suspended = false;
        return entry;
    }

    /** An obsolete input cannot invalidate a draft already claimed by its replacement. */
    void edited(long token) {
        if (entry != null && (owner == token || suspended && token > owner)) clear();
    }

    void clear() { entry = null; owner = 0; suspended = false; }

    private boolean matches(long room, String context, String current) {
        return room > 0 && room == entry.room && context != null
                && context.equals(entry.context) && entry.translated.equals(current);
    }
}
