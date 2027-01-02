package dev.hbrauveres.xove.rooms;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface RoomRestrictionRepository extends JpaRepository<RoomRestriction, UUID> {

    /** One there is, by its room's code; {@code until} null for one with no end. */
    record Kept(String room, Restriction.Kind kind, Instant until) {
    }

    @Query("""
            select new dev.hbrauveres.xove.rooms.Restriction(x.kind, x.endsAt, x.reason)
            from RoomRestriction x join Room r on r.id = x.roomId
            where r.code = :room and (x.endsAt is null or x.endsAt > :now)
            """)
    Optional<Restriction> lasting(String room, Instant now);

    /** Every one there is, those that are over too. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomRestrictionRepository$Kept(r.code, x.kind, x.endsAt)
            from RoomRestriction x join Room r on r.id = x.roomId
            """)
    List<Kept> kept();

    /** How many that was: one, or none. */
    @Modifying
    @Query("delete from RoomRestriction x where x.roomId = :room")
    int forget(UUID room);
}
