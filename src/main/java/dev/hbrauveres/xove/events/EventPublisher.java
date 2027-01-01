package dev.hbrauveres.xove.events;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes what happened to Kafka, as one JSON envelope per event ({@code type}, {@code audience},
 * {@code data}), keyed by its audience, with this copy's name in a header. Inside a transaction, only
 * once it's committed: a save that fails tells nobody.
 */
@Component
public class EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(EventPublisher.class);

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final EventsCopy copy;
    private final ObjectProvider<EventSink> sink;

    public EventPublisher(KafkaTemplate<String, String> kafka, JsonMapper json, EventsCopy copy,
                          ObjectProvider<EventSink> sink) {
        this.kafka = kafka;
        this.json = json;
        this.copy = copy;
        this.sink = sink;
    }

    /** After the transaction under way commits, if there is one; else now. */
    public void publish(XoveEvent event) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(event);
                }
            });
        } else {
            send(event);
        }
    }

    /**
     * Now, transaction or not: for what describes the room's memory (seats, streams), which no
     * transaction holds back. Also safe from a commit's own "after commit" step, where a publish that
     * waited for the commit would never be sent.
     */
    public void publishNow(XoveEvent event) {
        send(event);
    }

    /**
     * Straight to this copy's open streams, never through Kafka: for what must be kept nowhere, not even for
     * the while Kafka keeps what it carries. Called on the thread that then writes to those streams.
     */
    public void passOn(XoveEvent event) {
        Delivered delivered = new Delivered(event.type(), event.audience(), json.writeValueAsString(event));
        sink.ifAvailable(s -> s.deliver(delivered));
    }

    private void send(XoveEvent event) {
        String value = json.writeValueAsString(Map.of(
                "type", event.type(),
                "audience", event.audience(),
                "data", event));
        Audience audience = event.audience();
        String key = audience.code() == null ? audience.kind().name() : audience.code();
        ProducerRecord<String, String> record = new ProducerRecord<>(EventsConfig.TOPIC, key, value);
        record.headers().add(EventsCopy.HEADER, copy.id().getBytes(StandardCharsets.UTF_8));
        try {
            kafka.send(record).whenComplete((sent, failure) -> {
                if (failure != null) lost(event, failure);
            });
        } catch (RuntimeException failure) {
            // Kafka out of reach: the send gives up after max.block.ms (2 s), and the action that
            // made the change still answers.
            lost(event, failure);
        }
    }

    private void lost(XoveEvent event, Throwable failure) {
        log.warn("event {} didn't reach Kafka; every open tab gets a fresh snapshot", event.type(), failure);
        sink.ifAvailable(EventSink::resync);
    }
}
