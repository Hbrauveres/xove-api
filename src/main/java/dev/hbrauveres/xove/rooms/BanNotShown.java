package dev.hbrauveres.xove.rooms;

/**
 * A ban that its person's app hasn't shown them yet.
 *
 * @param code   the room's, as in the event that says I'm no longer in it
 * @param room   as someone who isn't in it sees it
 * @param reason in a moderator's words, or null
 */
public record BanNotShown(String code, BannedException.RoomSeen room, String reason) {
}
