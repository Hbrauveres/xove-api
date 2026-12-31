package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.room.Occupancy;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The room as its events last described it: every stream, how full it is, who watches whom, who's
 * here, and where each person stands. {@link #changesTo} lists the events that turn one into the next,
 * so whatever changed the room (a request, LiveKit, a deadline, a tab closing) is told, and only once.
 * {@code moves}: when each person last went into or out of a room; empty in today's room, which doesn't say it.
 */
record RoomState(Map<String, XoveEvent.StreamUpdated> streams, XoveEvent.SeatsUpdated seats,
                 Map<String, XoveEvent.WatchUpdated> watching, Map<String, XoveEvent.PersonArrived> here,
                 Map<String, XoveEvent.SeatUpdated> standings, Map<String, LastMove> moves) {

    static final RoomState EMPTY = new RoomState(Map.of(), null, Map.of(), Map.of(), Map.of(), Map.of());

    static RoomState read(RoomSeats seats, Streams streams, Watching watching, PeopleDirectory people) {
        return read(seats, streams, watching, people, Map.of());
    }

    static RoomState read(RoomSeats seats, Streams streams, Watching watching, PeopleDirectory people,
                          Map<String, LastMove> moves) {
        Map<String, XoveEvent.SeatUpdated> standings = new LinkedHashMap<>();
        for (Map.Entry<String, SeatStatus> s : seats.standings().entrySet()) {
            standings.put(s.getKey(), XoveEvent.SeatUpdated.of(s.getKey(), s.getValue(), moves.get(s.getKey())));
        }
        Map<String, XoveEvent.StreamUpdated> live = new LinkedHashMap<>();
        streams.all().forEach(s -> live.put(s.code() + ":" + s.kind().id(), new XoveEvent.StreamUpdated(
                s.kind().id(), s.code(), people.nameOf(s.code()), people.pictureOf(s.code()), s.since(), s.settings())));
        Map<String, XoveEvent.WatchUpdated> watches = new LinkedHashMap<>();
        watching.current(seats::isSeated, streams).forEach(w ->
                watches.put(w.code(), new XoveEvent.WatchUpdated(w.code(), w.sharerCode(), w.kind().id())));
        Map<String, XoveEvent.PersonArrived> arrived = new LinkedHashMap<>();
        seats.arrivals().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(a ->
                arrived.put(a.getKey(), new XoveEvent.PersonArrived(a.getKey(), people.nameOf(a.getKey()),
                        people.pictureOf(a.getKey()), a.getValue())));
        Occupancy occupancy = seats.occupancy();
        return new RoomState(live, new XoveEvent.SeatsUpdated(occupancy.total(), occupancy.taken(), occupancy.waiting()),
                watches, arrived, standings, moves);
    }

    /** The events that turn this room into {@code next}, ends before starts, and each person's seat last. */
    List<XoveEvent> changesTo(RoomState next) {
        List<XoveEvent> events = new ArrayList<>();
        streams.forEach((key, s) -> {
            if (!next.streams.containsKey(key)) {
                events.add(new XoveEvent.StreamEnded(s.code(), s.kind()));
            }
        });
        next.streams.forEach((key, s) -> {
            if (!s.equals(streams.get(key))) {
                events.add(s);
            }
        });
        if (!next.seats.equals(seats)) {
            events.add(next.seats);
        }
        here.keySet().stream().filter(code -> !next.here.containsKey(code))
                .forEach(code -> events.add(new XoveEvent.PersonLeft(code)));
        next.here.forEach((code, p) -> {
            if (!p.equals(here.get(code))) {
                events.add(p);
            }
        });
        watching.keySet().stream().filter(code -> !next.watching.containsKey(code))
                .forEach(code -> events.add(new XoveEvent.WatchCleared(code)));
        next.watching.forEach((code, w) -> {
            if (!w.equals(watching.get(code))) {
                events.add(w);
            }
        });
        standings.keySet().stream().filter(code -> !next.standings.containsKey(code))
                .forEach(code -> events.add(XoveEvent.SeatUpdated.of(code, null, next.moves.get(code))));
        next.standings.forEach((code, s) -> {
            if (!same(s, standings.get(code))) {
                events.add(s);
            }
        });
        return events;
    }

    /** An offer's seconds go down by themselves: the same offer, place or seat, chosen once, is no change. */
    private static boolean same(XoveEvent.SeatUpdated a, XoveEvent.SeatUpdated b) {
        return b != null && a.status().equals(b.status()) && Objects.equals(a.place(), b.place())
                && Objects.equals(a.until(), b.until()) && Objects.equals(a.moved(), b.moved());
    }
}
