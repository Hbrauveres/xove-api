package dev.hbrauveres.xove.rooms;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Who is timed out in a room or banned from it (workspace ADR-0164), asked of the database every time: what was
 * saved last is what counts, also after a restart. Making and ending them is {@link Moderation}.
 */
@Component
public class Sanctions {

    private final RoomTimeOutRepository timeOuts;
    private final RoomBanRepository bans;
    private final Clock clock;

    Sanctions(RoomTimeOutRepository timeOuts, RoomBanRepository bans, Clock clock) {
        this.timeOuts = timeOuts;
        this.bans = bans;
        this.clock = clock;
    }

    /** By the room's and the person's codes; empty once it's over. */
    public Optional<TimeOut> timeOut(String room, String person) {
        return timeOuts.lasting(room, person, clock.instant());
    }

    /** By the room's and the person's codes. */
    public Optional<Ban> ban(String room, String person) {
        return bans.find(room, person);
    }

    Optional<TimeOut> timeOut(UUID room, UUID person) {
        return timeOuts.findById(new RoomMember.Key(room, person))
                .map(t -> TimeOut.lasting(t.getEndsAt(), t.getReason(), clock.instant()));
    }

    boolean isBanned(UUID room, UUID person) {
        return bans.existsById(new RoomMember.Key(room, person));
    }

    /** With the room held. True when there was one to end. */
    boolean endTimeOut(UUID room, UUID person) {
        Optional<RoomTimeOut> theirs = timeOuts.findById(new RoomMember.Key(room, person));
        theirs.ifPresent(timeOuts::delete);
        timeOuts.flush();
        return theirs.isPresent();
    }
}
