package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.config.MinuteLimit;
import dev.hbrauveres.xove.config.VisitorAddress;
import dev.hbrauveres.xove.user.User;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Slows down whoever tries codes to find a room (workspace spec 0449): 10 that don't exist in a minute,
 * for each person and each address. Codes that exist don't count.
 */
@Component
public class CodeTries {

    static final int WRONG = 10;

    private final MinuteLimit limit;
    private final Clock clock;

    CodeTries(Clock clock) {
        this.limit = new MinuteLimit(WRONG, clock);
        this.clock = clock;
    }

    /** Does what the code is for, unless this person or this address tried too many. */
    public <T> T trying(User me, HttpServletRequest request, Supplier<T> work) {
        List<String> keys = List.of("person " + me.getCode(), "address " + VisitorAddress.of(request));
        keys.forEach(key -> limit.next(key).ifPresent(next -> {
            throw new TooMany(next);
        }));
        try {
            return work.get();
        } catch (UnknownCode wrong) {
            keys.forEach(limit::take);
            throw wrong;
        }
    }

    /** For tests, which share one context. */
    void reset() {
        limit.reset();
    }

    private class TooMany extends ResponseStatusException {

        private final long seconds;

        TooMany(Instant next) {
            super(HttpStatus.TOO_MANY_REQUESTS, "Too many tries. Try again in a moment.");
            this.seconds = Math.max(1, Duration.between(clock.instant(), next).toSeconds());
        }

        @Override
        public HttpHeaders getHeaders() {
            var headers = new HttpHeaders();
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
            return headers;
        }
    }
}
