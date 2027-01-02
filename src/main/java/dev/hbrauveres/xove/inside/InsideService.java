package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.counting.Counting;
import dev.hbrauveres.xove.livekit.LiveKitAccess;
import dev.hbrauveres.xove.livekit.VideoRooms;
import dev.hbrauveres.xove.rooms.RestrictedException;
import dev.hbrauveres.xove.rooms.Restrictions;
import dev.hbrauveres.xove.rooms.RoomService;
import dev.hbrauveres.xove.rooms.Sanctions;
import dev.hbrauveres.xove.stream.InsideRoom;
import dev.hbrauveres.xove.stream.OutsideView;
import dev.hbrauveres.xove.user.PeopleDirectory;
import dev.hbrauveres.xove.user.User;
import java.time.ZoneOffset;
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
    private final Sanctions sanctions;
    private final Restrictions restrictions;
    private final Counting counting;

    InsideService(RoomService rooms, LiveRooms live, PeopleDirectory people, VideoRooms video,
                  Sanctions sanctions, Restrictions restrictions, Counting counting) {
        this.restrictions = restrictions;
        this.sanctions = sanctions;
        this.counting = counting;
        this.rooms = rooms;
        this.live = live;
        this.people = people;
        this.video = video;
    }

    /** @param offset what time it is where they are, or null when their app doesn't say */
    LiveRooms.Entered enter(User me, String code, String participantSid, ZoneOffset offset, Move move) {
        // How the others learn this person's name and picture.
        people.remember(me.getCode(), me.getName(), me.getPictureVersion());
        // With the room held: someone being taken out of it right now is refused, or put out after this.
        LiveRooms.Entered entered;
        try {
            entered = rooms.whileIn(me, code, room -> {
                // The same for a room being closed: refused, or put out after this.
                restrictions.mustNotBeClosed(room);
                return live.enter(room, me.getCode(), participantSid, move);
            });
        } catch (ResponseStatusException | RestrictedException notNow) {
            live.refused(me.getCode(), move);
            throw notNow;
        }
        counting.isAt(me.getCode(), offset);
        entered.tell();
        return entered;
    }

    LiveRooms.Entered accept(User me, String code, Move move) {
        String room = rooms.mustBeIn(me, code);
        // Closed right after this, its queue is emptied: there's no offer, or they're put out with everyone.
        restrictions.mustNotBeClosed(room);
        LiveRooms.Entered entered = live.accept(room, me.getCode(), move);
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

    /**
     * Refuses who is timed out in this room: asked before whatever they'd send to it, written or shared.
     *
     * @throws TimedOutException with until when, and why
     */
    void mustNotBeTimedOut(User me, String room) {
        sanctions.timeOut(room, me.getCode()).ifPresent(timeOut -> {
            throw new TimedOutException(timeOut);
        });
    }

    /** What goes on in a room I'm in, for someone who may share there. */
    InsideRoom toShareIn(User me, String code) {
        restrictions.mustLetShare(rooms.mustBeIn(me, code));
        InsideRoom room = insideOf(me, code);
        mustNotBeTimedOut(me, rooms.mustBeIn(me, code));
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
        restrictions.mustNotBeClosed(rooms.mustBeIn(me, code));
        String room = seatedIn(me, code);
        if (!video.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Video isn't set up on this server yet.");
        }
        return video.pass(room, me.getCode(), me.getName(), live.toldMaySend(room, me.getCode()));
    }

    /** How long I talked there since I last said so, in seconds: no more of it counts than could be. */
    void talked(User me, String code, long seconds) {
        String room = seatedIn(me, code);
        counting.talked(room, me.getCode(), seconds, live.maySend(room, me.getCode()).voice());
    }

    /** After my screen or camera started there. */
    void startedSharing(User me, String code) {
        String room = rooms.mustBeIn(me, code);
        try {
            // Again: a time-out or a restriction saved since it was asked may have ended their streams just before
            // this one started.
            mustNotBeTimedOut(me, room);
            restrictions.mustLetShare(room);
        } catch (TimedOutException | RestrictedException notNow) {
            live.maySendLess(room, me.getCode());
            throw notNow;
        }
        live.startedSharing(room, me.getCode());
    }

    static ResponseStatusException noSeat() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Enter the room first.");
    }
}
