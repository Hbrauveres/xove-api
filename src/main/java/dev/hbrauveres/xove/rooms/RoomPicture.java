package dev.hbrauveres.xove.rooms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** A room's picture, as the API re-encoded it. */
@Entity
@Table(name = "room_pictures")
class RoomPicture {

    @Id
    @Column(name = "room_id")
    private UUID roomId;

    @Column(nullable = false)
    private byte[] bytes;

    @Column(name = "content_type", nullable = false)
    private String contentType;

    protected RoomPicture() {
        // required by JPA
    }

    RoomPicture(UUID roomId, byte[] bytes, String contentType) {
        this.roomId = roomId;
        this.bytes = bytes;
        this.contentType = contentType;
    }

    byte[] getBytes() { return bytes; }
    String getContentType() { return contentType; }
}
