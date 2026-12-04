package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import java.util.Map;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** The health check follows Kafka (workspace spec 0282). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class KafkaHealthTest {

    @Autowired KafkaHealth health;

    @Test
    void upWhileTheBrokerAnswers() {
        assertThat(health.health(false).getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void downWhenNoBrokerAnswers() {
        try (KafkaHealth nowhere = new KafkaHealth(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:1"))) {
            assertThat(nowhere.health(false).getStatus()).isEqualTo(Status.DOWN);
        }
    }
}
