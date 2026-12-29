package dev.hbrauveres.xove.config;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** What the search's limit ({@code SearchLimitTest}) doesn't use: asking without counting. */
class MinuteLimitTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-27T20:00:00Z"));
    private final MinuteLimit limit = new MinuteLimit(2, clock);

    @Test
    void askingCountsNothing() {
        for (int i = 0; i < 5; i++) {
            assertThat(limit.next("a")).isEmpty();
        }
        limit.take("a");
        assertThat(limit.next("a")).isEmpty();
    }

    @Test
    void oneGivenBackDoesntCount() {
        limit.take("a");
        limit.take("a");
        limit.giveBack("a");
        limit.giveBack("b");

        assertThat(limit.take("a")).isEmpty();
        assertThat(limit.take("a")).isPresent();
    }

    @Test
    void whenFullItSaysWhenAndOpensAgain() {
        limit.take("a");
        clock.advance(Duration.ofSeconds(20));
        limit.take("a");

        assertThat(limit.next("a")).contains(Instant.parse("2026-12-27T20:01:00Z"));
        assertThat(limit.next("b")).isEmpty();
        clock.advance(Duration.ofSeconds(40));
        assertThat(limit.next("a")).isEmpty();
    }
}
