package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.utils.ContainerTestUtils;

/** An event goes through a real Kafka and comes back to this copy only (ADR-0123). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, EventFlowTest.Captured.class})
class EventFlowTest {

    static final Duration KAFKA = Duration.ofSeconds(20);

    @TestConfiguration(proxyBeanMethods = false)
    static class Captured {
        @Bean
        @Primary
        CapturedEvents capturedEvents() {
            return new CapturedEvents();
        }
    }

    @Autowired EventPublisher publisher;
    @Autowired CapturedEvents captured;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired KafkaListenerEndpointRegistry listeners;

    @BeforeEach
    void listening() {
        ContainerTestUtils.waitForAssignment(listeners.getListenerContainer("xove-events"), 1);
        captured.clear();
    }

    @Test
    void anEventComesBackWithItsNameAudienceAndFields() {
        publisher.publish(new XoveEvent.StreamEnded("K7Q4M2XP", "screen"));

        await().atMost(KAFKA).until(() -> !captured.ofType("stream.ended").isEmpty());
        Delivered event = captured.ofType("stream.ended").getFirst();
        assertThat(event.audience()).isEqualTo(Audience.members().on(Program.WEB));
        assertThat(event.data()).contains("\"code\":\"K7Q4M2XP\"").contains("\"kind\":\"screen\"");
    }

    @Test
    void eventsComeBackInTheOrderTheyWerePublished() {
        for (int i = 0; i < 20; i++) {
            publisher.publish(new XoveEvent.SeatsUpdated(20, i, 0));
        }

        await().atMost(KAFKA).until(() -> captured.ofType("seats.updated").size() == 20);
        assertThat(captured.ofType("seats.updated")).extracting(Delivered::data)
                .allSatisfy(d -> assertThat(d).contains("\"total\":20"))
                .map(d -> d.replaceAll(".*\"taken\":(\\d+).*", "$1"))
                .containsExactly("0", "1", "2", "3", "4", "5", "6", "7", "8", "9",
                        "10", "11", "12", "13", "14", "15", "16", "17", "18", "19");
    }

    @Test
    void anotherCopysEventsAreNotForwarded() {
        ProducerRecord<String, String> theirs = new ProducerRecord<>(EventsConfig.TOPIC, "MEMBERS",
                "{\"type\":\"stream.ended\",\"audience\":{\"kind\":\"MEMBERS\"},\"data\":{\"code\":\"THEIRS00\"}}");
        theirs.headers().add(EventsCopy.HEADER, "the-other-copy".getBytes(StandardCharsets.UTF_8));
        kafka.send(theirs);
        publisher.publish(new XoveEvent.StreamEnded("MINE0000", "camera"));

        // Ours is published after theirs, on the same partition: once ours is here, theirs was read.
        await().atMost(KAFKA).until(() -> !captured.ofType("stream.ended").isEmpty());
        assertThat(captured.all()).extracting(Delivered::data).noneMatch(d -> d.contains("THEIRS00"));
    }

    @Test
    void anAudienceOfOnePersonKeepsTheirCode() {
        publisher.publish(new XoveEvent.AccessUpdated("K7Q4M2XP", dev.hbrauveres.xove.user.UserStatus.MEMBER));

        await().atMost(KAFKA).until(() -> !captured.ofType("access.updated").isEmpty());
        Delivered event = captured.ofType("access.updated").getFirst();
        assertThat(event.audience()).isEqualTo(Audience.person("K7Q4M2XP"));
        assertThat(event.data()).isEqualTo("{\"status\":\"MEMBER\"}");
    }
}
