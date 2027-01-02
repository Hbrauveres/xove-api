package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.livekit.LiveKitAccess;
import dev.hbrauveres.xove.livekit.VideoRooms;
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
    private final VideoRooms video;

    InsideService(RoomService rooms, LiveRooms live, PeopleDirectory people, VideoRooms video) {
        this.rooms = rooms;
        this.live = live;
        this.people = people;
        this.video = video;
    }

    LiveRooms.Entered enter(User me, String code, String participantSid, Move move) {
        // How the others learn this person's name and picture.
        people.remember(me.getCode(), me.getName(), me.getPictureVersion());
        // With the room held: someone being taken out of it right now is refused, or put out after this.
        LiveRooms.Entered entered;
        try {
            entered = rooms.whileIn(me, code, room -> live.enter(room, me.getCode(), participantSid, move));
        } catch (ResponseStatusException notTheirs) {
            live.refused(me.getCode(), move);
            throw notTheirs;
        }
        entered.tell();
        return entered;
    }

    LiveRooms.Entered accept(User me, String code, Move move) {
        LiveRooms.Entered entered = live.accept(rooms.mustBeIn(me, code), me.getCode(), move);
        entered.tell();
        return entered;
    }

    /** When they last moved. */
    long exit(User me, String code, Move move) {
        return live.exit(rooms.mustBeIn(me, code), me.getCode(), move);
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

    /** Whether my role lets me act on someone of this room. */
    boolean mayActOn(User me, String room, String person) {
        return rooms.mayActOn(me, room, person);
    }

    /** What goes on in a room I'm a member of and that I went into. */
    InsideRoom insideOf(User me, String code) {
        return live.find(rooms.mustBeIn(me, code)).orElseThrow(InsideService::noSeat);
    }

    LiveKitAccess videoOf(User me, String code) {
        String room = seatedIn(me, code);
        if (!video.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Video isn't set up on this server yet.");
        }
        return video.pass(room, me.getCode(), me.getName(), live.maySpeak(room, me.getCode()));
    }

    /** After my screen or camera started there. */
    void startedSharing(User me, String code) {
        live.startedSharing(rooms.mustBeIn(me, code), me.getCode());
    }

    static ResponseStatusException noSeat() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Enter the room first.");
    }
}
