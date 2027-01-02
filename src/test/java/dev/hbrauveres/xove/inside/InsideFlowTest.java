package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventHub;
import dev.hbrauveres.xove.events.Program;
import dev.hbrauveres.xove.events.TabOutput;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import dev.hbrauveres.xove.user.User;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.utils.ContainerTestUtils;

/** A room seen from everywhere at once, through Kafka: from inside, from outside, by no member, and by the web. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
class InsideFlowTest {

    static final Duration KAFKA = Duration.ofSeconds(20);

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired EventHub hub;
    @Autowired KafkaListenerEndpointRegistry listeners;

    User ana;
    User bia;
    User outsider;
    String sofa;

    /** What a stream was sent. */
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

        boolean has(String... parts) {
            return lines.stream().anyMatch(line -> List.of(parts).stream().allMatch(line::contains));
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        ContainerTestUtils.waitForAssignment(listeners.getListenerContainer("xove-events"), 1);
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
        outsider = people.member("Outsider");
    }

    @AfterEach
    void closeEveryStream() {
        hub.stop();
        hub.start();
    }

    @Test
    void whoIsInsideHearsItAllAMemberHearsWhoIsInAndNobodyElseHearsIt() throws Exception {
        Heard inside = open(ana, Program.APP);
        Heard outside = open(bia, Program.APP);
        calls.room(outsider, "Outra sala");
        Heard noMember = open(outsider, Program.APP);
        Heard web = open(bia, Program.WEB);

        calls.post(ana, "/" + sofa + "/enter", null);
        calls.post(ana, "/" + sofa + "/streams", "{\"kind\":\"screen\",\"participantSid\":\"PA_1\",\"trackSid\":\"TR_1\"}");

        // The last thing told: whoever would hear any of it has heard it by then.
        await().atMost(KAFKA).until(() -> outside.has("room.now", sofa, "\"people\":1", "\"live\":true"));
        await().atMost(KAFKA).until(() -> inside.has("snapshot", "\"inside\":{\"room\":\"" + sofa + "\"", "\"status\":\"in\""));
        assertThat(inside.has("stream.updated", "\"room\":\"" + sofa + "\"", ana.getCode())
                || inside.has("snapshot", "\"kind\":\"screen\"")).isTrue();
        assertThat(outside.has("room.now", "\"here\":[{\"code\":\"" + ana.getCode() + "\",\"name\":\"Ana\",\"picture\":null}]",
                "\"streams\":[{\"code\":\"" + ana.getCode() + "\",\"kind\":\"screen\",\"preview\":true}]")).isTrue();
        assertThat(outside.lines).noneMatch(line -> line.startsWith("stream.") || line.startsWith("person.") || line.startsWith("seat"));
        assertThat(noMember.lines).noneMatch(line -> line.contains(sofa) || line.contains(ana.getCode()));
        assertThat(web.lines).noneMatch(line -> line.contains(sofa) || line.contains(ana.getCode()));
    }

    @Test
    void whoIsTakenOutHearsTheRoomIsGoneAndNothingMoreOfIt() throws Exception {
        Heard bias = open(bia, Program.APP);
        calls.post(bia, "/" + sofa + "/enter", null);
        await().atMost(KAFKA).until(() -> bias.has("snapshot", "\"inside\":{\"room\":\"" + sofa + "\""));

        calls.delete(ana, "/" + sofa + "/members/" + bia.getCode());
        await().atMost(KAFKA).until(() -> bias.has("room.gone", sofa));
        await().atMost(KAFKA).until(() -> bias.has("seat.updated", sofa, "\"status\":\"out\""));
        int before = bias.lines.size();

        Heard anas = open(ana, Program.APP);
        calls.post(ana, "/" + sofa + "/enter", null);
        // Told after her seat, to every member: Bia would have heard it by then.
        await().atMost(KAFKA).until(() -> anas.has("room.now", sofa, "\"people\":1"));

        assertThat(bias.lines.subList(before, bias.lines.size())).noneMatch(line -> line.contains(sofa));
    }

    private Heard open(User person, Program program) {
        Heard heard = new Heard();
        hub.open(person.getCode(), program, heard);
        return heard;
    }
}
