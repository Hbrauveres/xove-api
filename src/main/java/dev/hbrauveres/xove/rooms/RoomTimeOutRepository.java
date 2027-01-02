package dev.hbrauveres.xove.rooms;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface RoomTimeOutRepository extends JpaRepository<RoomTimeOut, RoomMember.Key> {

    /** Someone timed out, and who did it; the latter null when they're no longer known. */
    record Row(String code, String name, int pictureVersion, String byCode, String byName, Instant at, String reason,
               Instant until) {
    }

    /** When one ends, by its room's and its person's codes. */
    record End(String room, String person, Instant until) {
    }

    /** Those that last, of who is a member now, the newest first. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomTimeOutRepository$Row(
                u.code, u.name, u.pictureVersion, m.code, m.name, t.madeAt, t.reason, t.endsAt)
            from RoomTimeOut t join User u on u.id = t.userId
                join RoomMember i on i.roomId = t.roomId and i.userId = t.userId
                left join User m on m.id = t.madeBy
            where t.roomId = :room and t.endsAt > :now
            order by t.madeAt desc, u.code
            """)
    List<Row> of(UUID room, Instant now);

    @Query("""
            select new dev.hbrauveres.xove.rooms.TimeOut(t.endsAt, t.reason)
            from RoomTimeOut t join Room r on r.id = t.roomId join User u on u.id = t.userId
            where r.code = :room and u.code = :person and t.endsAt > :now
            """)
    Optional<TimeOut> lasting(String room, String person, Instant now);

    /** Every one there is, those that are over too. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomTimeOutRepository$End(r.code, u.code, t.endsAt)
            from RoomTimeOut t join Room r on r.id = t.roomId join User u on u.id = t.userId
            """)
    List<End> ends();

    /** One that's over, by its person's code; how many that was. */
    @Modifying
    @Query("delete from RoomTimeOut t where t.roomId = :room and t.userId = (select u.id from User u where u.code = :person)")
    int forget(UUID room, String person);
}
