package dev.hbrauveres.xove.stream;

import java.time.Instant;

/** Told when someone stops being live in a room people created: nothing of theirs is on there any more. */
@FunctionalInterface
public interface WasLive {

    /**
     * Called while the room tells what changed: it must not wait for anything.
     *
     * @param room  the room's code
     * @param since when the first of what they had on started
     */
    void in(String room, String person, Instant since);
}
