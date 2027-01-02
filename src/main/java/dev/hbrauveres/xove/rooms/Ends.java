package dev.hbrauveres.xove.rooms;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.TaskScheduler;

/**
 * Waits for what ends by itself, each on its own. Of two waits for the same thing the sooner stays: two made at
 * once may come here in the other order, and looking too soon only means waiting again. What failed, as with the
 * database away, is done again in a minute.
 */
final class Ends {

    private static final Logger log = LoggerFactory.getLogger(Ends.class);
    private static final Duration AGAIN = Duration.ofMinutes(1);

    /** When it's looked at, and what does it. */
    private record Waiting(Instant at, ScheduledFuture<?> look) {
    }

    private final TaskScheduler scheduler;
    private final Clock clock;
    private final Map<String, Waiting> waiting = new HashMap<>();

    Ends(TaskScheduler scheduler, Clock clock) {
        this.scheduler = scheduler;
        this.clock = clock;
    }

    /** @param look how things are is read only then, and it may find that it isn't over yet, and wait again */
    void at(String what, Instant end, Runnable look) {
        in(Duration.between(clock.instant(), end), what, look);
    }

    private synchronized void in(Duration left, String what, Runnable look) {
        Instant at = clock.instant().plus(left);
        Waiting before = waiting.get(what);
        if (before != null && at.isAfter(before.at())) {
            return;
        }
        if (before != null) {
            before.look().cancel(false);
        }
        waiting.put(what, new Waiting(at, scheduler.schedule(() -> over(what, look), Instant.now().plus(left))));
    }

    private void over(String what, Runnable look) {
        synchronized (this) {
            waiting.remove(what);
        }
        try {
            look.run();
        } catch (RuntimeException e) {
            log.warn("the end of {} couldn't be done; trying again", what, e);
            in(AGAIN, what, look);
        }
    }
}
