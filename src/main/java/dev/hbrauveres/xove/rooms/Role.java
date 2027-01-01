package dev.hbrauveres.xove.rooms;

/** What someone is in a room: one role each, and one owner per room (workspace ADR-0164). */
public enum Role {
    OWNER,
    MODERATOR,
    MEMBER;

    /** Whether someone with this role may act on another person with that one. */
    boolean mayActOn(Role theirs) {
        return this == OWNER || this == MODERATOR && theirs == MEMBER;
    }
}
