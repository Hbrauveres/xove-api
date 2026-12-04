package dev.hbrauveres.xove.comment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A comment on someone's profile, or a reply under one. */
@Entity
@Table(name = "profile_comments")
public class ProfileComment {

    @Id
    private UUID id;

    /** What the API calls it: random, unrelated to the id. */
    @Column(nullable = false, updatable = false)
    private String code;

    @Column(name = "profile_user_id", nullable = false)
    private UUID profileUserId;

    @Column(name = "author_user_id", nullable = false)
    private UUID authorUserId;

    @Column(name = "reply_to")
    private UUID replyTo;

    @Column(nullable = false)
    private String body;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ProfileComment() {
        // required by JPA
    }

    ProfileComment(String code, UUID profileUserId, UUID authorUserId, UUID replyTo, String body, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.code = code;
        this.profileUserId = profileUserId;
        this.authorUserId = authorUserId;
        this.replyTo = replyTo;
        this.body = body;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public UUID getProfileUserId() { return profileUserId; }
    public UUID getAuthorUserId() { return authorUserId; }
    public UUID getReplyTo() { return replyTo; }
    public String getBody() { return body; }
    public Instant getCreatedAt() { return createdAt; }
}
