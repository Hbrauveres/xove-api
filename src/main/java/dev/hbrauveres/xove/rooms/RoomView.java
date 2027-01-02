package dev.hbrauveres.xove.rooms;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.hbrauveres.xove.stream.WhoIsIn;
import java.util.List;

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
 * @param description what it's for, in its owner's words, or null
 * @param here     who those people are, the first to arrive first
 * @param streams  each live screen or camera, by its person's code, the oldest first
 * @param timeOut  mine, while it lasts; else it isn't there
 * @param admin    true for one of Xovê's admins, who may do more in it than their role says; else it isn't there
 * @param restriction what the whole room can't do for now, with why; else it isn't there
 */
public record RoomView(String code, String name, String picture, Role role, boolean favorite, boolean asking,
                       Voice voice, int asks, int people, boolean live, String description, List<WhoIsIn.Face> here,
                       List<WhoIsIn.Share> streams, @JsonInclude(JsonInclude.Include.NON_NULL) TimeOut timeOut,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Boolean admin,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Restriction restriction) {

    static RoomView of(Room room, Role role, boolean favorite, int asks, WhoIsIn now, TimeOut timeOut,
                       boolean admin, Restriction restriction) {
        return new RoomView(room.getCode(), room.getName(), room.picture(), role, favorite, room.isAsking(),
                room.getVoice(), asks, now.people(), now.live(), room.getDescription(), now.here(), now.streams(), timeOut,
                admin ? true : null, restriction);
    }
}
