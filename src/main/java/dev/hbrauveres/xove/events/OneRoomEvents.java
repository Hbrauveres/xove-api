package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.stream.OutsideView;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.scheduling.TaskScheduler;

/**
 * {@link RoomEvents} for one of the rooms people create (workspace spec 0448). The same comparison, told
 * only to those inside; and to the room's other members, just how many people are in, whether someone is
 * live, and that how it looks from outside is another ({@link OutsideView}). Someone without a seat has no
 * stream, and is said to {@code seatLost} to be taken out of the video.
 *
 * <p>Where someone stands comes with when they last moved ({@code moves}). Both are read with {@code lock}
 * held, the one going in and out holds: an app must never take an older place for a newer one.
 */
public class OneRoomEvents extends RoomEvents {

    private final String room;
    private final RoomSeats seats;
    private final Streams streams;
    private final Watching watching;
    private final EventPublisher publisher;
    private final Object lock;
    private final Supplier<Map<String, LastMove>> moves;
    private final Consumer<String> seatLost;
    private final PeopleDirectory people;
    /** How it looked from outside when its members were last told, and how many times it has changed. */
    private OutsideView outside;
    private long version;

    public OneRoomEvents(String room, RoomSeats seats, Streams streams, Watching watching, PeopleDirectory people,
                         EventPublisher publisher, TaskScheduler scheduler, Object lock,
                         Supplier<Map<String, LastMove>> moves, Consumer<String> seatLost) {
        super(seats, streams, watching, people, publisher, scheduler);
        this.room = room;
        this.seats = seats;
        this.streams = streams;
        this.watching = watching;
        this.publisher = publisher;
        this.lock = lock;
        this.moves = moves;
        this.seatLost = seatLost;
        this.people = people;
        this.outside = look();
    }

    @Override
    void beforeReading() {
        streams.endOf(person -> !seats.isSeated(person));
    }

    @Override
    RoomState read() {
        synchronized (lock) {
            return RoomState.read(seats, streams, watching, people, moves.get());
        }
    }

    @Override
    void tell(RoomState before, RoomState now) {
        before.here().keySet().stream().filter(person -> !now.here().containsKey(person)).forEach(seatLost);
        before.changesTo(now).forEach(event -> publisher.publishNow(new XoveEvent.InRoom(room, event)));
        OutsideView seen = look();
        if (!seen.equals(outside)) {
            outside = seen;
            version++;
            publisher.publishNow(new XoveEvent.RoomNow(room, seen.people().size(), !seen.streams().isEmpty(), version));
        }
    }

    private OutsideView look() {
        return OutsideView.of(seats, streams, people);
    }
}
