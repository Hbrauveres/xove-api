package dev.hbrauveres.xove.stream;

import dev.hbrauveres.xove.room.Occupancy;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * A room as its members see it without being in it (workspace spec 0457, ADR-0166): how full it is, who is
 * there, the first to arrive first, and what each one shares, the oldest first. Of a stream, only its cover.
 */
public record OutsideView(int total, int taken, int waiting, List<Present> people, List<Live> streams) {

    /** Someone who is in the room, since then. */
    public record Present(String code, String name, String picture, Instant since) {
    }

    /** Someone's screen or camera; no {@code cover} until their app gives one. {@code preview}: Home may show a picture of it. */
    public record Live(String kind, String code, String name, String picture, Instant since, Cover cover,
                       boolean preview) {
    }

    /** A room of this many seats that nobody went into. */
    public static OutsideView empty(int seats) {
        return new OutsideView(seats, 0, 0, List.of(), List.of());
    }

    static OutsideView of(InsideRoom room, PeopleDirectory people) {
        return of(room.seats(), room.streams(), people);
    }

    public static OutsideView of(RoomSeats seats, Streams streams, PeopleDirectory people) {
        Occupancy occupancy = seats.occupancy();
        List<Present> here = seats.arrivals().entrySet().stream()
                .sorted(Map.Entry.<String, Instant>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(e -> new Present(e.getKey(), people.nameOf(e.getKey()), people.pictureOf(e.getKey()), e.getValue()))
                .toList();
        List<Live> live = streams.all().stream()
                .sorted(Comparator.comparing(Stream::since).thenComparing(Stream::code).thenComparing(Stream::kind))
                .map(s -> new Live(s.kind().id(), s.code(), people.nameOf(s.code()), people.pictureOf(s.code()),
                        s.since(), s.cover(), s.preview()))
                .toList();
        return new OutsideView(occupancy.total(), occupancy.taken(), occupancy.waiting(), here, live);
    }
}
