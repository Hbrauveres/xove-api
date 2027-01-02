package dev.hbrauveres.xove.events;

/**
 * The last time someone chose to go into or out of a room people create.
 *
 * @param at the moment, by this API: every move is later than the one before it
 * @param by which of their apps asked for it, as it calls itself; null for one that doesn't say
 * @param disconnected whether someone put them out of where that had brought them
 * @param byAdmin whether that was one of Xovê's admins, and not who looks after the room
 */
public record LastMove(long at, String by, boolean disconnected, boolean byAdmin) {
}
