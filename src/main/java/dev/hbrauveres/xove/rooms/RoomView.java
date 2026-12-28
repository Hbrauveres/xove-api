package dev.hbrauveres.xove.rooms;

/**
 * A room, as one of its members sees it.
 *
 * @param picture  its address, or null
 * @param role     what I am in it
 * @param favorite whether I marked it; nobody else knows
 * @param asking   whether people can ask to join
 */
public record RoomView(String code, String name, String picture, Role role, boolean favorite, boolean asking) {

    static RoomView of(Room room, Role role, boolean favorite) {
        return new RoomView(room.getCode(), room.getName(), room.picture(), role, favorite, room.isAsking());
    }
}
