package dev.hbrauveres.xove.events;

/** Where the events this copy published end up: its open tabs ({@link EventHub}). */
public interface EventSink {

    /** One event, read back from Kafka, in the order it was published. */
    void deliver(Delivered event);

    /**
     * An event couldn't reach Kafka: every open tab may have missed it, so each gets a fresh snapshot
     * (built from this copy's memory, which doesn't need Kafka).
     */
    void resync();
}
