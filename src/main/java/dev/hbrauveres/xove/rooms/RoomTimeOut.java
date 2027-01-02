package dev.hbrauveres.xove.rooms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Someone who can't write, speak or share in a room until a time (workspace #104). It's over at that time by
 * the clock alone, whether or not the row is still there.
 */
@Entity
@Table(name = "room_time_outs")
@IdClass(RoomMember.Key.class)
class RoomTimeOut {

    @Id
    @Column(name = "room_id")
    private UUID roomId;

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "made_by")
    private UUID madeBy;

    @Column(name = "made_at", nullable = false)
    private Instant madeAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    private String reason;

    protected RoomTimeOut() {
        // required by JPA
    }

    RoomTimeOut(UUID roomId, UUID userId, UUID madeBy, Instant madeAt, Instant endsAt, String reason) {
        this.roomId = roomId;
        this.userId = userId;
        this.madeBy = madeBy;
        this.madeAt = madeAt;
        this.endsAt = endsAt;
        this.reason = reason;
    }

    Instant getEndsAt() { return endsAt; }
    String getReason() { return reason; }
}
