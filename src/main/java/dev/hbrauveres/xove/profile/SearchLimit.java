package dev.hbrauveres.xove.profile;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * At most 30 searches a minute per person, counted in this API's memory (ADR-0121): each person
 * keeps the times of their searches in the last minute, and nobody's list outlives it.
 */
@Component
public class SearchLimit {

    static final int SEARCHES = 30;
    static final Duration WINDOW = Duration.ofMinutes(1);

    private final Clock clock;
    private final Map<String, Deque<Instant>> searches = new HashMap<>();

    public SearchLimit(Clock clock) {
        this.clock = clock;
    }

    /** Counts a search; empty when allowed, else when the next one is. */
    public synchronized Optional<Instant> take(String code) {
        Instant now = clock.instant();
        searches.values().removeIf(times -> {
            while (!times.isEmpty() && !times.peekFirst().isAfter(now.minus(WINDOW))) {
                times.pollFirst();
            }
            return times.isEmpty();
        });
        Deque<Instant> mine = searches.computeIfAbsent(code, c -> new ArrayDeque<>());
        if (mine.size() >= SEARCHES) {
            return Optional.of(mine.peekFirst().plus(WINDOW));
        }
        mine.addLast(now);
        return Optional.empty();
    }

    /** For tests, which share one context. */
    synchronized void reset() {
        searches.clear();
    }
}
