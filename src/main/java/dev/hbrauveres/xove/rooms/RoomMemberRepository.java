package dev.hbrauveres.xove.rooms;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface RoomMemberRepository extends JpaRepository<RoomMember, RoomMember.Key> {

    /** Someone in a room, with what the room shows of them. */
    record Row(UUID userId, String code, String name, int pictureVersion, Role role, boolean favorite,
               Instant since) {
    }

    /** A room someone is in, with what it is to them; {@code email}: theirs, which says whether they're an admin. */
    record Mine(Room room, Role role, boolean favorite, Instant timeOutUntil, String timeOutReason, String email,
                Restriction.Kind restricted, Instant restrictedUntil, String restrictedReason) {

        /** Mine there, or null. */
        TimeOut timeOut(Instant now) {
            return TimeOut.lasting(timeOutUntil, timeOutReason, now);
        }

        /** The room's, or null. */
        Restriction restriction(Instant now) {
            return Restriction.lasting(restricted, restrictedUntil, restrictedReason, now);
        }
    }

    /** Who is in the room, the longest first. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomMemberRepository$Row(
                u.id, u.code, u.name, u.pictureVersion, m.role, m.favorite, m.since)
            from RoomMember m join User u on u.id = m.userId
            where m.roomId = :room
            order by m.since, u.code
            """)
    List<Row> of(UUID room);

    /** Someone in a room, whichever it is. */
    record InRoom(UUID room, UUID userId, String code, String name, int pictureVersion, Role role, Instant since) {
        Row row() {
            return new Row(userId, code, name, pictureVersion, role, false, since);
        }
    }

    /** Who is in every room, in the order of {@link #of}. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomMemberRepository$InRoom(
                m.roomId, u.id, u.code, u.name, u.pictureVersion, m.role, m.since)
            from RoomMember m join User u on u.id = m.userId
            order by m.since, u.code
            """)
    List<InRoom> ofEachRoom();

    /** The rooms this person is in, the longest first. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomMemberRepository$Mine(r, m.role, m.favorite, t.endsAt, t.reason, u.email,
                x.kind, x.endsAt, x.reason)
            from RoomMember m join Room r on r.id = m.roomId join User u on u.id = m.userId
                left join RoomTimeOut t on t.roomId = m.roomId and t.userId = m.userId
                left join RoomRestriction x on x.roomId = m.roomId
            where m.userId = :user
            order by m.since, r.code
            """)
    List<Mine> roomsOf(UUID user);

    /** A room two people are in, and the other one's role there. */
    record Shared(Room room, Role role) {
    }

    /** The rooms both are in, in the order of {@code me}'s. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomMemberRepository$Shared(r, other.role)
            from RoomMember mine join RoomMember other on other.roomId = mine.roomId join Room r on r.id = mine.roomId
            where mine.userId = :me and other.userId = :person
            order by mine.since, r.code
            """)
    List<Shared> shared(UUID me, UUID person);

    /** One of this person's rooms, both by their codes. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomMemberRepository$Mine(r, m.role, m.favorite, t.endsAt, t.reason, u.email,
                x.kind, x.endsAt, x.reason)
            from RoomMember m join Room r on r.id = m.roomId join User u on u.id = m.userId
                left join RoomTimeOut t on t.roomId = m.roomId and t.userId = m.userId
                left join RoomRestriction x on x.roomId = m.roomId
            where u.code = :person and r.code = :room
            """)
    Optional<Mine> roomOf(String person, String room);

    /** Only their codes: the rooms themselves are read once they're held. */
    @Query("select r.code from RoomMember m join Room r on r.id = m.roomId where m.userId = :user order by r.code")
    List<String> codesOfRoomsOf(UUID user);
}
