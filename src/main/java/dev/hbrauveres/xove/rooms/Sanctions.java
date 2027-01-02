package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.user.Codes;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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

    /** This person's bans that no app of theirs has shown them yet, the oldest first. */
    public List<BanNotShown> bansNotShown(UUID person) {
        return bans.notSeen(person).stream().map(ban -> new BanNotShown(ban.room().getCode(),
                new BannedException.RoomSeen(ban.room().getName(),
                        ban.room().pictureAt("/api/doors/" + ban.room().getCode() + "/picture")),
                ban.reason())).toList();
    }

    /** An app of theirs showed it. Not being banned there, or no such room, is fine. */
    @Transactional
    public void banShown(UUID person, String room) {
        Codes.read(room).ifPresent(code -> bans.seen(person, code, clock.instant()));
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
