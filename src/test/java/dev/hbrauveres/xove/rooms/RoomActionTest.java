package dev.hbrauveres.xove.rooms;

import static dev.hbrauveres.xove.rooms.Role.MEMBER;
import static dev.hbrauveres.xove.rooms.Role.MODERATOR;
import static dev.hbrauveres.xove.rooms.Role.OWNER;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Who may do what in a room: the table of the workspace's ADR-0164, as far as it's built. */
class RoomActionTest {

    static final Map<RoomAction, Set<Role>> DECIDED = new EnumMap<>(Map.ofEntries(
            entry(RoomAction.SEE, Set.of(OWNER, MODERATOR, MEMBER)),
            entry(RoomAction.LEAVE, Set.of(MODERATOR, MEMBER)),
            entry(RoomAction.INVITE, Set.of(OWNER, MODERATOR)),
            entry(RoomAction.CHANGE, Set.of(OWNER, MODERATOR)),
            entry(RoomAction.RENAME, Set.of(OWNER)),
            entry(RoomAction.GIVE_ROLES, Set.of(OWNER)),
            entry(RoomAction.REMOVE_MEMBER, Set.of(OWNER, MODERATOR)),
            entry(RoomAction.HAND_OVER, Set.of(OWNER)),
            entry(RoomAction.DELETE, Set.of(OWNER)),
            entry(RoomAction.DISCONNECT, Set.of(OWNER, MODERATOR)),
            entry(RoomAction.STOP_STREAMS, Set.of(OWNER, MODERATOR)),
            entry(RoomAction.MUTE, Set.of(OWNER, MODERATOR)),
            entry(RoomAction.TIME_OUT, Set.of(OWNER, MODERATOR)),
            entry(RoomAction.BAN, Set.of(OWNER, MODERATOR))));

    @Test
    void eachRoleMayDoWhatWasDecidedAndNothingElse() {
        Map<RoomAction, Set<Role>> inCode = Arrays.stream(RoomAction.values()).collect(Collectors.toMap(a -> a,
                a -> Arrays.stream(Role.values()).filter(a::allowedTo).collect(Collectors.toSet())));

        assertThat(inCode).isEqualTo(DECIDED);
    }

    @Test
    void anAdminOfXoveAlsoStopsStreamsAndDisconnectsAnyoneAndNothingElse() {
        for (RoomAction action : RoomAction.values()) {
            boolean more = action == RoomAction.STOP_STREAMS || action == RoomAction.DISCONNECT;
            assertThat(action.allowedTo(MEMBER, true)).as("%s", action).isEqualTo(more || DECIDED.get(action).contains(MEMBER));
            assertThat(action.allowedOn(MEMBER, true, OWNER)).as("%s on the owner", action).isEqualTo(more);
            assertThat(action.allowedOn(MODERATOR, false, MODERATOR)).as("%s on another moderator", action).isFalse();
        }
    }
}
