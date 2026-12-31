package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.inside.LiveRooms;

/**
 * A room, as one of its members sees it.
 *
 * @param picture  its address, or null
 * @param role     what I am in it
 * @param favorite whether I marked it; nobody else knows
 * @param asking   whether people can ask to join
 * @param voice    who may speak in it
 * @param asks     how many people wait to be let in; 0 for someone who can't answer them
 * @param people   how many people are in it now
 * @param live     whether someone in it is sharing
 */
public record RoomView(String code, String name, String picture, Role role, boolean favorite, boolean asking,
                       Voice voice, int asks, int people, boolean live) {

    static RoomView of(Room room, Role role, boolean favorite, int asks, LiveRooms.Outside now) {
        return new RoomView(room.getCode(), room.getName(), room.picture(), role, favorite, room.isAsking(),
                room.getVoice(), asks, now.people(), now.live());
    }
}
