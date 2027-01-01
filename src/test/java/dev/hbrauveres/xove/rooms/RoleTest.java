package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Who may act on whom in a room (workspace ADR-0164). */
class RoleTest {

    @Test
    void theOwnerActsOnAnyoneAModeratorOnMembersAndAMemberOnNobody() {
        assertThat(Role.values()).allMatch(Role.OWNER::mayActOn);
        assertThat(Arrays.stream(Role.values()).filter(Role.MODERATOR::mayActOn)).containsExactly(Role.MEMBER);
        assertThat(Role.values()).noneMatch(Role.MEMBER::mayActOn);
    }
}
