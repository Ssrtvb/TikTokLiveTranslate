package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;
import static org.junit.Assert.*;

public class DraftRestorationStoreTest {
    @Test public void closingAndRecreatingTheSameUnsentDraftKeepsItsOriginalAndPayload() {
        DraftRestorationStore<Object> store = new DraftRestorationStore<>();
        long first = store.newOwner(), second = store.newOwner();
        Object emoji = new Object();
        store.accept(first, 42, "plain", "你好 [thanks]", "Hello [thanks]", emoji);
        assertNull(store.restore(second, 42, "plain", "Hello [thanks]"));
        store.suspend(first, 42, "plain", "Hello [thanks]");
        DraftRestorationStore.Entry<Object> restored = store.restore(second, 42, "plain", "Hello [thanks]");
        assertNotNull(restored);
        assertEquals("你好 [thanks]", restored.original);
        assertEquals("Hello [thanks]", restored.translated);
        assertSame(emoji, restored.payload);
        assertNull(store.restore(first, 42, "plain", "Hello [thanks]"));
    }

    @Test public void editedTextDoesNotRegainRestorationByReturningToOldCharacters() {
        DraftRestorationStore<Void> store = sample();
        store.edited(1);
        store.suspend(1, 42, "plain", "Hello");
        assertNull(store.restore(2, 42, "plain", "Hello"));
    }

    @Test public void editingANewDraftConsumesTheSuspendedOriginal() {
        DraftRestorationStore<Void> store = sample();
        store.suspend(1, 42, "plain", "Hello");
        store.edited(2);
        assertNull(store.restore(2, 42, "plain", "Hello"));
    }

    @Test public void oldInputCallbacksCannotDiscardItsReplacementOwnership() {
        DraftRestorationStore<Void> store = sample();
        store.suspend(1, 42, "plain", "Hello");
        assertNotNull(store.restore(2, 42, "plain", "Hello"));
        store.edited(1);
        store.suspend(2, 42, "plain", "Hello");
        assertNotNull(store.restore(3, 42, "plain", "Hello"));
    }

    @Test public void oldInputCannotStealOrDiscardANewerSuspendedDraft() {
        for (String staleText : new String[]{"Hello", "stale edited draft"}) {
            DraftRestorationStore<Void> store = sample();
            store.suspend(1, 42, "plain", "Hello");
            assertNotNull(store.restore(2, 42, "plain", "Hello"));
            store.suspend(2, 42, "plain", "Hello");
            assertNull(store.restore(1, 42, "plain", staleText));
            assertNotNull(store.restore(3, 42, "plain", "Hello"));
        }
    }

    @Test public void differentRoomTextOrReplyContextNeverRestoresAnOldOriginal() {
        for (int mismatch = 0; mismatch < 4; mismatch++) {
            DraftRestorationStore<Void> store = sample();
            store.suspend(1, 42, "plain", "Hello");
            assertNull(store.restore(2, mismatch == 0 ? 43 : 42,
                    mismatch == 1 ? "reply @Alice" : mismatch == 2 ? null : "plain",
                    mismatch == 3 ? "Hello!" : "Hello"));
            assertNull(store.restore(2, 42, "plain", "Hello"));
        }
    }

    @Test public void fullReplyQuoteParticipatesInTheIdentity() {
        DraftRestorationStore<Void> store = new DraftRestorationStore<>();
        String context = "reply @Full Name | quote one";
        store.accept(1, 42, context, "@Full Name 你好", "@Full Name Hello", null);
        store.suspend(1, 42, context, "@Full Name Hello");
        assertNull(store.restore(2, 42, "reply @Full Name | quote two", "@Full Name Hello"));
        assertNull(store.restore(2, 42, context, "@Full Name Hello"));
    }

    @Test public void clearingAfterSendOrRoomExitMakesMatchingTextInsufficient() {
        DraftRestorationStore<Void> store = sample();
        store.suspend(1, 42, "plain", "Hello");
        store.clear();
        assertNull(store.restore(2, 42, "plain", "Hello"));
    }

    @Test public void unknownRoomsMissingContextAndUnchangedResultsAreNotRetained() {
        DraftRestorationStore<Void> store = new DraftRestorationStore<>();
        store.accept(1, 0, "plain", "你好", "Hello", null);
        store.suspend(1, 0, "plain", "Hello");
        assertNull(store.restore(2, 0, "plain", "Hello"));
        store.accept(1, 42, null, "你好", "Hello", null);
        store.suspend(1, 42, null, "Hello");
        assertNull(store.restore(2, 42, null, "Hello"));
        store.accept(1, 42, "plain", "Hello", "Hello", null);
        store.suspend(1, 42, "plain", "Hello");
        assertNull(store.restore(2, 42, "plain", "Hello"));
    }

    private DraftRestorationStore<Void> sample() {
        DraftRestorationStore<Void> store = new DraftRestorationStore<>();
        assertEquals(1, store.newOwner());
        store.accept(1, 42, "plain", "你好", "Hello", null);
        return store;
    }
}
