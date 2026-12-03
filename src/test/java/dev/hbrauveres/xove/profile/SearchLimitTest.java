package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SearchLimitTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-03T20:00:00Z"));
    private final SearchLimit limit = new SearchLimit(clock);

    @Test
    void allows30SearchesAMinuteThenSaysWhen() {
        for (int i = 0; i < 30; i++) {
            assertThat(limit.take("ANA00001")).isEmpty();
            clock.advance(Duration.ofSeconds(1));
        }

        assertThat(limit.take("ANA00001")).contains(Instant.parse("2026-12-03T20:01:00Z"));
    }

    @Test
    void eachPersonHasTheirOwn() {
        for (int i = 0; i < 30; i++) {
            limit.take("ANA00001");
        }

        assertThat(limit.take("BRN00002")).isEmpty();
    }

    @Test
    void aSearchLeavesTheCountAMinuteLater() {
        for (int i = 0; i < 30; i++) {
            limit.take("ANA00001");
        }
        clock.advance(Duration.ofMinutes(1));

        assertThat(limit.take("ANA00001")).isEmpty();
    }
}
