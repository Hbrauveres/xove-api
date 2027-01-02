package dev.hbrauveres.xove.rooms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A room someone created. What happens inside it isn't kept here. */
@Entity
@Table(name = "rooms")
class Room {

    @Id
    private UUID id;

    /** What everyone outside the API calls it. */
    @Column(nullable = false, updatable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    /** What it's for, in its owner's words; or null. */
    private String description;

    /** Whether people can ask to join. */
    @Column(nullable = false)
    private boolean asking;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Voice voice;

    /** The last picture's version; negative once it's removed. */
    @Column(name = "picture_version", nullable = false)
    private int pictureVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Room() {
        // required by JPA
    }

    Room(String code, String name, boolean asking, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.code = code;
        this.name = name;
        this.asking = asking;
        this.voice = Voice.EVERYONE;
        this.createdAt = createdAt;
    }

    UUID getId() { return id; }
    String getCode() { return code; }
    String getName() { return name; }
    String getDescription() { return description; }
    boolean isAsking() { return asking; }
    Voice getVoice() { return voice; }
    Instant getCreatedAt() { return createdAt; }

    void rename(String name) {
        this.name = name;
    }

    void describe(String description) {
        this.description = description;
    }

    void ask(boolean on) {
        this.asking = on;
    }

    void speaks(Voice who) {
        this.voice = who;
    }

    /** Browsers and the app keep a picture by its address for good, so no version comes back. */
    void newPicture() {
        pictureVersion = Math.abs(pictureVersion) + 1;
    }

    void noPicture() {
        pictureVersion = -Math.abs(pictureVersion);
    }

    boolean hasPicture() {
        return pictureVersion > 0;
    }

    /** The same picture for someone who isn't in the room, served somewhere else; or null. */
    String pictureAt(String address) {
        return hasPicture() ? address + "?v=" + pictureVersion : null;
    }

    /** Where its picture is served, or null when it has none. */
    String picture() {
        return pictureAt("/api/rooms/" + code + "/picture");
    }
}
