package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;

import static org.junit.Assert.*;

public class LiveTranslationRoomHistoryTest {
    @Test public void temporaryOwnershipLossKeepsLastRoomUntilFormalFinish() {
        LiveTranslationRoomHistory rooms = new LiveTranslationRoomHistory();
        assertEquals(0, rooms.lastRoomId());
        assertFalse(rooms.selectRoom(11, true));
        rooms.clearActiveRoom();
        assertEquals(0, rooms.roomId());
        assertEquals(11, rooms.lastRoomId());
        assertFalse(rooms.selectRoom(11, true));
        assertEquals(11, rooms.lastRoomId());
        rooms.finishRoom();
        assertEquals(0, rooms.roomId());
        assertEquals(0, rooms.lastRoomId());
        assertFalse("a finished room is not an outstanding room switch", rooms.selectRoom(12, true));
        assertEquals(12, rooms.roomId());
        assertEquals(12, rooms.lastRoomId());
    }

    @Test public void temporaryOwnershipLossAndSameRoomReconstructionKeepConsumedHistory() {
        LiveTranslationRoomHistory rooms = new LiveTranslationRoomHistory();
        TranslationHistory registry = new TranslationHistory(10);
        assertFalse(rooms.selectRoom(11, true));
        TranslationHistory.Entry original = consume(registry, rooms.roomId());

        // A room without a confirmed ID must not inherit the previous room's binding gate.
        assertFalse(rooms.selectRoom(0, true));
        assertEquals(0, rooms.roomId());
        assertFalse(rooms.selectRoom(-1, true));
        assertEquals(0, rooms.roomId());
        assertFalse(rooms.selectRoom(11, true));
        TranslationHistory.Entry rebound = entry(registry, rooms.roomId());
        assertTrue(original.sharesWith(rebound));
        assertTrue(rebound.consumed());
        rebound.accept("translated", 2000, true, true, 1000, "");
        assertEquals("translated", rebound.display(2000));
    }

    @Test public void gapInRoomOwnershipBlocksBindingButDoesNotMaskTheNextSwitch() {
        for (boolean clearOnExit : new boolean[]{true, false}) {
            LiveTranslationRoomHistory rooms = new LiveTranslationRoomHistory();
            assertFalse(rooms.selectRoom(11, clearOnExit));
            assertFalse(rooms.selectRoom(0, clearOnExit));
            assertEquals("no room may receive prebound comments", 0, rooms.roomId());
            assertEquals(clearOnExit, rooms.selectRoom(12, clearOnExit));
            assertEquals(12, rooms.roomId());
        }
    }

    @Test public void confirmedRoomSwitchClearsOnlyInRoomExitMode() {
        LiveTranslationRoomHistory rooms = new LiveTranslationRoomHistory();
        TranslationHistory registry = new TranslationHistory(10);
        rooms.selectRoom(11, true);
        TranslationHistory.Entry original = consume(registry, 11);
        if (rooms.selectRoom(12, true)) registry.clear();
        assertFalse(original.valid());
        assertEquals(12, rooms.roomId());
        assertTrue(rooms.selectRoom(11, true));
        assertFalse(entry(registry, 11).consumed());

        rooms = new LiveTranslationRoomHistory();
        registry = new TranslationHistory(10);
        rooms.selectRoom(11, false);
        original = consume(registry, 11);
        assertFalse(rooms.selectRoom(12, false));
        consume(registry, 12);
        assertFalse(rooms.selectRoom(11, false));
        assertTrue(original.sharesWith(entry(registry, 11)));
        assertTrue(entry(registry, 11).consumed());
        assertEquals(2, registry.size());
    }

    @Test public void modeChangesAffectTheNextConfirmedExit() {
        LiveTranslationRoomHistory rooms = new LiveTranslationRoomHistory();
        rooms.selectRoom(11, true);
        assertFalse(rooms.selectRoom(11, false));
        assertFalse(rooms.selectRoom(12, false));
        assertFalse(rooms.selectRoom(12, true));
        assertTrue(rooms.selectRoom(13, true));
    }

    @Test public void onlyFinishingActivityWithoutConfigurationRecreationIsAConfirmedExit() {
        assertFalse(LiveTranslationRoomHistory.clearOnActivityDestruction(false, false, true));
        assertFalse(LiveTranslationRoomHistory.clearOnActivityDestruction(false, true, true));
        assertFalse(LiveTranslationRoomHistory.clearOnActivityDestruction(true, true, true));
        assertTrue(LiveTranslationRoomHistory.clearOnActivityDestruction(true, false, true));
        assertFalse(LiveTranslationRoomHistory.clearOnActivityDestruction(true, false, false));
    }

    private static TranslationHistory.Entry consume(TranslationHistory registry, long room) {
        Object owner = new Object();
        TranslationHistory.Entry value = entry(registry, room);
        value.attach(owner);
        value.accept("translated", 0, true, true, 1000, "");
        value.detach(owner);
        assertTrue(value.consumed());
        return value;
    }

    private static TranslationHistory.Entry entry(TranslationHistory registry, long room) {
        return registry.entry(new Message(room), room, "configuration", "original");
    }

    private static final class Message {
        final BaseMessage baseMessage;
        Message(long room) { baseMessage = new BaseMessage(room); }
    }

    private static final class BaseMessage {
        final long roomId;
        final long messageId = 7;
        BaseMessage(long room) { roomId = room; }
    }
}
