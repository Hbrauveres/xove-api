package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.rooms.TimeOut;

/** They're timed out in this room: nothing was written or shared. Its message, which may be logged, has no reason. */
public class TimedOutException extends RuntimeException {

    private final transient TimeOut timeOut;

    TimedOutException(TimeOut timeOut) {
        super("You're timed out in this room.");
        this.timeOut = timeOut;
    }

    public TimeOut timeOut() {
        return timeOut;
    }
}
