package dev.hbrauveres.xove.rooms;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface RoomInviteRepository extends JpaRepository<RoomInvite, UUID> {

    /** An invite, who made it, and who came in with it; both null when they're no longer known. */
    record Row(RoomInvite invite, String byCode, String byName, Integer byPicture,
               String usedCode, String usedName, Integer usedPicture) {
    }

    Optional<RoomInvite> findByCode(String code);

    boolean existsByCode(String code);

    /** Only the room's code: the invite itself is read once its room is held. */
    @Query("select r.code from RoomInvite i join Room r on r.id = i.roomId where i.code = :code")
    Optional<String> roomOf(String code);

    @Query("select r.code from RoomInvite i join Room r on r.id = i.roomId where i.heldBy = :person")
    Optional<String> roomHeldFor(UUID person);

    Optional<RoomInvite> findByHeldBy(UUID person);

    @Modifying
    @Query("update RoomInvite i set i.heldBy = null where i.heldBy = :person")
    void letGoOf(UUID person);

    /** The newest first. */
    @Query("""
            select new dev.hbrauveres.xove.rooms.RoomInviteRepository$Row(
                i, m.code, m.name, m.pictureVersion, u.code, u.name, u.pictureVersion)
            from RoomInvite i left join User m on m.id = i.madeBy left join User u on u.id = i.usedBy
            where i.roomId = :room
            order by i.madeAt desc, i.code
            """)
    List<Row> of(UUID room);

    @Query("select i from RoomInvite i where i.roomId = :room and i.madeBy = :person and i.usedAt is null and i.revokedAt is null")
    List<RoomInvite> unusedOf(UUID room, UUID person);

    /** Those that ended or were revoked before then, and nobody used or waits with. */
    @Modifying
    @Query("""
            delete from RoomInvite i where i.roomId = :room and i.usedAt is null and i.heldBy is null
              and (i.endsAt < :then or i.revokedAt < :then)
            """)
    void forgetOver(UUID room, Instant then);
}
