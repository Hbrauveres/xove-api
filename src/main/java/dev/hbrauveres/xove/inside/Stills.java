package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.config.MinuteLimit;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.Program;
import dev.hbrauveres.xove.events.RoomPresence;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.profile.StillPicture;
import dev.hbrauveres.xove.rooms.RoomService;
import dev.hbrauveres.xove.stream.InsideRoom;
import dev.hbrauveres.xove.stream.NotYourStreamException;
import dev.hbrauveres.xove.stream.Still;
import dev.hbrauveres.xove.stream.Stream;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.user.User;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * The small pictures of live streams that a room's members see on Home (workspace #456). Nobody sends one
 * unless someone looks: asking for a stream's still is looking at it for {@link #LOOKING} more, and its person's
 * app is told to send for as long. So it stops by itself when Home closes, an app crashes or an event is lost.
 *
 * <p>Whoever shares may turn it off for a stream ({@link #preview}): then nobody looks at it, and none is taken.
 *
 * <p>The newest is kept with its stream ({@link Still}), in memory, and is gone with it.
 */
@Service
class Stills implements RoomPresence {

    static final Duration LOOKING = Duration.ofSeconds(30);
    /** However many look, the sharer's app is told once in this long. */
    static final Duration TOLD = Duration.ofSeconds(10);
    /** Each kind of stream, for each person: an app sends 4 to 6. */
    static final int MOST_A_MINUTE = 10;

    /** Nobody who may see that stream looks at it now, or its person turned that off: nothing is taken. */
    static final class Unwanted extends RuntimeException {
        Unwanted() {
            super("Nobody is looking at that stream.");
        }
    }

    /** This one wasn't taken. */
    static final class TooMany extends RuntimeException {
        final Instant retryAt;

        TooMany(Instant retryAt) {
            super("Too many pictures of that stream. Try again in a moment.");
            this.retryAt = retryAt;
        }
    }

    private record Place(String room, String sharer, StreamKind kind) {
    }

    /** Who looks at a stream, each until when; and when its person's app was last told. */
    private static final class Look {
        final Map<String, Instant> people = new HashMap<>();
        Instant told;
    }

    private final InsideService inside;
    private final LiveRooms live;
    private final RoomService rooms;
    private final EventPublisher publisher;
    private final Clock clock;
    private final MinuteLimit sent;
    private final Map<Place, Look> looks = new HashMap<>();

    Stills(InsideService inside, LiveRooms live, RoomService rooms, EventPublisher publisher, Clock clock,
           @Qualifier("eventsScheduler") TaskScheduler scheduler) {
        this.inside = inside;
        this.live = live;
        this.rooms = rooms;
        this.publisher = publisher;
        this.clock = clock;
        this.sent = new MinuteLimit(MOST_A_MINUTE, clock);
        scheduler.scheduleWithFixedDelay(this::forget, TOLD);
    }

    /** The newest of a live stream in a room of mine, if one came lately; and its person's app goes on sending. */
    Optional<Still> look(User me, String code, StreamKind kind, String sharer) {
        String room = rooms.mustBeIn(me, code);
        Stream stream = streamOf(room, sharer, kind)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That isn't live."));
        if (!stream.preview()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        if (looking(new Place(room, sharer, kind), me.getCode(), now)) {
            publisher.publishNow(new XoveEvent.StillWanted(sharer, room, kind.id(), LOOKING.toSeconds()));
        }
        return Optional.ofNullable(stream.still()).filter(still -> still.at().plus(LOOKING).isAfter(now));
    }

    /** @return whether the sharer's app is to be told */
    private synchronized boolean looking(Place place, String person, Instant now) {
        forgetWhoStopped(now);
        Look look = looks.computeIfAbsent(place, p -> new Look());
        look.people.put(person, now.plus(LOOKING));
        if (look.told != null && look.told.plus(TOLD).isAfter(now)) {
            return false;
        }
        look.told = now;
        return true;
    }

    /** Nobody asks for one any more and nobody said so, as when an app crashes: what they saw isn't kept. */
    synchronized void forget() {
        forgetWhoStopped(clock.instant());
    }

    private void forgetWhoStopped(Instant now) {
        looks.entrySet().removeIf(look -> {
            look.getValue().people.values().removeIf(until -> !until.isAfter(now));
            if (look.getValue().people.isEmpty()) {
                drop(look.getKey());
                return true;
            }
            return false;
        });
    }

    private void drop(Place place) {
        live.find(place.room()).ifPresent(room -> room.streams().noStill(place.sharer(), place.kind()));
    }

    /** A new one of my own live stream, in place of the last. {@code picture} is read only if someone looks. */
    void send(User me, String code, StreamKind kind, InputStream picture) throws IOException {
        String room = inside.seatedIn(me, code);
        Stream stream = streamOf(room, me.getCode(), kind).orElseThrow(NotYourStreamException::new);
        Place place = new Place(room, me.getCode(), kind);
        if (!stream.preview() || !isWanted(place)) {
            throw new Unwanted();
        }
        sent.take(me.getCode() + " " + kind).ifPresent(again -> {
            throw new TooMany(again);
        });
        // One byte more than it may have is enough to refuse it.
        byte[] jpeg = StillPicture.from(picture.readNBytes(StillPicture.MAX_BYTES + 1));
        InsideRoom now = live.find(room).orElseThrow(NotYourStreamException::new);
        synchronized (this) {
            // The last one to look may have gone while it was being drawn, or its person turned this off.
            if (!looks.containsKey(place) || !now.streams().still(stream, new Still(jpeg, clock.instant()))) {
                throw new Unwanted();
            }
        }
    }

    /**
     * Whether Home may show a picture of my own live stream. Off, the one it showed is gone at once, and only
     * this turns it on again: never a still, which can be one that was sent before and comes late.
     */
    void preview(User me, String code, StreamKind kind, boolean on) {
        String where = rooms.mustBeIn(me, code);
        InsideRoom room = live.find(where).orElseThrow(NotYourStreamException::new);
        room.streams().preview(me.getCode(), kind, on);
        if (!on) {
            synchronized (this) {
                looks.remove(new Place(where, me.getCode(), kind));
            }
        }
        room.changed().run();
    }

    /** Someone looks who is still a member of the room, which the database says. */
    private boolean isWanted(Place place) {
        Set<String> people;
        synchronized (this) {
            forgetWhoStopped(clock.instant());
            Look look = looks.get(place);
            people = look == null ? Set.of() : new HashSet<>(look.people.keySet());
        }
        List<String> gone = people.stream().filter(person -> !rooms.isMember(person, place.room())).toList();
        gone.forEach(person -> stopsLooking(person, place));
        return gone.size() < people.size();
    }

    /** This person's Home is closed: whoever sent only for them stops. */
    void closed(String person) {
        Set<Place> theirs;
        synchronized (this) {
            theirs = new HashSet<>(looks.keySet());
        }
        theirs.forEach(place -> stopsLooking(person, place));
    }

    private void stopsLooking(String person, Place place) {
        synchronized (this) {
            Look look = looks.get(place);
            if (look == null || look.people.remove(person) == null || !look.people.isEmpty()) {
                return;
            }
            looks.remove(place);
            drop(place);
        }
        publisher.publishNow(new XoveEvent.StillWanted(place.sharer(), place.room(), place.kind().id(), 0));
    }

    /** Live right now: of someone who has a seat in the room at this moment. */
    private Optional<Stream> streamOf(String room, String person, StreamKind kind) {
        return live.find(room).filter(now -> now.seats().isSeated(person))
                .flatMap(now -> now.streams().find(person, kind));
    }

    @Override
    public Program program() {
        return Program.APP;
    }

    @Override
    public void connected(String person) {
        // Opening the app isn't opening Home.
    }

    /** Their last app closed. */
    @Override
    public void disconnected(String person) {
        closed(person);
    }
}
