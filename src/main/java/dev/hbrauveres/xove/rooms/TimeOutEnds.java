package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.inside.LiveRooms;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A time-out that ends by itself: LiveKit is told then that its person may send again, its row goes,
 * and they and who looks after the room are told. Each is waited for on its own, and all of them again when the API starts. How things are is read only then, so one
 * that was replaced or ended meanwhile does no harm.
 */
@Component
class TimeOutEnds {

    private final RoomTimeOutRepository timeOuts;
    private final RoomService rooms;
    private final Sanctions sanctions;
    private final LiveRooms live;
    private final TransactionTemplate saving;
    private final Ends ends;

    TimeOutEnds(RoomTimeOutRepository timeOuts, RoomService rooms, Sanctions sanctions, LiveRooms live,
                @Qualifier("eventsScheduler") TaskScheduler scheduler, TransactionTemplate saving, Clock clock) {
        this.timeOuts = timeOuts;
        this.rooms = rooms;
        this.sanctions = sanctions;
        this.live = live;
        this.saving = saving;
        this.ends = new Ends(scheduler, clock);
    }

    /** Those made before the API stopped; one that ran out meanwhile ends at once. */
    @EventListener(ApplicationReadyEvent.class)
    void afterARestart() {
        timeOuts.ends().forEach(one -> at(one.room(), one.person(), one.until()));
    }

    /** Looks at this person's time-out in this room then. */
    void at(String room, String person, Instant until) {
        ends.at("the time-out of " + person + " in " + room, until, () -> over(room, person));
    }

    private void over(String room, String person) {
        TimeOut lasts = saving.execute(status -> forgetUnlessItLasts(room, person));
        if (lasts == null) {
            live.permit(room, person);
        } else {
            at(room, person, lasts.until());
        }
    }

    /** The one that lasts still: a longer one in its place, or a clock that was put back. */
    private TimeOut forgetUnlessItLasts(String room, String person) {
        return rooms.hold(room).map(held -> {
            TimeOut lasts = sanctions.timeOut(room, person).orElse(null);
            if (lasts == null && timeOuts.forget(held.getId(), person) > 0) {
                rooms.tellTimeOutOver(held, person);
            }
            return lasts;
        }).orElse(null);
    }
}
