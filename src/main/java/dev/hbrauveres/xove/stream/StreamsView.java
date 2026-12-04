package dev.hbrauveres.xove.stream;

import dev.hbrauveres.xove.room.Occupancy;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * What the frontend gets: every live stream, oldest first, how many places there are
 * (the room's setting, spec 0191) and how many are free,
 * and whether the asking person has a seat in the room (after an API restart, their
 * page enters again). Also how full the room is and who watches which stream (spec 0104),
 * and when each seated person arrived (spec 0158).
 * People are their codes, with the name and picture they have now.
 * LiveKit connection ids stay in the API.
 */
public record StreamsView(List<Item> streams, int free, int places, boolean seated, Seats seats, List<Watcher> watching,
                          List<Here> here) {

    /** One live stream; {@code mine} when it's the asking person's. */
    public record Item(String kind, String code, String name, String picture, Instant since,
                       StreamSettings settings, boolean mine) {
    }

    /** The room's seats: in total, taken (kept ones too), and how many people wait. */
    public record Seats(int total, int taken, int waiting) {
    }

    /** {@code code} has {@code sharerCode}'s {@code kind} on their stage; {@code mine} when it's the asking person. */
    public record Watcher(String code, String sharerCode, String kind, boolean mine) {
    }

    /** {@code code} has had a seat since {@code since}; {@code mine} when it's the asking person. */
    public record Here(String code, String name, String picture, Instant since, boolean mine) {
    }

    static StreamsView of(Streams streams, String viewerCode, boolean seated, Occupancy occupancy,
                          List<Watching.Watch> watches, Map<String, Instant> arrivals,
                          PeopleDirectory people) {
        List<Item> items = streams.all().stream()
                .map(s -> new Item(s.kind().id(), s.code(), people.nameOf(s.code()), people.pictureOf(s.code()), s.since(), s.settings(),
                        s.code().equals(viewerCode)))
                .toList();
        List<Watcher> watching = watches.stream()
                .map(w -> new Watcher(w.code(), w.sharerCode(), w.kind().id(), w.code().equals(viewerCode)))
                .toList();
        List<Here> here = arrivals.entrySet().stream()
                .map(e -> new Here(e.getKey(), people.nameOf(e.getKey()), people.pictureOf(e.getKey()), e.getValue(),
                        e.getKey().equals(viewerCode)))
                .toList();
        return new StreamsView(items, streams.free(), streams.places(), seated,
                new Seats(occupancy.total(), occupancy.taken(), occupancy.waiting()), watching, here);
    }
}
