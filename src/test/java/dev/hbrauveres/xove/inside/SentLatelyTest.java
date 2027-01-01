package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.user.Codes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** How fast someone writes to a chat, and the same request made twice. */
class SentLatelyTest {

    static final Instant START = Instant.parse("2027-01-02T20:00:00Z");

    final MutableClock clock = new MutableClock(START);
    final SentLately sent = new SentLately(clock, new Codes());

    @Test
    void theSixthIn5SecondsWaitsForTheFirstToBe5SecondsOld() {
        send("ANA");
        clock.advance(Duration.ofMillis(1500));
        for (int i = 0; i < 4; i++) {
            send("ANA");
        }

        var tooFast = catchThrowableOfType(TooFastException.class, () -> send("ANA"));
        assertThat(tooFast.retryAt()).isEqualTo(START.plusSeconds(5));
        assertThat(tooFast.seconds()).as("3.5 s, and never too few").isEqualTo(4);
        assertThat(send("BIA").again()).as("someone else").isFalse();

        clock.advance(Duration.ofMillis(3500));
        send("ANA");
        assertThatThrownBy(() -> send("ANA")).isInstanceOf(TooFastException.class);
    }

    @Test
    void theSameRequestAgainIsTheSameMessageAndCountsOnce() {
        var first = sent.take("ANA", "SOFA", "mark-0001");
        for (int i = 0; i < 4; i++) {
            send("ANA");
        }
        clock.advance(Duration.ofSeconds(1));

        assertThat(sent.take("ANA", "SOFA", "mark-0001"))
                .isEqualTo(new SentLately.Turn(first.message(), START, true));
        assertThat(sent.take("BIA", "SOFA", "mark-0001").again()).as("another person's").isFalse();

        clock.advance(SentLately.KEPT);
        assertThat(sent.take("ANA", "SOFA", "mark-0001").again()).as("forgotten after a minute").isFalse();
    }

    @Test
    void ofTheSameRequestTwiceAtOnceOnlyOneIsNew() throws Exception {
        int many = 8;
        var together = new CyclicBarrier(many);
        try (var threads = Executors.newFixedThreadPool(many)) {
            List<Future<SentLately.Turn>> turns = new ArrayList<>();
            for (int i = 0; i < many; i++) {
                turns.add(threads.submit(() -> {
                    together.await();
                    return sent.take("ANA", "SOFA", "mark-0001");
                }));
            }
            int fresh = 0;
            for (Future<SentLately.Turn> turn : turns) {
                fresh += turn.get().again() ? 0 : 1;
            }
            assertThat(fresh).isEqualTo(1);
        }
    }

    private SentLately.Turn send(String person) {
        return sent.take(person, "SOFA", null);
    }
}
