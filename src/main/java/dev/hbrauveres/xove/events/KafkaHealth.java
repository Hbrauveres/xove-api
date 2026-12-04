package dev.hbrauveres.xove.events;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.DescribeClusterOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Component;

/**
 * The API is healthy only while it reaches its environment's Kafka (workspace spec 0282): without it,
 * no change reaches the open tabs, so a deploy must not switch to a copy that can't. It asks the
 * broker who it is, giving up after 3 seconds.
 */
@Component("kafka")
public class KafkaHealth extends AbstractHealthIndicator implements AutoCloseable {

    static final Duration WAIT = Duration.ofSeconds(3);

    private final AdminClient admin;

    @Autowired
    public KafkaHealth(KafkaAdmin kafkaAdmin) {
        this(kafkaAdmin.getConfigurationProperties());
    }

    KafkaHealth(Map<String, Object> config) {
        super("Kafka health check failed");
        Map<String, Object> settings = new java.util.HashMap<>(config);
        settings.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) WAIT.toMillis());
        settings.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, (int) WAIT.toMillis());
        this.admin = AdminClient.create(settings);
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) throws Exception {
        String cluster = admin.describeCluster(new DescribeClusterOptions().timeoutMs((int) WAIT.toMillis()))
                .clusterId().get(WAIT.toMillis() + 500, TimeUnit.MILLISECONDS);
        builder.up().withDetail("cluster", cluster);
    }

    @Override
    public void close() {
        admin.close(Duration.ZERO);
    }
}
