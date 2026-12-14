package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;

import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Map;

import static org.junit.Assert.*;

public class TranslationDisplayRegistryTest {
    private static final String SOURCE = "same comment";
    private static final String VALUE = "abcdefgh";

    @Test public void sameStableMessageSurvivesObjectAndViewReconstruction() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(10);
        Object view = new Object();
        TranslationDisplayRegistry.Entry first = entry(registry, new Message(1, 12));
        first.attach(view);
        first.accept(VALUE, 0, true, true, 1000, "");
        assertEquals("abcd", first.display(500));
        assertEquals(VALUE, first.display(1000));
        first.detach(view);
        TranslationDisplayRegistry.Entry rebound = entry(registry, new Message(1, 12));
        assertTrue(first.sharesWith(rebound));
        assertTrue(rebound.consumed());
        rebound.accept(VALUE, 2000, true, true, 1000, "");
        assertEquals(VALUE, rebound.display(2000));
    }

    @Test public void differentStableMessagesWithSameBodyAnimateIndependently() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(10);
        TranslationDisplayRegistry.Entry old = entry(registry, new Message(1, 1));
        old.accept(VALUE, 0, false, false, 1000, "");
        TranslationDisplayRegistry.Entry fresh = entry(registry, new Message(1, 2));
        fresh.attach(new Object());
        fresh.accept(VALUE, 2000, true, true, 1000, "");
        assertFalse(old.sharesWith(fresh));
        assertFalse(fresh.consumed());
        assertEquals("", fresh.display(2000));
        assertEquals("abcd", fresh.display(2500));
    }

    @Test public void multipleViewsShareOneClockAndDuplicateAcceptanceDoesNotRestartIt() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(10);
        TranslationDisplayRegistry.Entry one = entry(registry, new Message(1, 2));
        TranslationDisplayRegistry.Entry two = entry(registry, new Message(1, 2));
        Object a = new Object(), b = new Object();
        one.attach(a); two.attach(b);
        one.accept(VALUE, 100, true, true, 1000, "");
        two.accept(VALUE, 600, true, true, 1000, "");
        assertEquals("abcd", one.display(600));
        assertEquals(one.display(600), two.display(600));
        one.detach(a);
        assertFalse(two.consumed());
        assertEquals("abcdef", two.display(900));
        two.detach(b);
        assertTrue(one.consumed());
    }

    @Test public void hidingLastViewConsumesOnlyAnAcceptedResult() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(10);
        TranslationDisplayRegistry.Entry stream = entry(registry, new Message(1, 2));
        Object a = new Object();
        stream.attach(a);
        stream.progress("abc");
        assertEquals("abc", stream.display(0));
        stream.detach(a);
        assertFalse(stream.consumed());
        assertEquals("", stream.display(100));
        stream.attach(a);
        stream.accept(VALUE, 100, true, true, 1000, "");
        assertFalse(stream.consumed());
        stream.detach(a);
        assertTrue(stream.consumed());
        assertEquals("", stream.display(200)); // Detached history need not retain the translated body.
    }

    @Test public void localMessageGetsStableIdWithoutReplayingItsDisplay() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(10);
        Message local = new Message(1, 0);
        TranslationDisplayRegistry.Entry before = entry(registry, local);
        before.accept(VALUE, 0, false, false, 1000, "");
        local.baseMessage.messageId = 17;
        TranslationDisplayRegistry.Entry after = entry(registry, local);
        TranslationDisplayRegistry.Entry reconstructed = entry(registry, new Message(1, 17));
        assertTrue(before.sharesWith(after));
        assertTrue(after.sharesWith(reconstructed));
        assertTrue(reconstructed.consumed());
    }

    @Test public void stableIdUpgradeMergesWithExistingCanonicalRecord() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(10);
        Message local = new Message(1, 0);
        TranslationDisplayRegistry.Entry pending = entry(registry, local);
        Object a = new Object(), b = new Object(); pending.attach(a);
        pending.progress("abc");
        TranslationDisplayRegistry.Entry server = entry(registry, new Message(1, 17));
        server.attach(b);
        server.accept(VALUE, 0, true, true, 1000, "");
        local.baseMessage.messageId = 17;
        TranslationDisplayRegistry.Entry promoted = entry(registry, local);
        assertTrue(pending.sharesWith(server));
        assertTrue(promoted.sharesWith(server));
        pending.detach(a);
        assertFalse(server.consumed());
        server.detach(b);
        assertTrue(server.consumed());
    }

    @Test public void missingIdsUseReferenceIdentityEvenIfModelsOverrideEquality() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(10);
        Message a = new Message(1, 0), b = new Message(1, 0);
        assertFalse(entry(registry, a).sharesWith(entry(registry, b)));
        assertTrue(entry(registry, a).sharesWith(entry(registry, a)));
    }

    @Test public void roomConfigurationAndOriginalArePartOfDisplayIdentity() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(10);
        TranslationDisplayRegistry.Entry base = entry(registry, new Message(1, 12));
        assertFalse(base.sharesWith(entry(registry, new Message(2, 12))));
        assertFalse(base.sharesWith(registry.entry(new Message(1, 12), 1, "new configuration", SOURCE)));
        assertFalse(base.sharesWith(registry.entry(new Message(1, 12), 1, "config", "edited source")));
    }

    @Test public void capacityEvictsInactiveHistoryWithoutDisruptingActiveAnimation() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(2);
        TranslationDisplayRegistry.Entry one = entry(registry, new Message(1, 1));
        Object owner = new Object(); one.attach(owner);
        one.accept(VALUE, 0, true, true, 1000, "");
        TranslationDisplayRegistry.Entry two = entry(registry, new Message(1, 2));
        two.accept(VALUE, 0, false, true, 1000, "");
        entry(registry, new Message(1, 3));
        assertEquals(2, registry.size());
        assertTrue(one.sharesWith(entry(registry, new Message(1, 1))));
        assertFalse(two.sharesWith(entry(registry, new Message(1, 2))));
        registry.setLimit(1);
        assertEquals(1, registry.size());
        assertEquals("abcd", one.display(500));
        one.detach(owner);
        assertTrue(one.consumed());
    }

    @Test public void clearInvalidatesOldHandlesAndCapacityChangesPreserveConsumedRecords() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(10);
        TranslationDisplayRegistry.Entry one = entry(registry, new Message(1, 1));
        one.accept(VALUE, 0, false, true, 1000, "");
        registry.setLimit(8);
        assertTrue(one.sharesWith(entry(registry, new Message(1, 1))));
        registry.clear();
        assertFalse(one.valid());
        assertFalse(one.sharesWith(entry(registry, new Message(1, 1))));
        one.progress("late preview");
        one.accept("late result", 0, false, false, 1000, "");
        assertEquals("", one.display(0));
    }

    @Test public void activeEntriesCanTemporarilyExceedLimitUntilTheyDetach() {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(1);
        TranslationDisplayRegistry.Entry one = entry(registry, new Message(1, 1));
        Object a = new Object(), b = new Object(); one.attach(a);
        TranslationDisplayRegistry.Entry two = entry(registry, new Message(1, 2)); two.attach(b);
        assertEquals(2, registry.size());
        one.detach(a);
        assertEquals(1, registry.size());
        assertTrue(two.sharesWith(entry(registry, new Message(1, 2))));
    }

    @Test public void fallbackAliasesAreEvictedEvenWhenHostRetainsEveryModel() throws Exception {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(2);
        ArrayList<Message> retainedByHost = new ArrayList<>();
        Message first = new Message(1, 0); retainedByHost.add(first);
        TranslationDisplayRegistry.Entry old = entry(registry, first);
        for (int i = 0; i < 20; i++) {
            Message model = new Message(1, 0); retainedByHost.add(model);
            entry(registry, model);
        }
        assertEquals(21, retainedByHost.size());
        assertEquals(2, registry.size());
        assertEquals(2, aliases(registry).size());
        assertFalse(old.sharesWith(entry(registry, first)));
        assertEquals(2, aliases(registry).size());
        registry.setLimit(1);
        assertEquals(1, aliases(registry).size());
    }

    @Test public void fallbackAliasSurvivesUntilItsLastConfigurationIsEvicted() throws Exception {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(2);
        Message local = new Message(1, 0);
        TranslationDisplayRegistry.Entry original = entry(registry, local);
        original.accept(VALUE, 0, false, false, 1000, "");
        TranslationDisplayRegistry.Entry changed = registry.entry(local, 0, "new config", SOURCE);
        changed.accept(VALUE, 0, false, false, 1000, "");
        entry(registry, new Message(1, 99)); // Evicts only the first configuration.
        assertEquals(1, aliases(registry).size());
        assertTrue(changed.sharesWith(registry.entry(local, 0, "new config", SOURCE)));
        local.baseMessage.messageId = 17;
        assertTrue(changed.sharesWith(registry.entry(local, 0, "new config", SOURCE)));
        assertTrue(changed.sharesWith(registry.entry(new Message(1, 17), 0, "new config", SOURCE)));
        assertEquals(0, aliases(registry).size());
    }

    @Test public void activeFallbackAliasesFollowTheSameTemporaryOverflowAsTheirRecords() throws Exception {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(1);
        Message first = new Message(1, 0), second = new Message(1, 0);
        Object a = new Object(), b = new Object();
        TranslationDisplayRegistry.Entry one = entry(registry, first); one.attach(a);
        TranslationDisplayRegistry.Entry two = entry(registry, second); two.attach(b);
        assertEquals(2, registry.size());
        assertEquals(2, aliases(registry).size());
        assertTrue(one.sharesWith(entry(registry, first)));
        one.detach(a);
        assertEquals(1, registry.size());
        assertEquals(1, aliases(registry).size());
        assertTrue(two.sharesWith(entry(registry, second)));
    }

    @Test public void fallbackAliasesUseWeakReferencesAndCollectedModelsAreRemoved() throws Exception {
        TranslationDisplayRegistry registry = new TranslationDisplayRegistry(2);
        Message local = new Message(1, 0);
        entry(registry, local);
        Reference<?> reference = (Reference<?>) aliases(registry).keySet().iterator().next();
        assertSame(local, reference.get());
        reference.clear(); reference.enqueue();
        entry(registry, new Message(1, 99));
        assertTrue(aliases(registry).isEmpty());
        registry.clear();
        assertEquals(0, registry.size());
    }

    private static Map<?, ?> aliases(TranslationDisplayRegistry registry) throws Exception {
        Field field = TranslationDisplayRegistry.class.getDeclaredField("aliases");
        field.setAccessible(true);
        return (Map<?, ?>) field.get(registry);
    }

    private static TranslationDisplayRegistry.Entry entry(TranslationDisplayRegistry registry, Object model) {
        return registry.entry(model, 0, "config", SOURCE);
    }

    private static class Base { public long roomId, messageId; }
    private static class Message {
        public final Base baseMessage = new Base();
        Message(long room, long id) { baseMessage.roomId = room; baseMessage.messageId = id; }
        @Override public boolean equals(Object ignored) { return true; }
        @Override public int hashCode() { return 1; }
    }
}
