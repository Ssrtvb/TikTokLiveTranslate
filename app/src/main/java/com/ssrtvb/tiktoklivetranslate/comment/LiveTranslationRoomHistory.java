package com.ssrtvb.tiktoklivetranslate.comment;

/** Tracks confirmed room identity independently from temporary Activity/Fragment ownership. */
public final class LiveTranslationRoomHistory {
    private long activeRoomId;
    private long lastConfirmedRoomId;

    long roomId() { return activeRoomId; }
    long lastRoomId() { return lastConfirmedRoomId; }

    void clearActiveRoom() { activeRoomId = 0; }
    void finishRoom() { activeRoomId = lastConfirmedRoomId = 0; }

    /** Unknown IDs and a rebuilt View of the same room cannot count as leaving a room. */
    public boolean selectRoom(long next, boolean clearOnExit) {
        if (next <= 0) {
            clearActiveRoom();
            return false;
        }
        boolean changed = lastConfirmedRoomId > 0 && lastConfirmedRoomId != next;
        activeRoomId = lastConfirmedRoomId = next;
        return changed && clearOnExit;
    }

    static boolean isConfirmedExit(boolean finishing, boolean changingConfigurations) {
        return finishing && !changingConfigurations;
    }
}
