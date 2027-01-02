package dev.hbrauveres.xove.rooms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A room's restriction (workspace #452). It's over at its end by the clock alone, whether or not the row is still there. */
@Entity
@Table(name = "room_restrictions")
class RoomRestriction {

    @Id
    @Column(name = "room_id")
    private UUID roomId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Restriction.Kind kind;

    @Column(name = "made_by")
    private UUID madeBy;

    @Column(name = "made_at", nullable = false)
    private Instant madeAt;

    /** Null until it's lifted. */
    @Column(name = "ends_at")
    private Instant endsAt;

    @Column(nullable = false)
    private String reason;

    protected RoomRestriction() {
        // required by JPA
    }

    RoomRestriction(UUID roomId, Restriction.Kind kind, UUID madeBy, Instant madeAt, Instant endsAt, String reason) {
        this.roomId = roomId;
        this.kind = kind;
        this.madeBy = madeBy;
        this.madeAt = madeAt;
        this.endsAt = endsAt;
        this.reason = reason;
    }
}
