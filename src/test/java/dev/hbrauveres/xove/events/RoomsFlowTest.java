package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.utils.ContainerTestUtils;

/** A change of a room, saved, reaches the open apps of the people in it as the room is then (workspace spec 0169). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RoomsFlowTest {

    static final Duration KAFKA = Duration.ofSeconds(20);

    @Autowired EventHub hub;
    @Autowired EventPublisher publisher;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate db;
    @Autowired KafkaListenerEndpointRegistry listeners;

    final String room = code();
    User ana;
    User bia;

    /** What a tab was sent. */
    static final class Heard implements TabOutput {
        final List<String> lines = new CopyOnWriteArrayList<>();

        @Override
        public void event(String name, String data) {
            lines.add(name + " " + data);
        }

        @Override
        public void comment(String text) {
        }

        @Override
        public void close() {
        }

        /** Not today's room, which every tab still hears. */
        List<String> ofRooms() {
            return lines.stream().filter(l -> l.startsWith("room.") || l.startsWith("members.")).toList();
        }
    }

    @BeforeEach
    void aRoomOfTwo() {
        ContainerTestUtils.waitForAssignment(listeners.getListenerContainer("xove-events"), 1);
        ana = member("Ana");
        bia = member("Bia");
        UUID id = UUID.randomUUID();
        db.update("insert into rooms (id, code, name, asking, created_at) values (?, ?, 'Antes', false, now())", id, room);
        put(id, ana, "OWNER");
        put(id, bia, "MEMBER");
    }

    @AfterEach
    void closeEveryTab() {
        hub.stop();
        hub.start();
    }

    @Test
    void eachHearsTheRoomAsItIsWhenItReachesThemAndWhoIsOutHearsItsGone() {
        Heard anas = new Heard();
        Heard bias = new Heard();
        hub.open(ana.getCode(), Program.APP, anas);
        hub.open(bia.getCode(), Program.APP, bias);
        assertThat(anas.lines).first().asString().startsWith("snapshot").contains("Antes");

        // Two changes, and the older one told last, as two requests at once can.
        db.update("update rooms set name = 'Depois', description = 'Filmes', voice = 'NOBODY' where code = ?", room);
        db.update("delete from room_members where user_id = ?", bia.getId());
        List<String> both = List.of(ana.getCode(), bia.getCode());
        publisher.publish(new XoveEvent.RoomChanged(room, both, true));
        publisher.publish(new XoveEvent.RoomChanged(room, both, false));

        await().atMost(KAFKA).until(() -> anas.ofRooms().size() == 3 && bias.ofRooms().size() == 2);
        String now = "room.updated {\"room\":{\"code\":\"" + room + "\",\"name\":\"Depois\",\"picture\":null,"
                + "\"role\":\"OWNER\",\"favorite\":false,\"asking\":false,\"voice\":\"nobody\","
                + "\"asks\":0,\"people\":0,\"live\":false,\"description\":\"Filmes\",\"here\":[],\"streams\":[]}}";
        assertThat(anas.ofRooms()).containsExactly(now, "members.changed {\"code\":\"" + room + "\"}", now);
        assertThat(bias.ofRooms()).containsOnly("room.gone {\"code\":\"" + room + "\"}");
    }

    private void put(UUID id, User person, String role) {
        db.update("insert into room_members (room_id, user_id, role, since) values (?, ?, ?, now())", id, person.getId(), role);
    }

    private User member(String name) {
        String s = UUID.randomUUID().toString();
        User user = userService.recordGoogleLogin("sub-" + s, s + "@example.com", name, null);
        user.changeStatus(UserStatus.MEMBER);
        return users.saveAndFlush(user);
    }

    /** Of this test's own: the digits of a random id are all in a code's alphabet. */
    private static String code() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
    }
}
