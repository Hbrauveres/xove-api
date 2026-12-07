package dev.hbrauveres.xove.profile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/**
 * A photo a picture or banner was cut from (workspace spec 0312), redrawn at its own size, with its
 * last crop and last cut. Only its owner ever gets it.
 */
@Entity
@Table(name = "profile_originals")
public class ProfileOriginal implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(nullable = false, updatable = false)
    private String code;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private ImageKind kind;

    @Column(nullable = false, updatable = false)
    private byte[] bytes;

    @Column(name = "content_type", nullable = false, updatable = false)
    private String contentType;

    @Column(nullable = false, updatable = false)
    private int width;

    @Column(nullable = false, updatable = false)
    private int height;

    @Column(name = "crop_x", nullable = false)
    private int cropX;

    @Column(name = "crop_y", nullable = false)
    private int cropY;

    @Column(name = "crop_w", nullable = false)
    private int cropW;

    @Column(name = "crop_h", nullable = false)
    private int cropH;

    @Column(nullable = false)
    private byte[] cut;

    @Column(name = "cut_type", nullable = false)
    private String cutType;

    @Column(name = "cut_version", nullable = false)
    private int cutVersion;

    @Column(name = "used_at", nullable = false)
    private Instant usedAt;

    /** New until saved or loaded: its id is set here, so saving it inserts without a lookup first. */
    @Transient
    private boolean fresh = true;

    protected ProfileOriginal() {
        // required by JPA
    }

    ProfileOriginal(String code, UUID userId, ImageKind kind, ImageCheck.Original original, ImageCrop crop,
                    ImageCheck.Encoded cut, Instant usedAt) {
        this.id = UUID.randomUUID();
        this.code = code;
        this.userId = userId;
        this.kind = kind;
        this.bytes = original.encoded().bytes();
        this.contentType = original.encoded().contentType();
        this.width = original.width();
        this.height = original.height();
        this.cutVersion = 0;
        recut(crop, cut, usedAt);
    }

    /** Cut again at a new crop, and used now. */
    void recut(ImageCrop crop, ImageCheck.Encoded cut, Instant usedAt) {
        this.cropX = crop.x();
        this.cropY = crop.y();
        this.cropW = crop.w();
        this.cropH = crop.h();
        this.cut = cut.bytes();
        this.cutType = cut.contentType();
        this.cutVersion++;
        this.usedAt = usedAt;
    }

    @Override
    public UUID getId() { return id; }

    @Override
    public boolean isNew() { return fresh; }

    @PostPersist
    @PostLoad
    void saved() { fresh = false; }

    String getCode() { return code; }
    UUID getUserId() { return userId; }
    ImageKind getKind() { return kind; }
    byte[] getBytes() { return bytes; }
    String getContentType() { return contentType; }
    int getWidth() { return width; }
    int getHeight() { return height; }
    ImageCrop getCrop() { return new ImageCrop(cropX, cropY, cropW, cropH); }
    byte[] getCut() { return cut; }
    String getCutType() { return cutType; }
    int getCutVersion() { return cutVersion; }
    Instant getUsedAt() { return usedAt; }
}
