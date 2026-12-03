package dev.hbrauveres.xove.profile;

import java.time.Instant;

/** A 4th rename within 30 minutes; {@code retryAt} is when the oldest leaves the window. */
class NameLimitException extends RuntimeException {

    private final Instant retryAt;

    NameLimitException(Instant retryAt, String message) {
        super(message);
        this.retryAt = retryAt;
    }

    Instant retryAt() {
        return retryAt;
    }
}
