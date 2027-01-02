package dev.hbrauveres.xove.rooms;

import java.util.EnumSet;
import java.util.Set;

/**
 * What can be done in a room, and which roles may (workspace ADR-0164, ADR-0174): the only place that says it.
 * Someone who isn't in the room may do nothing, and isn't told that it exists.
 */
enum RoomAction {
    SEE(Role.OWNER, Role.MODERATOR, Role.MEMBER),
    /** For good. The owner hands the room over, or deletes it. */
    LEAVE(Role.MODERATOR, Role.MEMBER),
    /** Making and revoking invites, and answering who asks to join. */
    INVITE(Role.OWNER, Role.MODERATOR),
    /** Its picture, its description, whether people can ask to join and who speaks; its name is {@link #RENAME}. */
    CHANGE(Role.OWNER, Role.MODERATOR),
    RENAME(Role.OWNER),
    GIVE_ROLES(Role.OWNER),
    /** On someone the role may act on: {@link #mayActOn}. */
    REMOVE_MEMBER(Role.OWNER, Role.MODERATOR),
    HAND_OVER(Role.OWNER),
    /** From here to BAN, on someone the role may act on too. */
    DISCONNECT(true, Role.OWNER, Role.MODERATOR),
    STOP_STREAMS(true, Role.OWNER, Role.MODERATOR),
    /** A microphone, or a stream's sound. Its person may turn it on again. */
    MUTE(Role.OWNER, Role.MODERATOR),
    TIME_OUT(Role.OWNER, Role.MODERATOR),
    /** Also unbanning, and seeing who is banned or timed out. */
    BAN(Role.OWNER, Role.MODERATOR),
    DELETE(Role.OWNER);

    private final Set<Role> roles;
    /** Also for Xovê's admins, in a room they're in, whatever their role there. */
    private final boolean admins;

    RoomAction(Role first, Role... others) {
        this(false, first, others);
    }

    RoomAction(boolean admins, Role first, Role... others) {
        this.admins = admins;
        this.roles = EnumSet.of(first, others);
    }

    boolean allowedTo(Role role) {
        return roles.contains(role);
    }

    boolean allowedTo(Role role, boolean admin) {
        return allowedTo(role) || (admins && admin);
    }

    /** Whether someone may do this to someone: as {@link #mayActOn(Role, Role)}, and an admin to anyone. */
    boolean allowedOn(Role mine, boolean admin, Role theirs) {
        return (admins && admin) || (allowedTo(mine) && mayActOn(mine, theirs));
    }

    /** Who acts on whom: the owner on anyone, a moderator on members. Never on oneself, which no role says. */
    static boolean mayActOn(Role mine, Role theirs) {
        return mine == Role.OWNER || (mine == Role.MODERATOR && theirs == Role.MEMBER);
    }
}
