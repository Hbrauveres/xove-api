package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Who may act on whom in a room (workspace ADR-0164). */
class RoleTest {

    @Test
    void theOwnerActsOnAnyoneAModeratorOnMembersAndAMemberOnNobody() {
        assertThat(Role.values()).allMatch(theirs -> RoomAction.mayActOn(Role.OWNER, theirs));
        assertThat(Arrays.stream(Role.values()).filter(theirs -> RoomAction.mayActOn(Role.MODERATOR, theirs)))
                .containsExactly(Role.MEMBER);
        assertThat(Role.values()).noneMatch(theirs -> RoomAction.mayActOn(Role.MEMBER, theirs));
    }
}
