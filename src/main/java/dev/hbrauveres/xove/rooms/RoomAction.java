package dev.hbrauveres.xove.rooms;

import java.util.EnumSet;
import java.util.Set;

/**
 * What can be done in a room, and which roles may (workspace ADR-0164): the only place that says it.
 * Someone who isn't in the room may do nothing, and isn't told that it exists.
 */
enum RoomAction {
    SEE(Role.OWNER, Role.MODERATOR, Role.MEMBER),
    /** For good. The owner hands the room over, or deletes it. */
    LEAVE(Role.MODERATOR, Role.MEMBER),
    /** Making and revoking invites, and answering who asks to join. */
    INVITE(Role.OWNER, Role.MODERATOR),
    CHANGE(Role.OWNER),
    GIVE_ROLES(Role.OWNER),
    REMOVE_MEMBER(Role.OWNER),
    HAND_OVER(Role.OWNER),
    /** These three on someone the role may act on: {@link #mayActOn}. */
    DISCONNECT(Role.OWNER, Role.MODERATOR),
    TIME_OUT(Role.OWNER, Role.MODERATOR),
    /** Also unbanning, and seeing who is banned or timed out. */
    BAN(Role.OWNER, Role.MODERATOR),
    DELETE(Role.OWNER);

    private final Set<Role> roles;

    RoomAction(Role first, Role... others) {
        this.roles = EnumSet.of(first, others);
    }

    boolean allowedTo(Role role) {
        return roles.contains(role);
    }

    /** Who acts on whom: the owner on anyone, a moderator on members. Never on oneself, which no role says. */
    static boolean mayActOn(Role mine, Role theirs) {
        return mine == Role.OWNER || (mine == Role.MODERATOR && theirs == Role.MEMBER);
    }
}
