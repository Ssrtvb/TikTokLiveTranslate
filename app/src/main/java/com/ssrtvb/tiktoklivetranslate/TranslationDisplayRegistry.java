package com.ssrtvb.tiktoklivetranslate;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Room-scoped display history. All access belongs to the UI thread; HTTP caching is separate. */
final class TranslationDisplayRegistry {
    private final LinkedHashMap<DisplayKey, Entry> records = new LinkedHashMap<>(16, .75f, true);
    private final ReferenceQueue<Object> collectedModels = new ReferenceQueue<>();
    private final Map<IdentityReference, MessageKey> aliases = new HashMap<>();
    private long nextReference;
    private long generation;
    private int limit;

    TranslationDisplayRegistry(int limit) { setLimit(limit); }

    void setLimit(int value) {
        limit = Math.max(1, value);
        trim(null);
    }

    int size() { return records.size(); }

    void clear() {
        generation++;
        records.clear();
        aliases.clear();
        while (collectedModels.poll() != null) { /* Drain only this room's weak references. */ }
    }

    Entry entry(Object model, long currentRoom, String configuration, String original) {
        IdentityReference dead;
        while ((dead = (IdentityReference) collectedModels.poll()) != null) aliases.remove(dead);
        Object common = field(model, "baseMessage");
        long room = currentRoom > 0 ? currentRoom : positive(field(common, "roomId"));
        long id = positive(field(common, "messageId"));
        IdentityReference lookup = new IdentityReference(model, null);
        MessageKey previous = aliases.get(lookup);
        MessageKey identity = id > 0 ? new MessageKey(room, id, 0) : previous;
        if (identity == null || identity.room != room) identity = new MessageKey(room, 0, ++nextReference);
        if (previous != null && !previous.equals(identity)) {
            // Local messages can acquire their server ID after their first visible binding.
            if (previous.room == room && previous.id == 0 && id > 0) migrate(previous, identity);
            aliases.remove(lookup);
        }
        // Server messages need no per-object alias. Keep fallback aliases only while their
        // history remains retained, even when TikTok itself keeps old model objects alive.
        if (id == 0 && identity.alias == null && model != null) {
            identity.alias = new IdentityReference(model, collectedModels);
            aliases.put(identity.alias, identity);
        }
        DisplayKey key = new DisplayKey(identity, configuration, original);
        Entry value = records.get(key);
        if (value == null) {
            value = new Entry(generation);
            records.put(key, value);
            identity.recordCount++;
        }
        trim(value);
        return value;
    }

    private void migrate(MessageKey previous, MessageKey identity) {
        ArrayList<Map.Entry<DisplayKey, Entry>> moved = new ArrayList<>();
        Iterator<Map.Entry<DisplayKey, Entry>> iterator = records.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<DisplayKey, Entry> item = iterator.next();
            if (!item.getKey().message.equals(previous)) continue;
            moved.add(new java.util.AbstractMap.SimpleImmutableEntry<>(item));
            iterator.remove();
            removed(item.getKey());
        }
        for (Map.Entry<DisplayKey, Entry> item : moved) {
            DisplayKey old = item.getKey();
            DisplayKey key = new DisplayKey(identity, old.configuration, old.original);
            Entry target = records.get(key);
            if (target == null) {
                records.put(key, item.getValue());
                identity.recordCount++;
            }
            else merge(item.getValue(), target);
        }
    }

    private void merge(Entry source, Entry target) {
        source = source.root(); target = target.root();
        if (source == target) return;
        for (WeakReference<Object> owner : source.owners) {
            Object value = owner.get();
            if (value != null) target.addOwner(value);
        }
        if (target.accepted == null && source.accepted != null) {
            target.accepted = source.accepted;
            target.preview = source.preview;
            target.plan = source.plan;
            target.started = source.started;
            target.duration = source.duration;
        } else if (target.accepted == null && source.preview.length() > target.preview.length()) {
            target.preview = source.preview;
        }
        target.consumed |= source.consumed;
        if (target.consumed) {
            target.plan = null;
            target.preview = target.accepted == null ? "" : target.accepted;
        }
        source.owners.clear();
        source.redirect = target;
    }

    private void trim(Entry protectedEntry) {
        if (records.size() <= limit) return;
        Iterator<Map.Entry<DisplayKey, Entry>> iterator = records.entrySet().iterator();
        while (records.size() > limit && iterator.hasNext()) {
            Map.Entry<DisplayKey, Entry> item = iterator.next();
            Entry candidate = item.getValue().root();
            if (candidate != protectedEntry && !candidate.hasOwners()) {
                iterator.remove();
                removed(item.getKey());
            }
        }
        // Active rows stay pinned, even when a user lowers the history limit below the number
        // of currently visible messages. detach() promptly enforces the limit afterwards.
    }

    private void removed(DisplayKey key) {
        MessageKey message = key.message;
        if (--message.recordCount == 0 && message.alias != null) aliases.remove(message.alias, message);
    }

    final class Entry {
        private final long epoch;
        private final ArrayList<WeakReference<Object>> owners = new ArrayList<>();
        private Entry redirect;
        private String accepted;
        private String preview = "";
        private boolean consumed;
        private TranslationReveal.Plan plan;
        private long started;
        private int duration;

        Entry(long epoch) { this.epoch = epoch; }
        private Entry root() { return redirect == null ? this : (redirect = redirect.root()); }
        boolean sharesWith(Entry other) { return other != null && root() == other.root(); }
        boolean valid() { return epoch == generation; }
        boolean consumed() { return root().consumed; }
        String acceptedText() { Entry value = root(); return value.valid() ? value.accepted : null; }
        boolean animating() { Entry value = root(); return value.valid() && value.plan != null && !value.consumed; }

        void attach(Object owner) {
            Entry value = root();
            if (!value.valid()) return;
            value.addOwner(owner);
            trim(value);
        }

        private void addOwner(Object owner) {
            for (Iterator<WeakReference<Object>> it = owners.iterator(); it.hasNext();) {
                Object value = it.next().get();
                if (value == null) it.remove();
                else if (value == owner) return;
            }
            owners.add(new WeakReference<>(owner));
        }

        private boolean hasOwners() {
            owners.removeIf(item -> item.get() == null);
            return !owners.isEmpty();
        }

        void detach(Object owner) {
            Entry value = root();
            value.owners.removeIf(item -> item.get() == null || item.get() == owner);
            if (!value.hasOwners()) {
                if (value.accepted != null) value.finish();
                else value.preview = "";
                // Retain only identity/consumption in history; successful text remains owned by
                // the independent bounded HTTP cache, or by a row that is still attached.
                value.accepted = null;
                value.preview = "";
                value.plan = null;
            }
            trim(null);
        }

        void progress(String text) {
            Entry value = root();
            if (value.valid() && !value.consumed && value.accepted == null) value.preview = text;
        }

        void accept(String text, long now, boolean animated, boolean byCharacter, int durationMillis, String shown) {
            Entry value = root();
            if (!value.valid()) return;
            if (Objects.equals(value.accepted, text)) return; // A second View cannot restart the shared clock.
            value.accepted = text;
            if (value.consumed || !animated || text.equals(shown)) {
                value.finish();
            } else {
                int start = text.startsWith(shown) ? shown.length() : 0;
                value.preview = text.substring(0, start);
                value.plan = new TranslationReveal.Plan(text, start, byCharacter);
                value.started = now;
                value.duration = durationMillis;
            }
        }

        String display(long now) {
            Entry value = root();
            if (!value.valid()) return "";
            if (value.accepted == null) return value.preview;
            if (value.consumed) return value.accepted;
            int end = value.plan.endAt(Math.max(0, now - value.started), value.duration);
            if (end >= value.accepted.length()) value.finish();
            else value.preview = value.accepted.substring(0, end);
            return value.preview;
        }

        void finish() {
            Entry value = root();
            if (!value.valid() || value.accepted == null) return;
            value.consumed = true;
            value.preview = value.accepted;
            value.plan = null;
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
                // Message base data can be inherited on supported TikTok builds.
            } catch (ReflectiveOperationException | RuntimeException ignored) { return null; }
        }
        return null;
    }

    private static final class IdentityReference extends WeakReference<Object> {
        final int hash;
        IdentityReference(Object value, ReferenceQueue<Object> queue) { super(value, queue); hash = System.identityHashCode(value); }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object value) {
            if (this == value) return true;
            return value instanceof IdentityReference && get() != null && get() == ((IdentityReference) value).get();
        }
    }

    private static final class MessageKey {
        final long room, id, reference;
        private IdentityReference alias;
        private int recordCount;
        MessageKey(long room, long id, long reference) { this.room = room; this.id = id; this.reference = reference; }
        @Override public int hashCode() { return Objects.hash(room, id, reference); }
        @Override public boolean equals(Object value) {
            if (!(value instanceof MessageKey)) return false;
            MessageKey other = (MessageKey) value;
            return room == other.room && id == other.id && reference == other.reference;
        }
    }

    private static final class DisplayKey {
        final MessageKey message;
        final String configuration, original;
        DisplayKey(MessageKey message, String configuration, String original) {
            this.message = message; this.configuration = configuration; this.original = original;
        }
        @Override public int hashCode() { return Objects.hash(message, configuration, original); }
        @Override public boolean equals(Object value) {
            if (!(value instanceof DisplayKey)) return false;
            DisplayKey other = (DisplayKey) value;
            return message.equals(other.message) && Objects.equals(configuration, other.configuration)
                    && Objects.equals(original, other.original);
        }
    }
}
