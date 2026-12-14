package com.ssrtvb.tiktoklivetranslate;

/** Tracks confirmed room identity independently from temporary Activity/Fragment ownership. */
final class LiveTranslationRoomHistory {
    private long roomId;

    long roomId() { return roomId; }

    /** Unknown IDs and a rebuilt View of the same room cannot count as leaving a room. */
    boolean selectRoom(long next, boolean clearOnExit) {
        if (next <= 0) return false;
        boolean changed = roomId > 0 && roomId != next;
        roomId = next;
        return changed && clearOnExit;
    }

    static boolean clearOnActivityDestruction(boolean finishing, boolean changingConfigurations,
            boolean clearOnExit) {
        return finishing && !changingConfigurations && clearOnExit;
    }
}
