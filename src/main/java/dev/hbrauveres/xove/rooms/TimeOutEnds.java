package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.inside.LiveRooms;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A time-out that ends by itself: LiveKit is told then that its person may send again, its row goes,
 * and who looks after the room is told. Each
 * is waited for on its own, and all of them again when the API starts. How things are is read only then, so one
 * that was replaced or ended meanwhile does no harm.
 */
@Component
class TimeOutEnds {

    private static final Logger log = LoggerFactory.getLogger(TimeOutEnds.class);
    /** When the database couldn't be asked. */
    private static final Duration AGAIN = Duration.ofMinutes(1);

    private final RoomTimeOutRepository timeOuts;
    private final RoomService rooms;
    private final Sanctions sanctions;
    private final LiveRooms live;
    private final TaskScheduler scheduler;
    private final TransactionTemplate saving;
    private final Clock clock;
    /** When it's looked at, and what does it. */
    private record Waiting(Instant at, ScheduledFuture<?> look) {
    }

    /** By room and person. */
    private final Map<String, Waiting> waiting = new HashMap<>();

    TimeOutEnds(RoomTimeOutRepository timeOuts, RoomService rooms, Sanctions sanctions, LiveRooms live,
                @Qualifier("eventsScheduler") TaskScheduler scheduler, TransactionTemplate saving, Clock clock) {
        this.timeOuts = timeOuts;
        this.rooms = rooms;
        this.sanctions = sanctions;
        this.live = live;
        this.scheduler = scheduler;
        this.saving = saving;
        this.clock = clock;
    }

    /** Those made before the API stopped; one that ran out meanwhile ends at once. */
    @EventListener(ApplicationReadyEvent.class)
    void afterARestart() {
        timeOuts.ends().forEach(one -> at(one.room(), one.person(), one.until()));
    }

    /**
     * Looks at this person's time-out in this room then. Of two, the sooner stays: two made at once may come
     * here in the other order, and looking too soon only means waiting again.
     */
    void at(String room, String person, Instant until) {
        in(Duration.between(clock.instant(), until), room, person);
    }

    private synchronized void in(Duration left, String room, String person) {
        Instant at = clock.instant().plus(left);
        Waiting before = waiting.get(room + person);
        if (before != null && at.isAfter(before.at())) {
            return;
        }
        if (before != null) {
            before.look().cancel(false);
        }
        waiting.put(room + person,
                new Waiting(at, scheduler.schedule(() -> over(room, person), Instant.now().plus(left))));
    }

    private void over(String room, String person) {
        synchronized (this) {
            waiting.remove(room + person);
        }
        try {
            TimeOut lasts = saving.execute(status -> forgetUnlessItLasts(room, person));
            if (lasts == null) {
                live.permit(room, person);
            } else {
                at(room, person, lasts.until());
            }
        } catch (RuntimeException e) {
            log.warn("a time-out in {} couldn't be ended; trying again", room, e);
            in(AGAIN, room, person);
        }
    }

    /** The one that lasts still: a longer one in its place, or a clock that was put back. */
    private TimeOut forgetUnlessItLasts(String room, String person) {
        return rooms.hold(room).map(held -> {
            TimeOut lasts = sanctions.timeOut(room, person).orElse(null);
            if (lasts == null && timeOuts.forget(held.getId(), person) > 0) {
                rooms.tellBansChanged(held);
            }
            return lasts;
        }).orElse(null);
    }
}
