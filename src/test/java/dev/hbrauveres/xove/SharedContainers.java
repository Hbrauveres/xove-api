package dev.hbrauveres.xove;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One Postgres and one Kafka for the whole test run, started by the first test that needs them. Testcontainers
 * takes them away once the run is over, after every app started for a test has closed.
 */
public final class SharedContainers {

    /** Each app started for a test keeps up to 10 connections while it's cached. */
    private static final int CONNECTIONS = 500;

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
            .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=" + CONNECTIONS);
    /** The events' broker, the same image as the servers' (xove-ops/kafka/compose.yaml). */
    private static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:4.4.0"));

    static {
        Startables.deepStart(POSTGRES, KAFKA).join();
    }

    private SharedContainers() {
    }

    /** The address of a new, empty database. */
    public static String newDatabase() {
        String name = "test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection admin = connect(POSTGRES.getJdbcUrl())) {
            admin.createStatement().execute("create database " + name);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return POSTGRES.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1");
    }

    public static Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url, user(), password());
    }

    public static String user() {
        return POSTGRES.getUsername();
    }

    public static String password() {
        return POSTGRES.getPassword();
    }

    static String kafka() {
        return KAFKA.getBootstrapServers();
    }
}
