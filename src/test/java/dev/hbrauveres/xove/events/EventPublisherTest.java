package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.json.JsonMapper;
import java.util.concurrent.CompletableFuture;

class EventPublisherTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final EventSink sink = mock(EventSink.class);

    @SuppressWarnings("unchecked")
    private EventPublisher publisher() {
        ObjectProvider<EventSink> provider = mock(ObjectProvider.class);
        org.mockito.Mockito.doAnswer(call -> {
            ((java.util.function.Consumer<EventSink>) call.getArgument(0)).accept(sink);
            return null;
        }).when(provider).ifAvailable(any());
        return new EventPublisher(kafka, JsonMapper.builder().build(), new EventsCopy("a"), provider);
    }

    @Test
    void kafkaOutOfReachLeavesTheActionAnsweringAndResyncsTheTabs() {
        when(kafka.send(any(org.apache.kafka.clients.producer.ProducerRecord.class)))
                .thenThrow(new TimeoutException("no broker after 2000 ms"));

        assertThatCode(() -> publisher().publishNow(new XoveEvent.WatchCleared("K7Q4M2XP"))).doesNotThrowAnyException();
        verify(sink).resync();
    }

    @Test
    void aSendKafkaRefusesLaterResyncsTheTabs() {
        CompletableFuture<SendResult<String, String>> failed = CompletableFuture.failedFuture(new TimeoutException("lost"));
        when(kafka.send(any(org.apache.kafka.clients.producer.ProducerRecord.class))).thenReturn(failed);

        publisher().publishNow(new XoveEvent.WatchCleared("K7Q4M2XP"));

        verify(sink).resync();
    }
}
