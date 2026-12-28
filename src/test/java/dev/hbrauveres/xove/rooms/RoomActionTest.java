package dev.hbrauveres.xove.rooms;

import static dev.hbrauveres.xove.rooms.Role.MEMBER;
import static dev.hbrauveres.xove.rooms.Role.MODERATOR;
import static dev.hbrauveres.xove.rooms.Role.OWNER;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Who may do what in a room: the table of the workspace's ADR-0164, as far as it's built. */
class RoomActionTest {

    static final Map<RoomAction, Set<Role>> DECIDED = new EnumMap<>(Map.of(
            RoomAction.SEE, Set.of(OWNER, MODERATOR, MEMBER),
            RoomAction.LEAVE, Set.of(MODERATOR, MEMBER),
            RoomAction.INVITE, Set.of(OWNER, MODERATOR),
            RoomAction.CHANGE, Set.of(OWNER),
            RoomAction.GIVE_ROLES, Set.of(OWNER),
            RoomAction.REMOVE_MEMBER, Set.of(OWNER),
            RoomAction.HAND_OVER, Set.of(OWNER),
            RoomAction.DELETE, Set.of(OWNER)));

    @Test
    void eachRoleMayDoWhatWasDecidedAndNothingElse() {
        Map<RoomAction, Set<Role>> inCode = Arrays.stream(RoomAction.values()).collect(Collectors.toMap(a -> a,
                a -> Arrays.stream(Role.values()).filter(a::allowedTo).collect(Collectors.toSet())));

        assertThat(inCode).isEqualTo(DECIDED);
    }
}
