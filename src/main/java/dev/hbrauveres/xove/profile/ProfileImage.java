package dev.hbrauveres.xove.profile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;

/** A picture or a banner, as the API re-encoded it. Its version is on the user, in its address. */
@Entity
@Table(name = "profile_images")
@IdClass(ProfileImage.Key.class)
public class ProfileImage {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Id
    @Enumerated(EnumType.STRING)
    private ImageKind kind;

    @Column(nullable = false)
    private byte[] bytes;

    @Column(name = "content_type", nullable = false)
    private String contentType;

    /** The original it was cut from (workspace spec 0312), and the image's version then. */
    @Column(name = "original_id")
    private UUID originalId;

    @Column(name = "original_version")
    private Integer originalVersion;

    protected ProfileImage() {
        // required by JPA
    }

    ProfileImage(UUID userId, ImageKind kind, ImageCheck.Encoded image) {
        this.userId = userId;
        this.kind = kind;
        this.bytes = image.bytes();
        this.contentType = image.contentType();
    }

    ProfileImage(UUID userId, ImageKind kind, ImageCheck.Encoded image, UUID originalId, int version) {
        this(userId, kind, image);
        this.originalId = originalId;
        this.originalVersion = version;
    }

    /** Its original, when the link is from its own version (an older API may have saved it since). */
    java.util.Optional<UUID> originalAt(int version) {
        return originalId != null && originalVersion != null && originalVersion == version
                ? java.util.Optional.of(originalId) : java.util.Optional.empty();
    }

    byte[] getBytes() { return bytes; }
    String getContentType() { return contentType; }

    record Key(UUID userId, ImageKind kind) implements Serializable {
    }
}
