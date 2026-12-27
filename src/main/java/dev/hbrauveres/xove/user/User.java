package dev.hbrauveres.xove.user;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "users")
public class User {

    /** Random, and never leaves the API: outside it, a person is their code. */
    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.RANDOM)
    private UUID id;

    @Column(nullable = false, unique = true, updatable = false, length = 8)
    private String code;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String name;

    @Column(name = "name_key", nullable = false)
    private String nameKey;

    private String about;

    @Column(name = "picture_version", nullable = false)
    private int pictureVersion;

    @Column(name = "banner_version", nullable = false)
    private int bannerVersion;

    /** The banner's colours, as JSON (checked by the profile's rules first), or null. */
    @Column(name = "banner_colours")
    private String bannerColours;

    /** What the banner shows: "image", "colours", or null (the picture if any, else generated). */
    @Column(name = "banner_shows")
    private String bannerShows;

    /** The desktop app shows the banner in pixels. */
    @Column(name = "banner_pixels", nullable = false)
    private boolean bannerPixels;

    @Column(name = "avatar_url")
    private String avatarUrl;

    @Column(name = "google_subject", unique = true)
    private String googleSubject;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private UserStatus status = UserStatus.NONE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    /** When they finished "Set up your profile" (workspace spec 0296), or null while it's still to do. */
    @Column(name = "set_up_at")
    private Instant setUpAt;

    /** Whether others may read and leave comments on this person's profile (on by default). */
    @Column(name = "comments_on", nullable = false)
    private boolean commentsOn = true;

    protected User() {
        // required by JPA
    }

    public User(String email, String name, String avatarUrl, String code) {
        this.email = normalizeEmail(email);
        this.avatarUrl = avatarUrl;
        this.code = code;
        rename(name);
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public String getAbout() { return about; }
    public int getPictureVersion() { return pictureVersion; }
    public int getBannerVersion() { return bannerVersion; }
    public String getBannerColours() { return bannerColours; }
    public String getBannerShows() { return bannerShows; }
    public boolean isBannerPixels() { return bannerPixels; }
    public String getEmail() { return email; }
    public String getName() { return name; }
    public String getAvatarUrl() { return avatarUrl; }
    public String getGoogleSubject() { return googleSubject; }
    public UserStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public boolean isCommentsOn() { return commentsOn; }
    /** Whether "Set up your profile" is behind them. */
    public boolean isSetUp() { return setUpAt != null; }

    /** "Set up your profile" is done, at that moment: it's never shown again. */
    public void finishSetUp(Instant at) {
        this.setUpAt = at;
    }

    /** Google's picture, kept for the admin page; the person's own picture is their profile's. */
    public void updateGooglePicture(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    /** The name is checked by the profile's rules before it gets here. */
    public void rename(String name) {
        this.name = name;
        this.nameKey = NameKeys.of(name);
    }

    public void describe(String about) {
        this.about = about;
    }

    public void pictureVersion(int version) {
        this.pictureVersion = version;
    }

    public void bannerVersion(int version) {
        this.bannerVersion = version;
    }

    /** The banner's colours (checked JSON, or null) and what it shows (checked, or null). */
    public void bannerLook(String colours, String shows) {
        this.bannerColours = colours;
        this.bannerShows = shows;
    }

    public void bannerPixels(boolean on) {
        this.bannerPixels = on;
    }

    public void linkGoogleAccount(String googleSubject) {
        this.googleSubject = googleSubject;
    }

    public void changeStatus(UserStatus status) {
        this.status = status;
    }

    public void turnComments(boolean on) {
        this.commentsOn = on;
    }
}
