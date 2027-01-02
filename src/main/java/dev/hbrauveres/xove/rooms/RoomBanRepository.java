package dev.hbrauveres.xove.rooms;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface RoomBanRepository extends JpaRepository<RoomBan, RoomMember.Key> {

    /** Someone banned, and who did it; the latter null when they're no longer known. */
    record Row(String code, String name, int pictureVersion, String byCode, String byName, Instant at, String reason) {
    }

    /** The newest first. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomBanRepository$Row(
                u.code, u.name, u.pictureVersion, m.code, m.name, b.madeAt, b.reason)
            from RoomBan b join User u on u.id = b.userId left join User m on m.id = b.madeBy
            where b.roomId = :room
            order by b.madeAt desc, u.code
            """)
    List<Row> of(UUID room);

    /** Both by their codes. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.Ban(b.reason)
            from RoomBan b join Room r on r.id = b.roomId join User u on u.id = b.userId
            where r.code = :room and u.code = :person
            """)
    Optional<Ban> find(String room, String person);
}
