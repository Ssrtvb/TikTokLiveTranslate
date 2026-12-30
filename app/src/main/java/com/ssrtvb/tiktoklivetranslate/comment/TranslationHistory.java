package com.ssrtvb.tiktoklivetranslate.comment;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Successful translations and per-message reveal history. All access belongs to the UI thread. */
public final class TranslationHistory {
    static final long DEFAULT_TEXT_BYTES = 32L * 1024 * 1024;
    private static final int TRIM_BATCH = 128;

    // Only successful records own retained results. The second ordered index contains just
    // their inactive eviction candidates, so a large visible set never needs a full scan.
    private final LinkedHashMap<RecordKey, Entry> records = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<RecordKey, Entry> inactive = new LinkedHashMap<>(16, .75f, true);
    private final Map<ContentKey, SharedResult> results = new HashMap<>();
    private final Map<RecordKey, EntryReference> transientEntries = new HashMap<>();
    private final ReferenceQueue<Entry> collectedEntries = new ReferenceQueue<>();
    private final ReferenceQueue<Object> collectedModels = new ReferenceQueue<>();
    private final ReferenceQueue<Object> collectedOwners = new ReferenceQueue<>();
    private final Map<IdentityReference, MessageKey> aliases = new HashMap<>();
    private final long maxTextBytes;
    private long textBytes;
    private long nextReference;
    private long generation;
    private int limit;

    public TranslationHistory(int limit) { this(limit, DEFAULT_TEXT_BYTES); }

    TranslationHistory(int limit, long maxTextBytes) {
        if (maxTextBytes <= 0) throw new IllegalArgumentException("Text budget must be positive");
        this.maxTextBytes = maxTextBytes;
        this.limit = Math.max(1, limit);
    }

    void setLimit(int value) {
        drainCollected();
        limit = Math.max(1, value);
        trimBatchInternal();
    }

    public int size() { drainCollected(); return records.size(); }
    long textBytes() { drainCollected(); return textBytes; }
    public long generation() { return generation; }

    boolean needsTrim() {
        drainCollected();
        return overBudget() && !inactive.isEmpty();
    }

    void trimBatch() {
        drainCollected();
        trimBatchInternal();
    }

    void clear() {
        generation++;
        HashSet<Entry> entries = allEntries();
        for (Entry entry : entries) entry.dispose(false);
        records.clear();
        inactive.clear();
        transientEntries.clear();
        results.clear();
        aliases.clear();
        textBytes = 0;
        drainCollected();
    }

    /** Drop other rooms without invalidating handles belonging to the room being retained. */
    void retainRoom(long room) {
        drainCollected();
        for (Entry entry : allEntries()) {
            if (entry.key != null && entry.key.content.room != room) entry.dispose(true);
        }
        trimBatchInternal();
    }

    /** A content lookup does not refresh every message sharing that result. */
    public String find(ContentKey key) {
        drainCollected();
        SharedResult result = key == null || key.room <= 0 ? null : results.get(key);
        return result == null ? null : result.text;
    }

    /** Composer successes share the same record budget, but have no message reveal clock. */
    public void acceptDraft(ContentKey key, String text) {
        drainCollected();
        if (key == null || key.room <= 0 || text == null) return;
        RecordKey lookup = new RecordKey(null, key);
        Entry entry = records.get(lookup);
        if (entry == null) {
            entry = new Entry(lookup, false);
            entry.store(text);
        }
        entry.finish();
        inactive.remove(entry.key);
        inactive.put(entry.key, entry);
        trimBatchInternal();
    }

    Entry entry(Object model, long currentRoom, String configuration, String original) {
        return resolve(model, currentRoom, configuration, original, false);
    }

    Entry manualEntry(Object model, long currentRoom, String configuration, String original) {
        if (records.isEmpty()) return null;
        return resolve(model, currentRoom, configuration, original, true);
    }

    private Entry resolve(Object model, long currentRoom, String configuration, String original, boolean manualOnly) {
        drainCollected();
        Object common = field(model, "baseMessage");
        long room = currentRoom > 0 ? currentRoom : positive(field(common, "roomId"));
        ContentKey content = new ContentKey(room, configuration, original);
        if (room <= 0) {
            if (manualOnly) return null;
            // No shared room=0 namespace: these handles live only with their current binding.
            Entry value = new Entry(new RecordKey(new MessageKey(0, 0, ++nextReference), content), false);
            addTransient(value);
            return value;
        }
        long id = positive(field(common, "messageId"));
        IdentityReference lookup = new IdentityReference(model, null);
        MessageKey previous = aliases.get(lookup);
        MessageKey identity = id > 0 ? new MessageKey(room, id, 0) : previous;
        if (identity == null || identity.room != room) {
            if (manualOnly) return null;
            identity = new MessageKey(room, 0, ++nextReference);
        }
        if (previous != null) {
            if (previous.room != room) aliases.remove(lookup);
            else if (id > 0) migrate(previous, identity);
        }
        RecordKey key = new RecordKey(identity, content);
        Entry value = lookup(key);
        if (manualOnly && (value == null || !value.manuallySelected || value.result == null)) return null;
        if (value == null) {
            value = new Entry(key, true);
            addTransient(value);
        } else if (value.result != null && !value.hasOwners()) {
            // Binding or explicitly revisiting an inactive record is a real LRU access.
            inactive.get(value.key);
        }
        // lookup() can collect a cleared transient handle before its weak reference reaches
        // the queue, releasing the last alias. Re-establish this model's identity afterwards.
        if (id == 0 && model != null) {
            if (identity.alias == null) identity.alias = new IdentityReference(model, collectedModels);
            aliases.put(identity.alias, identity);
        }
        trimBatchInternal(value);
        return value;
    }

    private Entry lookup(RecordKey key) {
        Entry value = records.get(key);
        if (value != null) return value;
        EntryReference reference = transientEntries.get(key);
        if (reference == null) return null;
        value = reference.get();
        if (value == null) {
            transientEntries.remove(reference.key, reference);
            if (reference.counted) { releaseIdentity(reference.key.message); reference.counted = false; }
        }
        return value;
    }

    private void addTransient(Entry entry) {
        EntryReference reference = new EntryReference(entry);
        entry.transientReference = reference;
        transientEntries.put(entry.key, reference);
    }

    private void removeTransient(Entry entry) {
        EntryReference reference = entry.transientReference;
        if (reference == null) return;
        transientEntries.remove(reference.key, reference);
        reference.counted = false; // The entry still owns its identity until disposal/migration.
        entry.transientReference = null;
    }

    private void migrate(MessageKey previous, MessageKey identity) {
        ArrayList<Entry> moved = new ArrayList<>();
        for (Entry entry : allEntries()) {
            if (entry.key != null && previous.equals(entry.key.message)) moved.add(entry);
        }
        for (Entry source : moved) {
            RecordKey key = new RecordKey(identity, source.key.content);
            Entry target = lookup(key);
            if (target == source) continue;
            if (target != null) {
                merge(source, target);
            } else {
                boolean retained = source.result != null;
                removeIndex(source);
                releaseIdentity(source.key.message);
                identity.entries++;
                source.key = key;
                if (retained) {
                    records.put(source.key, source);
                    if (!source.hasOwners()) inactive.put(source.key, source);
                } else addTransient(source);
            }
        }
    }

    private void merge(Entry source, Entry target) {
        source = source.root(); target = target.root();
        if (source == target) return;
        removeIndex(source);
        releaseIdentity(source.key.message);
        source.registered = false;
        for (OwnerReference reference : source.owners) {
            Object owner = reference.get();
            if (owner != null) target.addOwner(owner);
        }
        if (target.result == null && source.result != null) {
            removeTransient(target);
            target.result = source.result;
            source.result = null; // Transfer one existing reference, do not acquire another.
            target.key = new RecordKey(target.key.message, target.result.key);
            target.preview = source.preview;
            target.plan = source.plan;
            target.started = source.started;
            target.duration = source.duration;
            records.put(target.key, target);
        } else if (target.result == null && source.preview.length() > target.preview.length()) {
            target.preview = source.preview;
        }
        if (source.result != null) release(source.result);
        target.manuallySelected |= source.manuallySelected;
        target.consumed |= source.consumed;
        if (target.consumed && target.result != null) target.finish();
        inactive.remove(target.key);
        if (target.result != null && !target.hasOwners()) inactive.put(target.key, target);
        source.result = null;
        source.key = null;
        source.preview = "";
        source.plan = null;
        source.owners.clear();
        source.redirect = target;
    }

    private HashSet<Entry> allEntries() {
        HashSet<Entry> entries = new HashSet<>(records.values());
        for (EntryReference reference : transientEntries.values()) {
            Entry entry = reference.get();
            if (entry != null) entries.add(entry.root());
        }
        return entries;
    }

    private void removeIndex(Entry entry) {
        if (entry.key == null) return;
        records.remove(entry.key, entry);
        inactive.remove(entry.key, entry);
        removeTransient(entry);
    }

    private void releaseIdentity(MessageKey identity) {
        if (identity != null && --identity.entries == 0 && identity.alias != null) {
            aliases.remove(identity.alias, identity);
        }
    }

    private SharedResult acquire(ContentKey key, String text) {
        SharedResult result = results.get(key);
        if (result == null) {
            result = new SharedResult(key, text);
            results.put(result.key, result);
            textBytes += result.bytes;
        }
        result.references++;
        return result;
    }

    private void release(SharedResult result) {
        if (--result.references == 0) {
            results.remove(result.key, result);
            textBytes -= result.bytes;
        }
    }

    private boolean overBudget() { return records.size() > limit || textBytes > maxTextBytes; }

    private void trimBatchInternal() {
        trimBatchInternal(null);
    }

    private void trimBatchInternal(Entry protectedEntry) {
        int remaining = TRIM_BATCH;
        while (overBudget() && !inactive.isEmpty() && remaining-- > 0) {
            Entry entry = inactive.entrySet().iterator().next().getValue();
            // A lookup returns before its caller attaches. Keep that one handle alive for
            // the rest of this UI operation; attach()/the next batch enforce the target.
            if (entry == protectedEntry) break;
            if (entry.hasOwners()) inactive.remove(entry.key);
            else entry.dispose(true);
        }
    }

    private void drainCollected() {
        IdentityReference model;
        while ((model = (IdentityReference) collectedModels.poll()) != null) aliases.remove(model);
        EntryReference entry;
        while ((entry = (EntryReference) collectedEntries.poll()) != null) {
            if (transientEntries.remove(entry.key, entry)) {
                if (entry.counted) releaseIdentity(entry.key.message);
                entry.counted = false;
            }
        }
        OwnerReference owner;
        while ((owner = (OwnerReference) collectedOwners.poll()) != null) {
            Entry referenced = owner.entry.get();
            if (referenced == null) continue;
            Entry value = referenced.root();
            value.owners.remove(owner);
            if (value.valid() && !value.hasOwners()) value.idle();
        }
    }

    final class Entry {
        private final long epoch = generation;
        private final ArrayList<OwnerReference> owners = new ArrayList<>();
        private RecordKey key;
        private SharedResult result;
        private EntryReference transientReference;
        private Entry redirect;
        private boolean registered;
        private boolean disposed;
        private String preview = "";
        private boolean consumed;
        private boolean manuallySelected;
        private TranslationReveal.Plan plan;
        private long started;
        private int duration;

        Entry(RecordKey key, boolean registered) {
            this.key = key;
            this.registered = registered;
            if (registered) key.message.entries++;
        }

        private Entry root() { return redirect == null ? this : (redirect = redirect.root()); }
        boolean sharesWith(Entry other) { return other != null && root() == other.root(); }
        void markManual() { root().manuallySelected = true; }
        boolean valid() { Entry value = root(); return !value.disposed && value.epoch == generation; }
        boolean consumed() { Entry value = root(); return value.valid() && value.consumed; }
        ContentKey contentKey() { Entry value = root(); return value.valid() ? value.key.content : null; }
        String acceptedText() { Entry value = root(); return value.valid() && value.result != null ? value.result.text : null; }
        boolean animating() { Entry value = root(); return value.valid() && value.plan != null && !value.consumed; }

        void attach(Object owner) {
            drainCollected();
            Entry value = root();
            if (!value.valid() || owner == null) return;
            value.addOwner(owner);
            inactive.remove(value.key);
            trimBatchInternal();
        }

        private void addOwner(Object owner) {
            for (Iterator<OwnerReference> iterator = owners.iterator(); iterator.hasNext();) {
                Object current = iterator.next().get();
                if (current == null) iterator.remove();
                else if (current == owner) return;
            }
            owners.add(new OwnerReference(owner, this));
        }

        private boolean hasOwners() {
            owners.removeIf(reference -> reference.get() == null);
            return !owners.isEmpty();
        }

        void detach(Object owner) {
            drainCollected();
            Entry value = root();
            if (!value.valid()) return;
            value.owners.removeIf(reference -> reference.get() == null || reference.get() == owner);
            if (!value.hasOwners()) value.idle();
            trimBatchInternal();
        }

        private void idle() {
            if (result == null || key.content.room <= 0) { dispose(true); return; }
            finish();
            inactive.remove(key);
            inactive.put(key, this);
        }

        void progress(String text) {
            Entry value = root();
            if (value.valid() && !value.consumed && value.result == null && text != null) value.preview = text;
        }

        private void store(String text) {
            if (key.content.room > 0) {
                removeTransient(this);
                result = acquire(key.content, text);
                key = new RecordKey(key.message, result.key);
                records.put(key, this);
            } else result = new SharedResult(key.content, text);
        }

        void accept(String text, long now, boolean animated, boolean byCharacter, int durationMillis, String shown) {
            drainCollected();
            Entry value = root();
            if (!value.valid() || text == null || value.result != null) return;
            value.store(text);
            if (value.consumed || !animated) value.finish();
            else value.reveal(now, byCharacter, durationMillis, shown);
            if (value.key.content.room > 0 && !value.hasOwners()) inactive.put(value.key, value);
            trimBatchInternal();
        }

        // Only the selected message restarts its clock after a shared text replacement.
        // All attached views of that same message read the clock from its canonical entry.
        void reveal(long now, boolean byCharacter, int durationMillis, String shown) {
            Entry value = root();
            if (!value.valid() || value.result == null) return;
            String accepted = value.result.text;
            String displayed = shown == null ? "" : shown;
            if (accepted.equals(displayed) || durationMillis <= 0) {
                value.finish();
                return;
            }
            int start = accepted.startsWith(displayed) ? displayed.length() : 0;
            value.consumed = false;
            value.preview = accepted.substring(0, start);
            value.plan = new TranslationReveal.Plan(accepted, start, byCharacter);
            value.started = now;
            value.duration = durationMillis;
        }

        /** Commit a successful retranslation to every retained record sharing this content. */
        boolean replace(String text) {
            drainCollected();
            Entry value = root();
            if (!value.valid() || value.result == null || text == null || text.trim().isEmpty()) return false;
            SharedResult previous = value.result;
            SharedResult replacement = previous.text.equals(text) ? previous : new SharedResult(previous.key, text);
            if (value.key.content.room <= 0) {
                value.result = replacement;
                value.finish();
                return true;
            }
            if (replacement != previous) {
                replacement.references = previous.references;
                results.put(replacement.key, replacement);
                textBytes += replacement.bytes - previous.bytes;
            }
            // The old reveal plans refer to the previous text's character boundaries.
            // Finish accepted records together; a future new message still gets its own clock.
            for (Entry entry : records.values()) {
                if (entry.result == previous) {
                    entry.result = replacement;
                    entry.finish();
                }
            }
            if (replacement != previous) previous.references = 0;
            trimBatchInternal();
            return true;
        }

        String display(long now) {
            Entry value = root();
            if (!value.valid()) return "";
            if (value.result == null) return value.preview;
            if (value.consumed) return value.result.text;
            int end = value.plan.endAt(Math.max(0, now - value.started), value.duration);
            if (end >= value.result.text.length()) value.finish();
            else value.preview = value.result.text.substring(0, end);
            return value.preview;
        }

        void finish() {
            Entry value = root();
            if (!value.valid() || value.result == null) return;
            value.consumed = true;
            value.preview = value.result.text;
            value.plan = null;
        }

        private void dispose(boolean releaseResult) {
            if (disposed) return;
            removeIndex(this);
            if (registered) { releaseIdentity(key.message); registered = false; }
            if (releaseResult && result != null && key.content.room > 0) release(result);
            result = null;
            key = null;
            preview = "";
            plan = null;
            owners.clear();
            disposed = true;
        }
    }

    public static final class ContentKey {
        final long room;
        public final String configuration, original;
        private final String instruction;
        public ContentKey(long room, String configuration, String original) {
            this(room, configuration, original, "");
        }
        public ContentKey(long room, String configuration, String original, String instruction) {
            this.instruction = Objects.requireNonNull(instruction);
            this.room = room;
            this.configuration = Objects.requireNonNull(configuration);
            this.original = Objects.requireNonNull(original);
        }
        @Override public int hashCode() { return Objects.hash(room, configuration, original, instruction); }
        @Override public boolean equals(Object value) {
            if (!(value instanceof ContentKey)) return false;
            ContentKey other = (ContentKey) value;
            return room == other.room && configuration.equals(other.configuration) && original.equals(other.original)
                    && instruction.equals(other.instruction);
        }
    }

    private static final class SharedResult {
        final ContentKey key;
        final String text;
        final long bytes;
        int references;
        SharedResult(ContentKey key, String text) {
            this.key = key; this.text = text;
            bytes = 2L * (key.original.length() + text.length());
        }
    }

    private final class EntryReference extends WeakReference<Entry> {
        final RecordKey key;
        boolean counted;
        EntryReference(Entry entry) { super(entry, collectedEntries); key = entry.key; counted = entry.registered; }
    }

    private final class OwnerReference extends WeakReference<Object> {
        final WeakReference<Entry> entry;
        OwnerReference(Object owner, Entry entry) { super(owner, collectedOwners); this.entry = new WeakReference<>(entry); }
    }

    private static final class IdentityReference extends WeakReference<Object> {
        final int hash;
        IdentityReference(Object value, ReferenceQueue<Object> queue) { super(value, queue); hash = System.identityHashCode(value); }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object value) {
            if (this == value) return true;
            Object model = get();
            return model != null && value instanceof IdentityReference && model == ((IdentityReference) value).get();
        }
    }

    private static final class MessageKey {
        final long room, id, reference;
        IdentityReference alias;
        int entries;
        MessageKey(long room, long id, long reference) { this.room = room; this.id = id; this.reference = reference; }
        @Override public int hashCode() { return Objects.hash(room, id, reference); }
        @Override public boolean equals(Object value) {
            if (!(value instanceof MessageKey)) return false;
            MessageKey other = (MessageKey) value;
            return room == other.room && id == other.id && reference == other.reference;
        }
    }

    private static final class RecordKey {
        final MessageKey message; // null denotes a composer success.
        final ContentKey content;
        RecordKey(MessageKey message, ContentKey content) { this.message = message; this.content = content; }
        @Override public int hashCode() { return Objects.hash(message, content); }
        @Override public boolean equals(Object value) {
            if (!(value instanceof RecordKey)) return false;
            RecordKey other = (RecordKey) value;
            return Objects.equals(message, other.message) && content.equals(other.content);
        }
    }

    private static long positive(Object value) {
        return value instanceof Number && ((Number) value).longValue() > 0 ? ((Number) value).longValue() : 0;
    }

    private static Object field(Object owner, String name) {
        if (owner == null) return null;
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(owner);
            } catch (NoSuchFieldException ignored) {
                // Supported host models can inherit their base-message field.
            } catch (ReflectiveOperationException | RuntimeException ignored) { return null; }
        }
        return null;
    }
}
