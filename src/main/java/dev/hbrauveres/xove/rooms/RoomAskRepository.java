package dev.hbrauveres.xove.rooms;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface RoomAskRepository extends JpaRepository<RoomAsk, RoomMember.Key> {

    /** Someone who waits for an answer. */
    record Row(String code, String name, int pictureVersion, String message, Instant askedAt) {
    }

    /** Who waits for an answer, the first to ask first. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomAskRepository$Row(u.code, u.name, u.pictureVersion, a.message, a.askedAt)
            from RoomAsk a join User u on u.id = a.userId
            where a.roomId = :room and a.turnedAwayAt is null
            order by a.askedAt, u.code
            """)
    List<Row> waiting(UUID room);

    @Query("select count(a) from RoomAsk a where a.roomId = :room and a.turnedAwayAt is null")
    int howManyWait(UUID room);

    /** How many wait in one room. */
    record Waiting(UUID room, long people) {
    }

    /** The same for many rooms at once; one where nobody waits isn't in it. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomAskRepository$Waiting(a.roomId, count(a))
            from RoomAsk a
            where a.roomId in :rooms and a.turnedAwayAt is null
            group by a.roomId
            """)
    List<Waiting> howManyWaitIn(Collection<UUID> rooms);

    /** The rooms this person waits for an answer from, by their codes. */
    @Query("select r.code from RoomAsk a join Room r on r.id = a.roomId where a.userId = :user order by r.code")
    List<String> roomsAskedBy(UUID user);
}
