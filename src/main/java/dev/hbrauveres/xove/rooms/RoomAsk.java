package dev.hbrauveres.xove.rooms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Someone who asked to join a room by its fixed link (workspace spec 0449). Let in, it's deleted; turned
 * away, it stays, so they can't ask again at once.
 */
@Entity
@Table(name = "room_asks")
@IdClass(RoomMember.Key.class)
class RoomAsk {

    static final Duration AFTER_A_NO = Duration.ofDays(1);

    @Id
    @Column(name = "room_id")
    private UUID roomId;

    @Id
    @Column(name = "user_id")
    private UUID userId;

    private String message;

    @Column(name = "asked_at", nullable = false)
    private Instant askedAt;

    @Column(name = "turned_away_at")
    private Instant turnedAwayAt;

    protected RoomAsk() {
        // required by JPA
    }

    RoomAsk(UUID roomId, UUID userId, String message, Instant askedAt) {
        this.roomId = roomId;
        this.userId = userId;
        this.message = message;
        this.askedAt = askedAt;
    }

    boolean isWaiting() {
        return turnedAwayAt == null;
    }

    /** When they can ask again; null while they wait, or when they already can. */
    Instant again(Instant now) {
        Instant again = isWaiting() ? null : turnedAwayAt.plus(AFTER_A_NO);
        return again != null && now.isBefore(again) ? again : null;
    }

    void turnAway(Instant now) {
        turnedAwayAt = now;
    }
}
