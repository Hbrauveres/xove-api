package dev.hbrauveres.xove.events;

import java.time.Duration;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * The events' topic, this copy's name, and the scheduler for what happens at a set time (the room's
 * deadlines, the streams' heartbeat) (workspace spec 0282, ADR-0123).
 */
@Configuration(proxyBeanMethods = false)
public class EventsConfig {

    /** Every event, in one order: one partition. */
    public static final String TOPIC = "xove.events";
    /** Live state only: an hour is plenty, and each tab's snapshot rebuilds the rest. */
    static final Duration KEPT = Duration.ofHours(1);

    /** Created when the API starts (the broker creates nothing by itself). */
    @Bean
    NewTopic eventsTopic() {
        return TopicBuilder.name(TOPIC).partitions(1).replicas(1)
                .config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(KEPT.toMillis()))
                .build();
    }

    @Bean
    EventsCopy eventsCopy() {
        return new EventsCopy(UUID.randomUUID().toString());
    }

    /** One thread: the room's deadlines and the heartbeat are short and rare. */
    @Bean(destroyMethod = "shutdown")
    ThreadPoolTaskScheduler eventsScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("xove-events-");
        scheduler.initialize();
        return scheduler;
    }
}
