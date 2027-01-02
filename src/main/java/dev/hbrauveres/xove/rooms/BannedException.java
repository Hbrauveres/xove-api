package dev.hbrauveres.xove.rooms;

/** They're banned from this room, and nothing was done. Its message, which may be logged, has no reason. */
public class BannedException extends RuntimeException {

    /** What someone banned is told of it. {@code reason}: in a moderator's words, or null. */
    public record Banned(RoomSeen room, String reason) {
    }

    /** A room, as someone who isn't in it sees it. {@code picture}: its address for them, or null. */
    public record RoomSeen(String name, String picture) {
    }

    private final transient Banned banned;

    BannedException(Banned banned) {
        super("You're banned from this room.");
        this.banned = banned;
    }

    public Banned banned() {
        return banned;
    }
}
