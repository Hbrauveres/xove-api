package dev.hbrauveres.xove.rooms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Someone who can't come back into a room, until they're unbanned (workspace #104). */
@Entity
@Table(name = "room_bans")
@IdClass(RoomMember.Key.class)
class RoomBan {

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

    private String reason;

    /** When their app showed it to them; null: not yet. */
    @Column(name = "seen_at")
    private Instant seenAt;

    protected RoomBan() {
        // required by JPA
    }

    RoomBan(UUID roomId, UUID userId, UUID madeBy, Instant madeAt, String reason) {
        this.roomId = roomId;
        this.userId = userId;
        this.madeBy = madeBy;
        this.madeAt = madeAt;
        this.reason = reason;
    }
}
