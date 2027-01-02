package dev.hbrauveres.xove.rooms;

import java.time.Instant;

/** A time-out that lasts, as its person is told of it. {@code reason}: in a moderator's words, or null. */
public record TimeOut(Instant until, String reason) {

    /** Null for none, and for one that's over by then. */
    static TimeOut lasting(Instant until, String reason, Instant now) {
        return until != null && until.isAfter(now) ? new TimeOut(until, reason) : null;
    }
}
