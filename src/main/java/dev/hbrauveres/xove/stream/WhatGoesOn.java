package dev.hbrauveres.xove.stream;

/** Told what goes on in a room people created each time anything of it may have changed. */
@FunctionalInterface
public interface WhatGoesOn {

    /** Called while the room tells what changed, one at a time for each room: it must not wait for anything. */
    void in(String room, RoomMoment now);
}
