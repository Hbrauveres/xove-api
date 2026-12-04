package dev.hbrauveres.xove.events;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the events back from Kafka, in their order, with a consumer group of this copy's own, from the
 * newest (a copy that starts has no tab yet: nothing older concerns it). Forwards only this copy's
 * events: the other copy, during a deploy, holds another room (ADR-0123).
 */
@Component
public class EventListener {

    private final EventsCopy copy;
    private final ObjectProvider<EventSink> sink;
    private final JsonMapper json;

    public EventListener(EventsCopy copy, ObjectProvider<EventSink> sink, JsonMapper json) {
        this.copy = copy;
        this.sink = sink;
        this.json = json;
    }

    @KafkaListener(id = "xove-events", topics = EventsConfig.TOPIC, groupId = "#{@eventsCopy.groupId()}",
            properties = "auto.offset.reset=latest")
    void on(ConsumerRecord<String, String> record) {
        Header from = record.headers().lastHeader(EventsCopy.HEADER);
        if (from == null || !copy.isMine(new String(from.value(), StandardCharsets.UTF_8))) {
            return;
        }
        JsonNode envelope = json.readTree(record.value());
        Audience audience = json.treeToValue(envelope.get("audience"), Audience.class);
        Delivered event = new Delivered(envelope.get("type").asString(), audience,
                json.writeValueAsString(envelope.get("data")));
        sink.ifAvailable(s -> s.deliver(event));
    }
}
