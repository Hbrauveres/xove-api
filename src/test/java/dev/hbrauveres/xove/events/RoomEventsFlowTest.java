package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.profile.ProfileService;
import dev.hbrauveres.xove.profile.ProfileUpdate;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.user.PeopleDirectory;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.test.context.TestPropertySource;

/** Each kind of change reaches Kafka as its events, and comes back to this copy (workspace spec 0282). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomEventsFlowTest.Captured.class})
@TestPropertySource(properties = "xove.room.seats=1")
class RoomEventsFlowTest {

    static final Duration KAFKA = Duration.ofSeconds(20);

    @TestConfiguration(proxyBeanMethods = false)
    static class Captured {
        @Bean
        @Primary
        CapturedEvents capturedEvents() {
            return new CapturedEvents();
        }
    }

    @Autowired CapturedEvents captured;
    @Autowired EventPublisher publisher;
    @Autowired KafkaListenerEndpointRegistry listeners;
    @Autowired RoomEvents room;
    @Autowired RoomSeats seats;
    @Autowired PeopleDirectory people;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired AccessService access;
    @Autowired ProfileService profiles;

    @BeforeEach
    void listening() {
        ContainerTestUtils.waitForAssignment(listeners.getListenerContainer("xove-events"), 1);
        seats.clear();
        room.changed();
        // Everything before this one, an earlier test's too, has arrived once it does.
        String mark = "MARK" + suffix();
        publisher.publish(new XoveEvent.StreamEnded(mark, "screen"));
        await().atMost(KAFKA).until(() -> captured.ofType("stream.ended").stream().anyMatch(e -> e.data().contains(mark)));
        captured.clear();
    }

    @Test
    void aTabClosingSchedulesTheEndOfItsSeat() {
        String ana = "ANA" + suffix();
        seats.enter(ana);
        room.connected(ana);
        room.disconnected(ana);

        assertThat(room.scheduledFor()).isPresent();
        await().atMost(KAFKA).until(() -> !captured.ofType("seat.updated").isEmpty());
        assertThat(captured.ofType("seat.updated").getFirst().audience()).isEqualTo(Audience.person(ana).on(Program.WEB));
    }

    @Test
    void leavingTheQueueMovesTheNextUp() {
        String cau = "CAU" + suffix();
        String ana = "ANA" + suffix();
        String bia = "BIA" + suffix();
        seats.enter(cau);
        seats.enter(ana);
        seats.enter(bia);
        room.changed();

        seats.cancel(ana);
        room.changed();

        await().atMost(KAFKA).until(() -> captured.ofType("seat.updated").stream()
                .anyMatch(e -> e.audience().equals(Audience.person(bia).on(Program.WEB)) && e.data().contains("\"place\":1")));
        assertThat(captured.ofType("seat.updated")).anyMatch(e -> e.audience().equals(Audience.person(ana).on(Program.WEB))
                && e.data().contains("\"out\""));
    }

    @Test
    void aRenameIsToldToTheRoomAndTheProfileToMembersAndAdmins() {
        User ana = member();
        people.remember(ana.getCode(), ana.getName(), 0);
        seats.enter(ana.getCode());
        room.changed();
        captured.clear();

        profiles.save(ana, new ProfileUpdate("Ana Clara", null, List.of()));

        await().atMost(KAFKA).until(() -> captured.ofType("profile.changed").size() == 2
                && captured.ofType("person.arrived").stream().anyMatch(e -> e.data().contains("Ana Clara")));
        assertThat(captured.ofType("person.changed").getFirst().data()).contains("\"name\":\"Ana Clara\"");
        assertThat(captured.ofType("profile.changed")).extracting(Delivered::audience)
                .containsExactlyInAnyOrder(Audience.membersNotAdmins(), Audience.admins());
    }

    @Test
    void anApprovalIsToldToThePersonAndTheAdmins() {
        User asking = userService.recordGoogleLogin("sub-" + suffix(), suffix() + "@example.com", "Asking", null);
        access.requestAccess(asking, "hi", null);
        User admin = userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);

        access.approve(asking.getCode(), admin);

        await().atMost(KAFKA).until(() -> !captured.ofType("member.added").isEmpty());
        assertThat(captured.ofType("access.updated")).extracting(Delivered::data)
                .containsExactly("{\"status\":\"PENDING\"}", "{\"status\":\"MEMBER\"}");
        assertThat(captured.ofType("access.requested")).hasSize(1);
        assertThat(captured.ofType("access.decided")).hasSize(1);
    }

    private User member() {
        String s = suffix();
        User user = userService.recordGoogleLogin("sub-" + s, s + "@example.com", "Ana", null);
        user.changeStatus(UserStatus.MEMBER);
        return users.saveAndFlush(user);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 5).toUpperCase();
    }
}
