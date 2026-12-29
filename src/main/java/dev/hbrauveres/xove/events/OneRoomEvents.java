package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.stream.OutsideView;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.util.function.Consumer;
import org.springframework.scheduling.TaskScheduler;

/**
 * {@link RoomEvents} for one of the rooms people create (workspace spec 0448). The same comparison, told
 * only to those inside; and to the room's other members, just how many people are in, whether someone is
 * live, and that how it looks from outside is another ({@link OutsideView}). Someone without a seat has no
 * stream, and is said to {@code seatLost} to be taken out of the video.
 */
public class OneRoomEvents extends RoomEvents {

    private final String room;
    private final RoomSeats seats;
    private final Streams streams;
    private final EventPublisher publisher;
    private final Consumer<String> seatLost;
    private final PeopleDirectory people;
    /** How it looked from outside when its members were last told, and how many times it has changed. */
    private OutsideView outside;
    private long version;

    public OneRoomEvents(String room, RoomSeats seats, Streams streams, Watching watching, PeopleDirectory people,
                         EventPublisher publisher, TaskScheduler scheduler, Consumer<String> seatLost) {
        super(seats, streams, watching, people, publisher, scheduler);
        this.room = room;
        this.seats = seats;
        this.streams = streams;
        this.publisher = publisher;
        this.seatLost = seatLost;
        this.people = people;
        this.outside = look();
    }

    @Override
    void beforeReading() {
        streams.endOf(person -> !seats.isSeated(person));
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
