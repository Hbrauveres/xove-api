package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.rooms.RoomService;
import dev.hbrauveres.xove.stream.InsideRoom;
import dev.hbrauveres.xove.stream.OutsideView;
import dev.hbrauveres.xove.user.PeopleDirectory;
import dev.hbrauveres.xove.user.User;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Who may go into a room and do something there: its members, asked of the database every time. */
@Service
class InsideService {

    private final RoomService rooms;
    private final LiveRooms live;
    private final PeopleDirectory people;

    InsideService(RoomService rooms, LiveRooms live, PeopleDirectory people) {
        this.rooms = rooms;
        this.live = live;
        this.people = people;
    }

    SeatStatus enter(User me, String code, String participantSid) {
        // How the others learn this person's name and picture.
        people.remember(me.getCode(), me.getName(), me.getPictureVersion());
        // With the room held: someone being taken out of it right now is refused, or put out after this.
        LiveRooms.Entered entered = rooms.whileIn(me, code, room -> live.enter(room, me.getCode(), participantSid));
        entered.tell();
        return entered.seat();
    }

    SeatStatus accept(User me, String code) {
        LiveRooms.Entered entered = live.accept(rooms.mustBeIn(me, code), me.getCode());
        entered.tell();
        return entered.seat();
    }

    void exit(User me, String code) {
        live.exit(rooms.mustBeIn(me, code), me.getCode());
    }

    /** How a room I'm a member of looks without being in it. */
    OutsideView outside(User me, String code) {
        return live.look(rooms.mustBeIn(me, code));
    }

    /** The room's code, for someone with a seat in it. */
    String seatedIn(User me, String code) {
        String room = rooms.mustBeIn(me, code);
        if (!live.isInside(room, me.getCode())) {
            throw noSeat();
        }
        return room;
    }

    /** What goes on in a room I'm a member of and that I went into. */
    InsideRoom insideOf(User me, String code) {
        return live.find(rooms.mustBeIn(me, code)).orElseThrow(InsideService::noSeat);
    }

    private static ResponseStatusException noSeat() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Enter the room first.");
    }
}
