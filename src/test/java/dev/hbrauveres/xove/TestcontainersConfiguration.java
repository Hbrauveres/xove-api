package dev.hbrauveres.xove;

import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import java.util.List;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Each app started for a test gets an empty database of its own, in the run's one Postgres ({@link SharedContainers}).
 * They share the events' topic, as two copies of the API do during a deploy: each hears only its own events.
 * What tests would otherwise set one by one is here, so that more of them share an app.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({RoomPeople.class, RoomCalls.class})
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

    /** Who administers Xovê, in every test: nobody else's address is this one. */
    @Bean
    DynamicPropertyRegistrar anAdmin() {
        return registry -> registry.add("xove.admin-emails", () -> "admin@example.com");
    }
}
