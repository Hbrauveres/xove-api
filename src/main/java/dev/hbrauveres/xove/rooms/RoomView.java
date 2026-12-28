package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.inside.LiveRooms;

/**
 * A room, as one of its members sees it.
 *
 * @param picture  its address, or null
 * @param role     what I am in it
 * @param favorite whether I marked it; nobody else knows
 * @param asking   whether people can ask to join
 * @param people   how many people are in it now
 * @param live     whether someone in it is sharing
 */
public record RoomView(String code, String name, String picture, Role role, boolean favorite, boolean asking,
                       int people, boolean live) {

    static RoomView of(Room room, Role role, boolean favorite, LiveRooms.Outside now) {
        return new RoomView(room.getCode(), room.getName(), room.picture(), role, favorite, room.isAsking(),
                now.people(), now.live());
    }
}
