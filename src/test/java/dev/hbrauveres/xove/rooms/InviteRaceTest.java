package dev.hbrauveres.xove.rooms;

import static dev.hbrauveres.xove.rooms.AtOnce.atOnce;
import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** An invite, when two things happen to it at the same moment. Nothing here is rolled back: everyone is only this test's. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
class InviteRaceTest {

    @Autowired RoomPeople people;
    @Autowired RoomService rooms;
    @Autowired RoomInvites invites;
    @Autowired AccessService access;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @MockitoSpyBean EventPublisher events;

    User ana;
    User bia;
    String room;
    RoomInvites.InviteView invite;

    @BeforeEach
    void setUp() {
        ana = people.member("Ana");
        bia = people.member("Bia");
        room = rooms.create(ana, "Corrida", false).code();
        invite = invites.make(ana, room, RoomInvites.Lasts.HOUR);
    }

    @RepeatedTest(5)
    void ofTwoPeopleExactlyOneGetsIn() throws Exception {
        User caio = people.member("Caio");

        long done = atOnce(() -> invites.use(bia, invite.code()), () -> invites.use(caio, invite.code()));

        assertThat(done).isEqualTo(1);
        assertThat(rooms.mine(bia).size() + rooms.mine(caio).size()).isEqualTo(1);
    }

    @RepeatedTest(5)
    void revokedWhileItsUsedOnlyOneOfTheTwoHappens() throws Exception {
        long done = atOnce(() -> invites.use(bia, invite.code()), () -> {
            invites.revoke(ana, room, invite.id());
            return null;
        });

        assertThat(done).isEqualTo(1);
        assertThat(invites.of(ana, room).getFirst().state()).isEqualTo(rooms.mine(bia).isEmpty() ? "REVOKED" : "USED");
    }

    @RepeatedTest(5)
    void approvedAndDeclinedOnlyOneCounts() throws Exception {
        User nina = people.stranger("Nina");
        User admin = userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
        access.requestAccess(nina, null, invite.code());

        long done = atOnce(() -> {
            access.approve(nina.getCode(), admin);
            return null;
        }, () -> {
            access.decline(nina.getCode(), admin);
            return null;
        });

        assertThat(done).isEqualTo(1);
        boolean member = users.findById(nina.getId()).orElseThrow().getStatus() == UserStatus.MEMBER;
        assertThat(rooms.mine(nina)).hasSize(member ? 1 : 0);
    }

    @RepeatedTest(3)
    void aRequestSentTwiceIsMadeOnce() throws Exception {
        User nina = people.stranger("Nina");

        assertThat(atOnce(() -> asks(nina), () -> asks(nina))).isEqualTo(1);
    }

    @RepeatedTest(5)
    void whoIsRemovedFromXoveWhileUsingItIsInNoRoom() throws Exception {
        User admin = userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);

        atOnce(() -> invites.use(bia, invite.code()), () -> {
            access.removeMember(bia.getCode(), admin);
            return null;
        });

        assertThat(rooms.mine(bia)).isEmpty();
    }

    private Object asks(User who) {
        access.requestAccess(who, null, invite.code());
        return null;
    }
}
