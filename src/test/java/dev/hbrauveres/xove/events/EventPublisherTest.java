package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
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
    void aChatMessageGoesToTheTabsAndNeverToKafka() {
        var message = new XoveEvent.MessageSent("B1A00002", "S0FA0001", "MSG00001", "K7Q4M2XP", "Ana", null, "oi",
                Instant.EPOCH, null, null);

        publisher().passOn(message);

        verify(sink).deliver(new Delivered("message.sent", Audience.person("B1A00002").on(Program.APP),
                "{\"room\":\"S0FA0001\",\"message\":\"MSG00001\",\"code\":\"K7Q4M2XP\",\"name\":\"Ana\",\"picture\":null,"
                        + "\"text\":\"oi\",\"at\":\"1970-01-01T00:00:00Z\"}"));
        verifyNoInteractions(kafka);
    }

    @Test
    void aSendKafkaRefusesLaterResyncsTheTabs() {
        CompletableFuture<SendResult<String, String>> failed = CompletableFuture.failedFuture(new TimeoutException("lost"));
        when(kafka.send(any(org.apache.kafka.clients.producer.ProducerRecord.class))).thenReturn(failed);

        publisher().publishNow(new XoveEvent.WatchCleared("K7Q4M2XP"));

        verify(sink).resync();
    }
}
