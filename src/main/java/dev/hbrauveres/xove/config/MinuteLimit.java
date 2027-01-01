package dev.hbrauveres.xove.config;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * At most so many a minute, or another while, for each key (a person, an address), counted in this API's
 * memory (ADR-0121): each key keeps the times of its last minute, and nobody's list outlives it.
 */
public class MinuteLimit {

    private final int most;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Instant>> times = new HashMap<>();

    public MinuteLimit(int most, Clock clock) {
        this(most, Duration.ofMinutes(1), clock);
    }

    public MinuteLimit(int most, Duration window, Clock clock) {
        this.most = most;
        this.window = window;
        this.clock = clock;
    }

    /** Counts one more; empty when allowed, else when the next one is. */
    public synchronized Optional<Instant> take(String key) {
        Optional<Instant> next = next(key);
        if (next.isEmpty()) {
            times.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(clock.instant());
        }
        return next;
    }

    /** The last one didn't count after all. */
    public synchronized void giveBack(String key) {
        Deque<Instant> mine = times.get(key);
        if (mine != null) {
            mine.pollLast();
        }
    }

    /** Counts nothing; empty when one more is allowed, else when it is. */
    public synchronized Optional<Instant> next(String key) {
        Instant start = clock.instant().minus(window);
        times.values().removeIf(each -> {
            while (!each.isEmpty() && !each.peekFirst().isAfter(start)) {
                each.pollFirst();
            }
            return each.isEmpty();
        });
        Deque<Instant> mine = times.get(key);
        return mine == null || mine.size() < most ? Optional.empty() : Optional.of(mine.peekFirst().plus(window));
    }

    /** For tests, which share one context. */
    public synchronized void reset() {
        times.clear();
    }
}
