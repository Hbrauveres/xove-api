package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Tells the open tabs what changed in the room (workspace spec 0282, ADR-0123). Whatever changes it
 * calls {@link #changed()}: the room is read again and compared with what was last published, and
 * only the differences are published, in order. Then the next deadline (a kept seat, an offer) is
 * scheduled, so it ends on time with no request at all; nothing runs on an interval.
 */
@Component
public class RoomEvents implements RoomPresence {

    private final RoomSeats seats;
    private final Streams streams;
    private final Watching watching;
    private final PeopleDirectory people;
    private final EventPublisher publisher;
    private final TaskScheduler scheduler;

    private RoomState published = RoomState.EMPTY;
    private Instant nextAt;
    private ScheduledFuture<?> next;

    public RoomEvents(RoomSeats seats, Streams streams, Watching watching, PeopleDirectory people,
                      EventPublisher publisher, @Qualifier("eventsScheduler") TaskScheduler scheduler) {
        this.seats = seats;
        this.streams = streams;
        this.watching = watching;
        this.people = people;
        this.publisher = publisher;
        this.scheduler = scheduler;
    }

    /** Something in the room may have changed: publish what did, and schedule the next deadline. */
    public synchronized void changed() {
        beforeReading();
        RoomState now = read();
        RoomState before = published;
        published = now;
        tell(before, now);
        schedule(seats.nextDeadline());
    }

    /** Something to settle before the room is read. */
    void beforeReading() {
    }

    RoomState read() {
        return RoomState.read(seats, streams, watching, people);
    }

    void tell(RoomState before, RoomState now) {
        before.changesTo(now).forEach(publisher::publishNow);
    }

    @Override
    public void connected(String code) {
        seats.connected(code);
        changed();
    }

    @Override
    public void disconnected(String code) {
        seats.disconnected(code);
        changed();
    }

    /** When the next deadline is, for tests; empty when nothing will run out. */
    public synchronized Optional<Instant> scheduledFor() {
        return Optional.ofNullable(nextAt);
    }

    /** Forgets what was published, so the next change describes the whole room. Only for tests. */
    public synchronized void reset() {
        published = RoomState.EMPTY;
    }

    private void schedule(Optional<Instant> at) {
        if (at.isPresent() && at.get().equals(nextAt)) {
            return;
        }
        if (next != null) {
            next.cancel(false);
            next = null;
        }
        nextAt = at.orElse(null);
        if (nextAt != null) {
            next = scheduler.schedule(this::changed, nextAt);
        }
    }
}
