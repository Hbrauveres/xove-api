package dev.hbrauveres.xove.stream;

/** Told what goes on in a room people created each time anything of it may have changed. */
public interface WhatGoesOn {

    /** Called while the room tells what changed, one at a time for each room: it must not wait for anything. */
    void in(String room, RoomMoment now);

    /** Whether this person may speak there now, told as LiveKit is. It must not wait for anything either. */
    default void maySpeak(String room, String person, boolean may) {
    }
}
