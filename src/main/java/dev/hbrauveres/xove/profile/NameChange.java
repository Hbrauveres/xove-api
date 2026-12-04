package dev.hbrauveres.xove.profile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

/** A name someone had before a change; hidden ones are shown to admins only. */
@Entity
@Table(name = "name_changes")
public class NameChange {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.RANDOM)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, updatable = false)
    private String name;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;

    @Column(nullable = false)
    private boolean hidden;

    protected NameChange() {
        // required by JPA
    }

    NameChange(UUID userId, String previousName, Instant changedAt) {
        this.userId = userId;
        this.name = previousName;
        this.changedAt = changedAt;
    }

    String getName() { return name; }
    Instant getChangedAt() { return changedAt; }
    boolean isHidden() { return hidden; }

    void hide() {
        this.hidden = true;
    }
}
