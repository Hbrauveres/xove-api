package dev.hbrauveres.xove.rooms;

import jakarta.persistence.LockModeType;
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

    /**
     * The room, held until the transaction ends: two changes to who is in it, or to their roles, take
     * turns. Read who is in it only after this, so what's read is what the other one left.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Room r where r.code = :code")
    Optional<Room> hold(String code);
}
