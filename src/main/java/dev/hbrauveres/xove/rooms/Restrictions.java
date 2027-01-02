package dev.hbrauveres.xove.rooms;

import java.time.Clock;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * What a room is restricted from now (workspace ADR-0164), asked of the database every time, as {@link Sanctions}:
 * what was saved last is what counts, also after a restart. Making and lifting it is {@link AdminRooms}.
 */
@Component
public class Restrictions {

    private final RoomRestrictionRepository restrictions;
    private final Clock clock;

    Restrictions(RoomRestrictionRepository restrictions, Clock clock) {
        this.restrictions = restrictions;
        this.clock = clock;
    }

    /** By the room's code, as its members read it; empty once it's over. */
    public Optional<Restriction> of(String room) {
        return restrictions.lasting(room, clock.instant());
    }

    public boolean isClosed(String room) {
        return of(room).filter(now -> now.kind() == Restriction.Kind.CLOSED).isPresent();
    }

    /** @throws RestrictedException while nobody may go into it: said to a member */
    public void mustNotBeClosed(String room) {
        of(room).filter(now -> now.kind() == Restriction.Kind.CLOSED).ifPresent(now -> {
            throw new RestrictedException(now);
        });
    }

    /** @throws RestrictedException while nobody may share in it: said to a member */
    public void mustLetShare(String room) {
        of(room).filter(now -> !now.kind().letsPeopleShare()).ifPresent(now -> {
            throw new RestrictedException(now);
        });
    }

    /**
     * With the room held.
     *
     * @param member whether it's said to one of the room's members, who read the reason too
     * @throws RestrictedException while nobody new comes into it
     */
    void mustTakePeople(Room room, boolean member) {
        of(room.getCode()).filter(now -> !now.kind().letsPeopleJoin()).ifPresent(now -> {
            throw new RestrictedException(member ? now : now.withoutReason());
        });
    }
}
