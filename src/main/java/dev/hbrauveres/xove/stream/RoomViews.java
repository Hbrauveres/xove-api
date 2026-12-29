package dev.hbrauveres.xove.stream;

import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The room as one person sees it: the streams, the seats, who watches what and, for someone with a
 * seat, who's here (spec 0158). The same for a stream action's answer and a tab's snapshot (workspace
 * spec 0282).
 */
@Component
public class RoomViews {

    private final Streams streams;
    private final RoomSeats seats;
    private final Watching watching;
    private final PeopleDirectory people;

    public RoomViews(Streams streams, RoomSeats seats, Watching watching, PeopleDirectory people) {
        this.streams = streams;
        this.seats = seats;
        this.watching = watching;
        this.people = people;
    }

    /** Today's room. */
    public StreamsView of(String viewerCode) {
        return of(streams, seats, watching, viewerCode);
    }

    public StreamsView of(InsideRoom room, String viewerCode) {
        return of(room.streams(), room.seats(), room.watching(), viewerCode);
    }

    /** A room as its members see it without being in it (workspace spec 0457). */
    public OutsideView outside(InsideRoom room) {
        return OutsideView.of(room, people);
    }

    private StreamsView of(Streams streams, RoomSeats seats, Watching watching, String viewerCode) {
        boolean seated = seats.isSeated(viewerCode);
        return StreamsView.of(streams, viewerCode, seated, seats.occupancy(),
                watching.current(seats::isSeated, streams), seated ? seats.arrivals() : Map.of(), people);
    }
}
