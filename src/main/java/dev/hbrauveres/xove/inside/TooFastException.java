package dev.hbrauveres.xove.inside;

import java.time.Duration;
import java.time.Instant;

/** Too many messages in a few seconds. This one wasn't sent. */
public class TooFastException extends RuntimeException {

    private final Instant retryAt;
    private final Duration wait;

    TooFastException(Instant retryAt, Duration wait) {
        super("Too many messages. Try again in a moment.");
        this.retryAt = retryAt;
        this.wait = wait;
    }

    public Instant retryAt() {
        return retryAt;
    }

    /** Whole seconds, never too few. */
    public long seconds() {
        return Math.max(1, wait.plusSeconds(1).minusNanos(1).toSeconds());
    }
}
