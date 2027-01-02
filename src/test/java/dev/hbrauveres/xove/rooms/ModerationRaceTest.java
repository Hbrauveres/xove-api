package dev.hbrauveres.xove.rooms;

import static dev.hbrauveres.xove.rooms.AtOnce.atOnce;
import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.inside.LiveRooms;
import dev.hbrauveres.xove.user.User;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** What's done about someone at the same moment as something else. Nothing is rolled back: everyone is only this test's. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
class ModerationRaceTest {

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired RoomService rooms;
    @Autowired RoomInvites invites;
    @Autowired Moderation moderation;
    @Autowired LiveRooms live;
    @MockitoSpyBean EventPublisher events;

    User ana;
    User bia;
    User caio;
    String room;

    @BeforeEach
    void setUp() {
        ana = people.member("Ana");
        room = rooms.create(ana, "Corrida", false).code();
        bia = people.in(room, "Bia", Role.MODERATOR, 10);
        caio = people.in(room, "Caio", Role.MEMBER, 5);
    }

    @RepeatedTest(5)
    void ofTwoBansOneIsMadeAndNeitherFails() throws Exception {
        long done = atOnce(() -> ban(ana, caio), () -> ban(bia, caio));

        assertThat(done).isEqualTo(2);
        assertThat(moderation.of(ana, room).bans()).hasSize(1);
    }

    @RepeatedTest(5)
    void twoTimeOutsLeaveOne() throws Exception {
        long done = atOnce(() -> timeOut(ana, caio, 600), () -> timeOut(bia, caio, 1200));

        assertThat(done).isEqualTo(2);
        assertThat(moderation.of(ana, room).timeOuts()).hasSize(1);
    }

    @RepeatedTest(5)
    void whoIsBannedWhileGoingInIsOut() throws Exception {
        atOnce(() -> calls.post(caio, "/" + room + "/enter", null), () -> ban(bia, caio));

        assertThat(live.isInside(room, caio.getCode())).isFalse();
        assertThat(rooms.mine(caio)).isEmpty();
    }

    /** Taken out first, with an invite in hand: used or not, they aren't in the room in the end. */
    @RepeatedTest(5)
    void anInviteUsedWhileBannedBringsNobodyBack() throws Exception {
        String invite = invites.make(ana, room, RoomInvites.Lasts.HOUR).code();

        atOnce(() -> invites.use(caio, invite), () -> ban(ana, caio));

        assertThat(rooms.mine(caio)).isEmpty();
        assertThat(moderation.of(ana, room).bans()).hasSize(1);
    }

    /** Either the time-out was first, and the new role ended it; or it came too late for a moderator to give. */
    @RepeatedTest(5)
    void whoBecomesAModeratorWhileTimedOutByAnotherIsntTimedOut() throws Exception {
        atOnce(() -> rooms.give(ana, room, caio.getCode(), Role.MODERATOR), () -> timeOut(bia, caio, 600));

        assertThat(rooms.mine(caio).getFirst().role()).isEqualTo(Role.MODERATOR);
        assertThat(rooms.mine(caio).getFirst().timeOut()).isNull();
    }

    private Object ban(User me, User person) {
        moderation.ban(me, room, person.getCode(), null, false);
        return null;
    }

    private Object timeOut(User me, User person, int seconds) {
        moderation.timeOut(me, room, person.getCode(), Instant.now().plus(Duration.ofSeconds(seconds)), null);
        return null;
    }
}
