package dev.hbrauveres.xove.rooms;

/**
 * A room two people are in, for one of them (workspace #436).
 *
 * @param role the other one's
 */
public record SharedRoom(String code, String name, String picture, Role role) {
}
