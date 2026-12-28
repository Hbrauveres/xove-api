package dev.hbrauveres.xove.rooms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A way into a room for one person, until it ends (workspace spec 0449). Changed only while its room is held. */
@Entity
@Table(name = "room_invites")
class RoomInvite {

    /** What became of it. */
    enum State {
        /** Whoever has it can use it. */
        OPEN,
        /** Sent with a request for access that no admin has decided yet: kept for that person, past its end too. */
        WAITING,
        USED,
        ENDED,
        REVOKED
    }

    @Id
    private UUID id;

    @Column(nullable = false, updatable = false)
    private String code;

    @Column(name = "room_id", nullable = false, updatable = false)
    private UUID roomId;

    @Column(name = "made_by", updatable = false)
    private UUID madeBy;

    @Column(name = "made_at", nullable = false, updatable = false)
    private Instant madeAt;

    @Column(name = "ends_at", nullable = false, updatable = false)
    private Instant endsAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "used_by")
    private UUID usedBy;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "held_by")
    private UUID heldBy;

    protected RoomInvite() {
        // required by JPA
    }

    RoomInvite(String code, UUID roomId, UUID madeBy, Instant madeAt, Instant endsAt) {
        this.id = UUID.randomUUID();
        this.code = code;
        this.roomId = roomId;
        this.madeBy = madeBy;
        this.madeAt = madeAt;
        this.endsAt = endsAt;
    }

    UUID getId() { return id; }
    String getCode() { return code; }
    UUID getRoomId() { return roomId; }
    UUID getMadeBy() { return madeBy; }
    Instant getMadeAt() { return madeAt; }
    Instant getEndsAt() { return endsAt; }
    Instant getUsedAt() { return usedAt; }

    State state(Instant now) {
        if (usedAt != null) return State.USED;
        if (revokedAt != null) return State.REVOKED;
        if (heldBy != null) return State.WAITING;
        return now.isBefore(endsAt) ? State.OPEN : State.ENDED;
    }

    boolean isHeldBy(UUID person) {
        return person.equals(heldBy);
    }

    void revoke(Instant now) {
        revokedAt = now;
        heldBy = null;
    }

    void use(UUID person, Instant now) {
        usedBy = person;
        usedAt = now;
        heldBy = null;
    }

    void holdFor(UUID person) {
        heldBy = person;
    }

    void letGo() {
        heldBy = null;
    }
}
