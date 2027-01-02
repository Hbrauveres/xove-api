package dev.hbrauveres.xove;

import java.util.List;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Each app started for a test gets an empty database of its own, in the run's one Postgres ({@link SharedContainers}).
 * They share the events' topic, as two copies of the API do during a deploy: each hears only its own events.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    private record Database(String url) implements JdbcConnectionDetails {
        @Override
        public String getJdbcUrl() {
            return url;
        }

        @Override
        public String getUsername() {
            return SharedContainers.user();
        }

        @Override
        public String getPassword() {
            return SharedContainers.password();
        }
    }

    @Bean
    JdbcConnectionDetails itsOwnDatabase() {
        return new Database(SharedContainers.newDatabase());
    }

    @Bean
    KafkaConnectionDetails theSharedKafka() {
        return () -> List.of(SharedContainers.kafka());
    }
}
