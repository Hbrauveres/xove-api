package dev.hbrauveres.xove.rooms;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.User;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * A room's fixed link, its own code, and asking to join by it (workspace spec 0449). While asking is off
 * it's the same as a room that doesn't exist, to everyone who isn't in it or already waits.
 */
@Service
public class RoomAsks {

    static final int LONGEST_MESSAGE = 500;

    /** Someone who waits for an answer. */
    public record AskView(String code, String name, String picture, String message, Instant at) {
    }

    /**
     * What a room's fixed link shows.
     *
     * @param room    the room's code, only when I'm in it already
     * @param waiting whether I asked and nobody answered yet
     * @param again   when I can ask again, after being turned away; else null
     * @param restriction what the whole room can't do for now, never with why; else it isn't there
     */
    public record Door(String name, String picture, String room, boolean waiting, Instant again,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Restriction restriction) {
    }

    private final RoomAskRepository asks;
    private final RoomService rooms;
    private final Clock clock;
    private final EventPublisher events;

    RoomAsks(RoomAskRepository asks, RoomService rooms, Clock clock, EventPublisher events) {
        this.asks = asks;
        this.rooms = rooms;
        this.clock = clock;
        this.events = events;
    }

    @Transactional(readOnly = true)
    Door see(User me, String code) {
        Room room = Codes.read(code).flatMap(rooms::room).orElseThrow(UnknownCode::room);
        return doorOf(room, me);
    }

    @Transactional(readOnly = true)
    RoomPicture picture(User me, String code) {
        Room room = Codes.read(code).flatMap(rooms::room).orElseThrow(UnknownCode::room);
        // Someone banned from it is told which room it is.
        if (!rooms.isBanned(room, me)) {
            doorOf(room, me);
        }
        return rooms.pictureOf(room);
    }

    private Door doorOf(Room room, User me) {
        boolean mine = rooms.isIn(room, me);
        String picture = "/api/doors/" + room.getCode() + "/picture";
        if (!mine) {
            rooms.mustNotBeBanned(room, me, picture);
        }
        var ask = asks.findById(new RoomMember.Key(room.getId(), me.getId()));
        // Asking may be turned off while someone waits: they still see that they do.
        if (!mine && !room.isAsking() && ask.filter(RoomAsk::isWaiting).isEmpty()) {
            throw UnknownCode.room();
        }
        return new Door(room.getName(), room.pictureAt(picture),
                mine ? room.getCode() : null, ask.filter(RoomAsk::isWaiting).isPresent(),
                ask.map(a -> a.again(clock.instant())).orElse(null), rooms.restrictionFromOutside(room));
    }

    @Transactional
    Door ask(User me, String code, String message) {
        String words = message == null || message.isBlank() ? null : message.strip();
        if (words != null && words.length() > LONGEST_MESSAGE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A message has up to " + LONGEST_MESSAGE + " characters.");
        }
        User person = rooms.heldMember(me);
        Room room = Codes.read(code).flatMap(rooms::hold).orElseThrow(UnknownCode::room);
        Door door = doorOf(room, person);
        if (door.room() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You're already in this room.");
        }
        if (door.waiting()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You already asked. Someone will answer.");
        }
        if (door.again() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You can ask again a day after the last answer.");
        }
        rooms.mustTakePeople(room, false);
        asks.saveAndFlush(new RoomAsk(room.getId(), person.getId(), words, clock.instant()));
        String picture = ImageAddress.of(person.getCode(), "picture", person.getPictureVersion());
        rooms.lookingAfter(room).forEach(one -> events.publish(new XoveEvent.RoomAsked(one, room.getCode(),
                room.getName(), new XoveEvent.RoomAsked.Asker(person.getCode(), person.getName(), picture))));
        rooms.tellLookingAfter(room);
        return doorOf(room, person);
    }

    @Transactional(readOnly = true)
    List<AskView> of(User me, String code) {
        return waitingFor(rooms.seen(me, code, RoomAction.INVITE));
    }

    @Transactional
    List<AskView> letIn(User me, String code, String person) {
        // First the person and then the room, as everywhere.
        User asker = rooms.heldMember(someone(person));
        Room room = rooms.held(me, code, RoomAction.INVITE);
        waiting(room, asker);
        rooms.mustTakePeople(room, true);
        // It also forgets what they asked.
        rooms.comesIn(room, asker);
        answer(room, asker, true);
        return waitingFor(room);
    }

    @Transactional
    List<AskView> turnAway(User me, String code, String person) {
        User asker = someone(person);
        Room room = rooms.held(me, code, RoomAction.INVITE);
        waiting(room, asker).turnAway(clock.instant());
        asks.flush();
        answer(room, asker, false);
        rooms.tellLookingAfter(room);
        return waitingFor(room);
    }

    private void answer(Room room, User asker, boolean in) {
        events.publish(new XoveEvent.RoomAnswered(asker.getCode(), room.getCode(), room.getName(), in));
    }

    private User someone(String person) {
        return Codes.read(person).flatMap(rooms::person).orElseThrow(RoomAsks::nobodyAsks);
    }

    private RoomAsk waiting(Room room, User asker) {
        return asks.findById(new RoomMember.Key(room.getId(), asker.getId())).filter(RoomAsk::isWaiting)
                .orElseThrow(RoomAsks::nobodyAsks);
    }

    private static ResponseStatusException nobodyAsks() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This was already answered.");
    }

    private List<AskView> waitingFor(Room room) {
        return asks.waiting(room.getId()).stream().map(row -> new AskView(row.code(), row.name(),
                ImageAddress.of(row.code(), "picture", row.pictureVersion()), row.message(), row.askedAt())).toList();
    }
}
