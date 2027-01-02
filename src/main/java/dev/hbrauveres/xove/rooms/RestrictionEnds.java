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
 * A restriction that ends by itself, as {@link TimeOutEnds}: its row goes, the room's members are told, and who is
 * inside may send again what the room allows. Nothing starts by it.
 */
@Component
class RestrictionEnds {

    private final RoomRestrictionRepository restrictions;
    private final Restrictions now;
    private final RoomService rooms;
    private final LiveRooms live;
    private final TransactionTemplate saving;
    private final Ends ends;

    RestrictionEnds(RoomRestrictionRepository restrictions, Restrictions now, RoomService rooms, LiveRooms live,
                    @Qualifier("eventsScheduler") TaskScheduler scheduler, TransactionTemplate saving, Clock clock) {
        this.restrictions = restrictions;
        this.now = now;
        this.rooms = rooms;
        this.live = live;
        this.saving = saving;
        this.ends = new Ends(scheduler, clock);
    }

    /**
     * Those made before the API stopped; one that ran out meanwhile ends at once. The video of a closed room is
     * closed again: the API may have stopped before LiveKit heard it.
     */
    @EventListener(ApplicationReadyEvent.class)
    void afterARestart() {
        restrictions.kept().forEach(one -> {
            if (one.until() != null) {
                at(one.room(), one.until());
            }
            if (one.kind() == Restriction.Kind.CLOSED) {
                live.closeVideoWhileClosed(one.room());
            }
        });
    }

    /** Looks at this room's restriction then. */
    void at(String room, Instant until) {
        ends.at("the restriction of " + room, until, () -> over(room));
    }

    private void over(String room) {
        Restriction lasts = saving.execute(status -> forgetUnlessItLasts(room));
        if (lasts == null) {
            live.restricted(room, null);
        } else if (lasts.until() != null) {
            at(room, lasts.until());
        }
    }

    /** The one that lasts still: another in its place, or a clock that was put back. */
    private Restriction forgetUnlessItLasts(String room) {
        return rooms.hold(room).map(held -> {
            Restriction lasts = now.of(room).orElse(null);
            if (lasts == null && restrictions.forget(held.getId()) > 0) {
                rooms.tellRestricted(held);
            }
            return lasts;
        }).orElse(null);
    }
}
