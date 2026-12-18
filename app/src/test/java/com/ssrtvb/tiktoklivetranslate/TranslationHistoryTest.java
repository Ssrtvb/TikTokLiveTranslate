package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;

import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Map;

import static org.junit.Assert.*;

public class TranslationHistoryTest {
    private static final String SOURCE = "same comment";
    private static final String VALUE = "abcdefgh";

    @Test public void sameStableMessageSurvivesObjectAndViewReconstructionWithItsText() {
        TranslationHistory history = new TranslationHistory(10);
        Object owner = new Object();
        TranslationHistory.Entry first = entry(history, new Message(1, 12));
        first.attach(owner);
        first.accept(VALUE, 0, true, true, 1000, "");
        assertEquals("abcd", first.display(500));
        first.detach(owner);
        TranslationHistory.Entry rebound = entry(history, new Message(1, 12));
        assertTrue(first.sharesWith(rebound));
        assertTrue(rebound.consumed());
        assertEquals(VALUE, rebound.acceptedText());
        assertEquals(VALUE, rebound.display(86_400_000));
        rebound.accept(VALUE, 86_400_000, true, true, 1000, "");
        assertEquals(VALUE, rebound.display(86_400_000));
    }

    @Test public void moreThan512DetachedResultsRemainAvailableWithinTheConfiguredLimit() {
        TranslationHistory history = new TranslationHistory(1000);
        TranslationHistory.Entry first = null;
        for (int id = 1; id <= 700; id++) {
            TranslationHistory.Entry current = success(history, new Message(1, id), "source " + id, "value " + id);
            if (first == null) first = current;
        }
        assertEquals(700, history.size());
        assertTrue(first.valid());
        assertEquals("value 1", history.find(first.contentKey()));
        assertEquals("value 1", first.display(2 * 86_400_000L));
    }

    @Test public void differentStableMessagesWithSameBodyShareTextButAnimateIndependently() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry old = success(history, new Message(1, 1));
        TranslationHistory.Entry fresh = entry(history, new Message(1, 2));
        Object owner = new Object(); fresh.attach(owner);
        assertNull("a shared result is not yet this new message's acceptance", fresh.acceptedText());
        assertEquals(VALUE, history.find(fresh.contentKey()));
        fresh.accept(VALUE, 2000, true, true, 1000, "");
        assertFalse(old.sharesWith(fresh));
        assertFalse(fresh.consumed());
        assertEquals("", fresh.display(2000));
        assertEquals("abcd", fresh.display(2500));
        assertEquals(2, history.size());
        assertEquals(textCost(SOURCE, VALUE), history.textBytes());
    }

    @Test public void multipleViewsShareOneClockAndDuplicateAcceptanceDoesNotRestartIt() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry one = entry(history, new Message(1, 2));
        TranslationHistory.Entry two = entry(history, new Message(1, 2));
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
        assertEquals(VALUE, one.acceptedText());
    }

    @Test public void unfinishedPreviewDoesNotBecomeHistoryOrSurviveItsLastBinding() throws Exception {
        TranslationHistory history = new TranslationHistory(10);
        Message model = new Message(1, 0);
        TranslationHistory.Entry stream = entry(history, model);
        TranslationHistory.ContentKey key = stream.contentKey();
        Object owner = new Object(); stream.attach(owner);
        stream.progress("abc");
        assertEquals("abc", stream.display(0));
        assertEquals(0, history.size());
        assertEquals(0, history.textBytes());
        assertNull(history.find(key));
        stream.detach(owner);
        assertFalse(stream.valid());
        assertFalse(stream.consumed());
        assertEquals("", stream.display(100));
        stream.accept(VALUE, 100, false, false, 1000, "");
        assertEquals(0, history.size());
        assertTrue(aliases(history).isEmpty());
        TranslationHistory.Entry retried = entry(history, model);
        retried.attach(owner);
        retried.accept(VALUE, 100, true, true, 1000, "");
        assertFalse(retried.consumed());
        retried.detach(owner);
        assertTrue(retried.consumed());
        assertEquals(VALUE, retried.display(200));
    }

    @Test public void repeatedFailedMessagesDoNotConsumeHistoryOrAliases() throws Exception {
        TranslationHistory history = new TranslationHistory(2);
        ArrayList<Message> retainedByHost = new ArrayList<>();
        for (int id = 0; id < 1000; id++) {
            Message model = new Message(1, 0); retainedByHost.add(model);
            TranslationHistory.Entry pending = entry(history, model);
            Object owner = new Object(); pending.attach(owner);
            pending.progress("incomplete");
            pending.detach(owner);
        }
        assertEquals(1000, retainedByHost.size());
        assertEquals(0, history.size());
        assertEquals(0, history.textBytes());
        assertTrue(aliases(history).isEmpty());
    }

    @Test public void localMessageGetsStableIdWithoutReplayingOrIncreasingHistory() {
        TranslationHistory history = new TranslationHistory(10);
        Message local = new Message(1, 0);
        TranslationHistory.Entry before = success(history, local);
        local.baseMessage.messageId = 17;
        TranslationHistory.Entry after = entry(history, local);
        TranslationHistory.Entry reconstructed = entry(history, new Message(1, 17));
        assertTrue(before.sharesWith(after));
        assertTrue(after.sharesWith(reconstructed));
        assertTrue(reconstructed.consumed());
        assertEquals(VALUE, reconstructed.acceptedText());
        assertEquals(1, history.size());
        assertEquals(textCost(SOURCE, VALUE), history.textBytes());
    }

    @Test public void stableIdUpgradeMergesPendingPreviewWithTheAcceptedCanonicalClock() {
        TranslationHistory history = new TranslationHistory(10);
        Message local = new Message(1, 0);
        TranslationHistory.Entry pending = entry(history, local);
        Object a = new Object(), b = new Object(); pending.attach(a);
        pending.progress("abc");
        TranslationHistory.Entry server = entry(history, new Message(1, 17));
        server.attach(b);
        server.accept(VALUE, 0, true, true, 1000, "");
        local.baseMessage.messageId = 17;
        TranslationHistory.Entry promoted = entry(history, local);
        assertTrue(pending.sharesWith(server));
        assertTrue(promoted.sharesWith(server));
        assertEquals(1, history.size());
        assertEquals("abcd", pending.display(500));
        pending.detach(a);
        assertFalse(server.consumed());
        server.detach(b);
        assertTrue(server.consumed());
        assertEquals(VALUE, pending.acceptedText());
    }

    @Test public void mergingTwoSuccessfulIdentitiesReleasesExactlyOneRecordReference() throws Exception {
        TranslationHistory history = new TranslationHistory(10);
        Message local = new Message(1, 0);
        TranslationHistory.Entry before = success(history, local);
        TranslationHistory.Entry canonical = success(history, new Message(1, 17));
        assertEquals(2, history.size());
        local.baseMessage.messageId = 17;
        TranslationHistory.Entry merged = entry(history, local);
        assertTrue(before.sharesWith(canonical));
        assertTrue(merged.sharesWith(canonical));
        assertTrue(before.valid());
        assertEquals(1, history.size());
        assertEquals(textCost(SOURCE, VALUE), history.textBytes());
        assertEquals(VALUE, history.find(merged.contentKey()));
        assertTrue(aliases(history).isEmpty());
        history.clear();
        assertEquals(0, history.textBytes());
        assertFalse(before.valid());
    }

    @Test public void missingIdsUseReferenceIdentityEvenIfModelsOverrideEquality() {
        TranslationHistory history = new TranslationHistory(10);
        Message a = new Message(1, 0), b = new Message(1, 0);
        TranslationHistory.Entry one = entry(history, a), two = entry(history, b);
        assertFalse(one.sharesWith(two));
        assertTrue(one.sharesWith(entry(history, a)));
    }

    @Test public void roomConfigurationAndExactOriginalArePartOfContentAndMessageIdentity() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry base = success(history, new Message(1, 12));
        assertFalse(base.sharesWith(entry(history, new Message(2, 12))));
        assertFalse(base.sharesWith(history.entry(new Message(1, 12), 1, "new configuration", SOURCE)));
        assertFalse(base.sharesWith(history.entry(new Message(1, 12), 1, "config", "edited source")));
        assertNull(history.find(new TranslationHistory.ContentKey(2, "config", SOURCE)));
        assertNull(history.find(new TranslationHistory.ContentKey(1, "new configuration", SOURCE)));
        assertNull(history.find(new TranslationHistory.ContentKey(1, "config", SOURCE + " ")));
        assertEquals(VALUE, history.find(new TranslationHistory.ContentKey(1, "config", new String(SOURCE))));
    }

    @Test public void successfulRecordsUseTheSameCanonicalContentKeyAndText() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry first = success(history, new Message(1, 1), new String(SOURCE), new String(VALUE));
        TranslationHistory.Entry second = success(history, new Message(1, 2), new String(SOURCE), new String(VALUE));
        assertSame(first.contentKey(), second.contentKey());
        assertSame(first.acceptedText(), second.acceptedText());
        assertEquals(textCost(SOURCE, VALUE), history.textBytes());
    }

    @Test public void retranslationReplacesSharedMessagesAndDraftWithoutCrossingRoomOrConfiguration() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry first = success(history, new Message(1, 1));
        TranslationHistory.Entry second = success(history, new Message(1, 2));
        TranslationHistory.ContentKey shared = first.contentKey();
        history.acceptDraft(shared, VALUE);
        TranslationHistory.Entry otherRoom = success(history, new Message(2, 1));
        TranslationHistory.Entry otherConfiguration = history.entry(new Message(1, 1), 1, "other configuration", SOURCE);
        otherConfiguration.accept(VALUE, 0, false, false, 0, "");
        long generation = history.generation();

        String replacement = "a new translation";
        assertTrue(first.replace(replacement));
        assertEquals(generation, history.generation());
        assertEquals(5, history.size());
        assertEquals(replacement, first.acceptedText());
        assertSame(first.acceptedText(), second.acceptedText());
        assertSame(shared, first.contentKey());
        assertEquals(replacement, history.find(shared));
        assertEquals(VALUE, otherRoom.acceptedText());
        assertEquals(VALUE, otherConfiguration.acceptedText());
        assertEquals(textCost(SOURCE, replacement) + 2 * textCost(SOURCE, VALUE), history.textBytes());

        // Remove both message references. The separately retained composer success still owns the new result.
        history.setLimit(3);
        assertFalse(first.valid());
        assertFalse(second.valid());
        assertEquals(replacement, history.find(shared));
        history.setLimit(2);
        assertNull(history.find(shared));
        assertEquals(2 * textCost(SOURCE, VALUE), history.textBytes());
        history.clear();
        assertEquals(0, history.textBytes());
    }

    @Test public void retranslationFinishesOldClocksAndNewMessagesStillAnimateIndependently() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry consumed = success(history, new Message(1, 1));
        TranslationHistory.Entry playing = entry(history, new Message(1, 2));
        Object playingOwner = new Object(); playing.attach(playingOwner);
        playing.accept(VALUE, 1000, true, true, 1000, "");
        assertEquals("abcd", playing.display(1500));
        String replacement = "xy";

        assertTrue(consumed.replace(replacement));
        assertTrue(consumed.consumed());
        assertTrue(playing.consumed());
        assertFalse(consumed.animating());
        assertFalse(playing.animating());
        assertEquals(replacement, consumed.display(1600));
        assertEquals(replacement, playing.display(1600));
        playing.accept(VALUE, 1700, true, true, 1000, "");
        assertEquals(replacement, playing.display(1700));

        TranslationHistory.Entry fresh = entry(history, new Message(1, 3));
        Object newOwner = new Object(); fresh.attach(newOwner);
        assertNull(fresh.acceptedText());
        assertEquals(replacement, history.find(fresh.contentKey()));
        fresh.accept(history.find(fresh.contentKey()), 2000, true, true, 1000, "");
        assertTrue(fresh.animating());
        assertFalse(fresh.consumed());
        assertEquals("", fresh.display(2000));
        assertEquals("x", fresh.display(2500));
        assertEquals(replacement, fresh.display(3000));
        playing.detach(playingOwner);
        fresh.detach(newOwner);
    }

    @Test public void selectedMessageReplaysEvenIdenticalTextWithoutRestartingOtherMessages() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry selected = success(history, new Message(1, 1));
        TranslationHistory.Entry other = success(history, new Message(1, 2));
        TranslationHistory.Entry pin = entry(history, new Message(1, 1));
        Object owner = new Object();
        selected.attach(owner);
        assertTrue(selected.replace(VALUE));
        selected.reveal(1000, true, 800, "");
        assertEquals("ab", pin.display(1200));
        assertEquals(VALUE, other.display(1200));
        assertEquals(VALUE, history.find(selected.contentKey()));
        assertEquals(VALUE, pin.display(1800));
        assertTrue(selected.replace("ab[thanks]cdefghij"));
        selected.reveal(2000, false, 800, "ab");
        assertEquals("ab", pin.display(2000));
        assertEquals("ab[thanks]", pin.display(2100));
        assertEquals("ab[thanks]cdefghij", other.display(2100));
        selected.detach(owner);
        assertFalse(pin.animating());
        assertEquals("ab[thanks]cdefghij", pin.display(2200));
    }

    @Test public void repeatedRetranslationsAdjustUniqueTextCostAndReleaseEveryReference() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry first = success(history, new Message(1, 1));
        TranslationHistory.Entry second = success(history, new Message(1, 2));
        TranslationHistory.ContentKey shared = first.contentKey();
        history.acceptDraft(shared, VALUE);
        String large = "a much longer replacement than the original translation";
        assertTrue(first.replace(large));
        assertEquals(textCost(SOURCE, large), history.textBytes());
        assertTrue(second.replace("x"));
        assertEquals(textCost(SOURCE, "x"), history.textBytes());
        assertTrue(first.replace("x"));
        assertEquals(textCost(SOURCE, "x"), history.textBytes());
        assertEquals(3, history.size());
        history.setLimit(1);
        assertEquals("x", history.find(shared));
        history.acceptDraft(new TranslationHistory.ContentKey(1, "config", "other"), "result");
        assertNull(history.find(shared));
        assertEquals(textCost("other", "result"), history.textBytes());
        history.clear();
        assertEquals(0, history.textBytes());
    }

    @Test public void retranslationUsesNormalTextBudgetAndProtectsVisibleOwners() {
        long budget = textCost(SOURCE, VALUE);
        TranslationHistory history = new TranslationHistory(10, budget);
        TranslationHistory.Entry visible = entry(history, new Message(1, 1));
        Object owner = new Object(); visible.attach(owner);
        visible.accept(VALUE, 0, false, false, 0, "");
        TranslationHistory.Entry inactive = success(history, new Message(1, 2));
        TranslationHistory.ContentKey shared = visible.contentKey();
        String larger = VALUE + VALUE;
        assertTrue(visible.replace(larger));
        assertTrue(visible.valid());
        assertFalse(inactive.valid());
        assertEquals(1, history.size());
        assertEquals(larger, history.find(shared));
        assertEquals(textCost(SOURCE, larger), history.textBytes());
        assertFalse(history.needsTrim());
        visible.detach(owner);
        assertFalse(visible.valid());
        assertNull(history.find(shared));
        assertEquals(0, history.size());
        assertEquals(0, history.textBytes());
    }

    @Test public void replacementRejectsUnacceptedEmptyAndDisposedResultsWithoutCreatingHistory() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry accepted = success(history, new Message(1, 1));
        TranslationHistory.Entry pending = entry(history, new Message(1, 2));
        assertFalse(pending.replace("not an accepted retranslation"));
        assertFalse(accepted.replace(null));
        assertFalse(accepted.replace(""));
        assertFalse(accepted.replace("   "));
        assertEquals(VALUE, accepted.acceptedText());
        assertEquals(1, history.size());
        assertEquals(textCost(SOURCE, VALUE), history.textBytes());
        history.clear();
        assertFalse(accepted.replace("late result"));
        assertFalse(pending.replace("late result"));
        assertEquals(0, history.size());
        assertEquals(0, history.textBytes());
    }

    @Test public void replacementThroughPromotedHandleUpdatesCanonicalEntry() {
        TranslationHistory history = new TranslationHistory(10);
        Message local = new Message(1, 0);
        TranslationHistory.Entry oldHandle = success(history, local);
        TranslationHistory.Entry canonical = success(history, new Message(1, 17));
        local.baseMessage.messageId = 17;
        entry(history, local);
        assertTrue(oldHandle.sharesWith(canonical));
        assertTrue(oldHandle.replace("new"));
        assertEquals("new", canonical.acceptedText());
        assertEquals("new", history.find(canonical.contentKey()));
        assertEquals(1, history.size());
        assertEquals(textCost(SOURCE, "new"), history.textBytes());
        history.clear();
        assertEquals(0, history.textBytes());
    }

    @Test public void unknownRoomReplacementStaysWithinItsEphemeralBinding() {
        TranslationHistory history = new TranslationHistory(10);
        Message model = new Message(0, 1);
        TranslationHistory.Entry first = entry(history, model), second = entry(history, model);
        Object a = new Object(), b = new Object(); first.attach(a); second.attach(b);
        first.accept(VALUE, 0, false, false, 0, "");
        second.accept(VALUE, 0, false, false, 0, "");
        assertTrue(first.replace("new"));
        assertEquals("new", first.acceptedText());
        assertEquals(VALUE, second.acceptedText());
        assertTrue(first.consumed());
        assertNull(history.find(first.contentKey()));
        assertEquals(0, history.size());
        assertEquals(0, history.textBytes());
        first.detach(a); second.detach(b);
        assertFalse(first.valid());
        assertFalse(second.valid());
    }

    @Test public void capacityEvictsWholeInactiveRecordsWithoutDisruptingVisibleAnimation() {
        TranslationHistory history = new TranslationHistory(2);
        TranslationHistory.Entry one = entry(history, new Message(1, 1));
        Object owner = new Object(); one.attach(owner);
        one.accept(VALUE, 0, true, true, 1000, "");
        TranslationHistory.Entry two = success(history, new Message(1, 2));
        TranslationHistory.ContentKey shared = two.contentKey();
        success(history, new Message(1, 3));
        assertEquals(2, history.size());
        assertTrue(one.valid());
        assertFalse(two.valid());
        assertNull(two.acceptedText());
        assertNull(two.contentKey());
        assertEquals("", two.display(500));
        two.accept("late result", 0, false, false, 0, "");
        assertEquals(2, history.size());
        assertEquals(VALUE, history.find(shared));
        history.setLimit(1);
        assertEquals(1, history.size());
        assertEquals("abcd", one.display(500));
        one.detach(owner);
        assertTrue(one.consumed());
    }

    @Test public void lookingUpSharedContentDoesNotRefreshEveryMessageUsingIt() {
        TranslationHistory history = new TranslationHistory(2);
        TranslationHistory.Entry first = success(history, new Message(1, 1));
        TranslationHistory.Entry second = success(history, new Message(1, 2));
        assertEquals(VALUE, history.find(first.contentKey()));
        success(history, new Message(1, 3));
        assertFalse(first.valid());
        assertTrue(second.valid());
        assertEquals(2, history.size());
    }

    @Test public void visitingOneMessageUpdatesOnlyThatRecordsLruPosition() {
        TranslationHistory history = new TranslationHistory(2);
        TranslationHistory.Entry first = success(history, new Message(1, 1));
        TranslationHistory.Entry second = success(history, new Message(1, 2));
        assertTrue(first.sharesWith(entry(history, new Message(1, 1))));
        success(history, new Message(1, 3));
        assertTrue(first.valid());
        assertFalse(second.valid());
    }

    @Test public void resultsDisappearOnlyAfterTheirLastRetainedRecordIsRemoved() {
        TranslationHistory history = new TranslationHistory(2);
        TranslationHistory.Entry first = success(history, new Message(1, 1));
        TranslationHistory.ContentKey shared = first.contentKey();
        TranslationHistory.Entry second = success(history, new Message(1, 2));
        success(history, new Message(1, 3), "other", "different");
        assertFalse(first.valid());
        assertTrue(second.valid());
        assertEquals(VALUE, history.find(shared));
        success(history, new Message(1, 4), "four", "quatre");
        assertFalse(second.valid());
        assertNull(history.find(shared));
        assertEquals(textCost("other", "different") + textCost("four", "quatre"), history.textBytes());
    }

    @Test public void draftSuccessesShareTheSameTotalBudgetAndCanonicalResults() {
        TranslationHistory history = new TranslationHistory(2);
        TranslationHistory.Entry message = success(history, new Message(1, 1));
        TranslationHistory.ContentKey key = message.contentKey();
        history.acceptDraft(new TranslationHistory.ContentKey(1, "config", new String(SOURCE)), VALUE);
        assertEquals(2, history.size());
        assertEquals(textCost(SOURCE, VALUE), history.textBytes());
        history.acceptDraft(key, VALUE);
        assertEquals(2, history.size());
        TranslationHistory.ContentKey other = new TranslationHistory.ContentKey(1, "config", "other");
        history.acceptDraft(other, "different");
        assertEquals(2, history.size());
        assertFalse(message.valid());
        assertEquals(VALUE, history.find(key));
        history.setLimit(1);
        assertNull(history.find(key));
        assertEquals("different", history.find(other));
    }

    @Test public void textBudgetCountsUniqueBodiesAndEvictsWholeRecords() {
        long oneResult = textCost(SOURCE, VALUE);
        TranslationHistory history = new TranslationHistory(100, oneResult + 1);
        TranslationHistory.Entry first = success(history, new Message(1, 1));
        TranslationHistory.Entry second = success(history, new Message(1, 2));
        TranslationHistory.ContentKey key = first.contentKey();
        assertEquals(2, history.size());
        assertEquals(oneResult, history.textBytes());
        TranslationHistory.Entry third = success(history, new Message(1, 3), "other", "different");
        assertFalse(first.valid());
        assertFalse(second.valid());
        assertTrue(third.valid());
        assertNull(history.find(key));
        assertEquals(textCost("other", "different"), history.textBytes());
    }

    @Test public void activeRecordsMayExceedCountAndTextBudgetsUntilTheyDetach() {
        TranslationHistory history = new TranslationHistory(1, 1);
        Object a = new Object(), b = new Object();
        TranslationHistory.Entry first = entry(history, new Message(1, 1)); first.attach(a);
        TranslationHistory.Entry second = entry(history, new Message(1, 2)); second.attach(b);
        first.accept(VALUE, 0, true, true, 1000, "");
        second.accept(VALUE, 0, true, true, 1000, "");
        assertEquals(2, history.size());
        assertFalse("all candidates are active, so do not spin the UI trim queue", history.needsTrim());
        first.detach(a);
        assertFalse(first.valid());
        assertTrue(second.valid());
        assertEquals(1, history.size());
        assertFalse(history.needsTrim());
        second.detach(b);
        assertFalse(second.valid());
        assertEquals(0, history.size());
        assertEquals(0, history.textBytes());
    }

    @Test public void largeLimitReductionConvergesInBoundedBatches() {
        TranslationHistory history = new TranslationHistory(1000);
        for (int id = 1; id <= 1000; id++) success(history, new Message(1, id));
        history.setLimit(1);
        assertTrue("the limit edit does not synchronously remove all 999 records", history.size() > 1);
        int batches = 0;
        while (history.needsTrim()) { history.trimBatch(); assertTrue(++batches < 10); }
        assertEquals(1, history.size());
        assertEquals(VALUE, history.find(new TranslationHistory.ContentKey(1, "config", SOURCE)));
    }

    @Test public void lookupProtectsItsReturnedRecordUntilTheCallerCanAttach() {
        TranslationHistory history = new TranslationHistory(200);
        Object visibleOwner = new Object(), reboundOwner = new Object();
        TranslationHistory.Entry visible = entry(history, new Message(1, 1));
        visible.attach(visibleOwner);
        visible.accept(VALUE, 0, false, false, 0, "");
        TranslationHistory.Entry last = null;
        for (int id = 2; id <= 141; id++) last = success(history, new Message(1, id));
        history.setLimit(1);
        assertTrue(history.needsTrim());
        TranslationHistory.Entry rebound = entry(history, new Message(1, 141));
        assertTrue(last.sharesWith(rebound));
        assertTrue("lookup must not evict its own handle before attach", rebound.valid());
        rebound.attach(reboundOwner);
        assertEquals(2, history.size());
        assertFalse(history.needsTrim());
        visible.detach(visibleOwner);
        assertEquals(1, history.size());
        assertTrue(rebound.valid());
    }

    @Test public void clearInvalidatesAcceptedPendingAndUnknownHandlesAndReleasesTheirText() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry accepted = success(history, new Message(1, 1));
        TranslationHistory.Entry pending = entry(history, new Message(1, 2));
        TranslationHistory.Entry unknown = entry(history, new Message(0, 1));
        Object owner = new Object(); unknown.attach(owner);
        unknown.accept(VALUE, 0, false, false, 0, "");
        long before = history.generation();
        history.clear();
        assertTrue(history.generation() > before);
        for (TranslationHistory.Entry entry : new TranslationHistory.Entry[]{accepted, pending, unknown}) {
            assertFalse(entry.valid());
            assertNull(entry.acceptedText());
            assertNull(entry.contentKey());
            entry.progress("late preview");
            entry.accept("late result", 0, false, false, 0, "");
            assertEquals("", entry.display(0));
        }
        assertEquals(0, history.size());
        assertEquals(0, history.textBytes());
    }

    @Test public void retainingOneRoomKeepsItsHandlesButRemovesOtherRoomTextAndDrafts() {
        TranslationHistory history = new TranslationHistory(10);
        TranslationHistory.Entry one = success(history, new Message(1, 1));
        TranslationHistory.Entry two = success(history, new Message(2, 1));
        TranslationHistory.ContentKey removed = two.contentKey();
        history.acceptDraft(removed, VALUE);
        long generation = history.generation();
        history.retainRoom(1);
        assertEquals(generation, history.generation());
        assertTrue(one.valid());
        assertFalse(two.valid());
        assertEquals(1, history.size());
        assertNull(history.find(removed));
        assertEquals(textCost(SOURCE, VALUE), history.textBytes());
    }

    @Test public void unknownRoomsStayEphemeralAndNeverShareAcrossBindings() {
        TranslationHistory history = new TranslationHistory(10);
        Message model = new Message(0, 7);
        TranslationHistory.Entry one = entry(history, model), two = entry(history, model);
        assertFalse(one.sharesWith(two));
        Object owner = new Object(); one.attach(owner);
        one.accept(VALUE, 0, false, false, 0, "");
        assertEquals(VALUE, one.acceptedText());
        assertNull(history.find(one.contentKey()));
        history.acceptDraft(one.contentKey(), VALUE);
        assertEquals(0, history.size());
        assertEquals(0, history.textBytes());
        one.detach(owner);
        assertFalse(one.valid());
        assertNull(one.acceptedText());
        assertNull(two.acceptedText());
    }

    @Test public void fallbackAliasesAreEvictedEvenWhenHostRetainsEveryModel() throws Exception {
        TranslationHistory history = new TranslationHistory(2);
        ArrayList<Message> retainedByHost = new ArrayList<>();
        Message first = new Message(1, 0); retainedByHost.add(first);
        TranslationHistory.Entry old = success(history, first);
        for (int id = 0; id < 20; id++) {
            Message model = new Message(1, 0); retainedByHost.add(model);
            success(history, model);
        }
        assertEquals(21, retainedByHost.size());
        assertEquals(2, history.size());
        assertEquals(2, aliases(history).size());
        assertFalse(old.valid());
        history.setLimit(1);
        assertEquals(1, aliases(history).size());
    }

    @Test public void fallbackAliasSurvivesUntilItsLastConfigurationIsEvicted() throws Exception {
        TranslationHistory history = new TranslationHistory(2);
        Message local = new Message(1, 0);
        TranslationHistory.Entry original = success(history, local);
        TranslationHistory.Entry changed = history.entry(local, 0, "new config", SOURCE);
        changed.accept(VALUE, 0, false, false, 0, "");
        success(history, new Message(1, 99));
        assertFalse(original.valid());
        assertEquals(1, aliases(history).size());
        local.baseMessage.messageId = 17;
        assertTrue(changed.sharesWith(history.entry(local, 0, "new config", SOURCE)));
        assertTrue(changed.sharesWith(history.entry(new Message(1, 17), 0, "new config", SOURCE)));
        assertTrue(aliases(history).isEmpty());
    }

    @Test public void activeFallbackAliasesAreProtectedWithTheirSuccessfulRecords() throws Exception {
        TranslationHistory history = new TranslationHistory(1);
        Message a = new Message(1, 0), b = new Message(1, 0);
        Object ownerA = new Object(), ownerB = new Object();
        TranslationHistory.Entry first = entry(history, a); first.attach(ownerA);
        TranslationHistory.Entry second = entry(history, b); second.attach(ownerB);
        first.accept(VALUE, 0, false, false, 0, "");
        second.accept(VALUE, 0, false, false, 0, "");
        assertEquals(2, history.size());
        assertEquals(2, aliases(history).size());
        first.detach(ownerA);
        assertEquals(1, history.size());
        assertEquals(1, aliases(history).size());
        assertTrue(second.sharesWith(entry(history, b)));
    }

    @Test public void fallbackAliasesAreWeakAndCollectedModelsReleaseTheirAliasIndex() throws Exception {
        TranslationHistory history = new TranslationHistory(2);
        Message local = new Message(1, 0);
        success(history, local);
        Reference<?> reference = (Reference<?>) aliases(history).keySet().iterator().next();
        assertSame(local, reference.get());
        reference.clear(); reference.enqueue();
        success(history, new Message(1, 99));
        assertTrue(aliases(history).isEmpty());
        assertEquals(2, history.size());
    }

    @Test public void clearedTransientHandleKeepsTheReboundFallbackIdentityBeforeQueueDelivery() throws Exception {
        TranslationHistory history = new TranslationHistory(10);
        Message local = new Message(1, 0);
        TranslationHistory.Entry first = entry(history, local);
        Field field = TranslationHistory.class.getDeclaredField("transientEntries");
        field.setAccessible(true);
        Map<?, ?> transientEntries = (Map<?, ?>) field.get(history);
        Reference<?> reference = (Reference<?>) transientEntries.values().iterator().next();
        reference.clear(); // A weak reference may be cleared before it is enqueued.
        TranslationHistory.Entry rebound = entry(history, local);
        assertFalse(first.sharesWith(rebound));
        assertTrue(rebound.sharesWith(entry(history, local)));
        assertEquals(1, aliases(history).size());
        Object owner = new Object(); rebound.attach(owner);
        rebound.accept(VALUE, 0, false, false, 0, "");
        rebound.detach(owner);
        history.clear();
        assertTrue(aliases(history).isEmpty());
    }

    @Test public void fiftyThousandSmallSuccessesFitOneSharedResultAndClearCompletely() {
        TranslationHistory history = new TranslationHistory(50_000);
        for (int id = 1; id <= 50_000; id++) {
            TranslationHistory.Entry entry = entry(history, new Message(1, id));
            entry.accept(VALUE, 0, false, false, 0, "");
        }
        assertEquals(50_000, history.size());
        assertEquals(textCost(SOURCE, VALUE), history.textBytes());
        history.clear();
        assertEquals(0, history.size());
        assertEquals(0, history.textBytes());
    }

    private static TranslationHistory.Entry success(TranslationHistory history, Object model) {
        return success(history, model, SOURCE, VALUE);
    }

    private static TranslationHistory.Entry success(TranslationHistory history, Object model, String source, String value) {
        TranslationHistory.Entry entry = history.entry(model, 0, "config", source);
        Object owner = new Object(); entry.attach(owner);
        entry.accept(value, 0, false, false, 0, "");
        entry.detach(owner);
        return entry;
    }

    private static TranslationHistory.Entry entry(TranslationHistory history, Object model) {
        return history.entry(model, 0, "config", SOURCE);
    }

    private static long textCost(String source, String value) { return 2L * (source.length() + value.length()); }

    private static Map<?, ?> aliases(TranslationHistory history) throws Exception {
        Field field = TranslationHistory.class.getDeclaredField("aliases");
        field.setAccessible(true);
        return (Map<?, ?>) field.get(history);
    }

    private static class Base { public long roomId, messageId; }
    private static class Message {
        public final Base baseMessage = new Base();
        Message(long room, long id) { baseMessage.roomId = room; baseMessage.messageId = id; }
        @Override public boolean equals(Object ignored) { return true; }
        @Override public int hashCode() { return 1; }
    }
}
