package dev.hbrauveres.xove.rooms;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface RoomRepository extends JpaRepository<Room, UUID> {

    Optional<Room> findByCode(String code);

    boolean existsByCode(String code);

    @Query("select r.voice from Room r where r.code = :code")
    Optional<Voice> voiceOf(String code);

    /** A room with its owner and its restriction, which may be over, or not there: its fields are then null. */
    record ForAdmins(Room room, String owner, String ownerName, int ownerPicture, Restriction.Kind kind, Instant until,
                     String reason) {
    }

    /** Every room, the newest first. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomRepository$ForAdmins(
                r, u.code, u.name, u.pictureVersion, x.kind, x.endsAt, x.reason)
            from Room r join RoomMember m on m.roomId = r.id and m.role = dev.hbrauveres.xove.rooms.Role.OWNER
                join User u on u.id = m.userId
                left join RoomRestriction x on x.roomId = r.id
            order by r.createdAt desc, r.code
            """)
    List<ForAdmins> forAdmins();

    /**
     * The room, held until the transaction ends: two changes to who is in it, or to their roles, take
     * turns. Read who is in it only after this, so what's read is what the other one left.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Room r where r.code = :code")
    Optional<Room> hold(String code);
}
