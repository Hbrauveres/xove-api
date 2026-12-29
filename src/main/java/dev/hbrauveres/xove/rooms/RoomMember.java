package dev.hbrauveres.xove.rooms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

/** Someone in a room: their role, since when, and whether it's one of their favorites. */
@Entity
@Table(name = "room_members")
@IdClass(RoomMember.Key.class)
class RoomMember {

    record Key(UUID roomId, UUID userId) implements Serializable {
    }

    @Id
    @Column(name = "room_id")
    private UUID roomId;

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(nullable = false)
    private boolean favorite;

    @Column(nullable = false, updatable = false)
    private Instant since;

    protected RoomMember() {
        // required by JPA
    }

    RoomMember(UUID roomId, UUID userId, Role role, Instant since) {
        this.roomId = roomId;
        this.userId = userId;
        this.role = role;
        this.since = since;
    }

    UUID getRoomId() { return roomId; }
    UUID getUserId() { return userId; }
    Role getRole() { return role; }
    boolean isFavorite() { return favorite; }

    void become(Role role) {
        this.role = role;
    }

    void favorite(boolean on) {
        this.favorite = on;
    }
}
