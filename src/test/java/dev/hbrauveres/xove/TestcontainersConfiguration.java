package dev.hbrauveres.xove;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"));
    }

    /** The events' broker, the same image as the servers' (xove-ops/kafka/compose.yaml). */
    @Bean
    @ServiceConnection
    KafkaContainer kafkaContainer() {
        return new KafkaContainer(DockerImageName.parse("apache/kafka:4.4.0"));
    }

    /**
     * When the tests end, several contexts close after their broker is gone: their Kafka clients would
     * wait up to a minute each for it. In the tests, they give up after 2 seconds.
     */
    @Bean
    DynamicPropertyRegistrar kafkaGivesUpQuickly() {
        return registry -> {
            registry.add("spring.kafka.properties.default.api.timeout.ms", () -> "2000");
            // The admin client refuses a default.api.timeout.ms under its request timeout (30 s).
            registry.add("spring.kafka.admin.properties.request.timeout.ms", () -> "2000");
            registry.add("spring.kafka.producer.properties.max.block.ms", () -> "2000");
            registry.add("spring.kafka.admin.close-timeout", () -> "2s");
        };
    }
}
