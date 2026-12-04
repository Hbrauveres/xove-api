package dev.hbrauveres.xove.events;

/**
 * This copy of the API (blue or green), by a name drawn when it starts. During a deploy two copies
 * run, each with its own room in memory: each publishes under its name and forwards only its own
 * events (ADR-0123), reading with a consumer group of its own.
 */
public record EventsCopy(String id) {

    /** The Kafka header that names the copy an event comes from. */
    public static final String HEADER = "xove-copy";

    public String groupId() {
        return "xove-api-" + id;
    }

    public boolean isMine(String copy) {
        return id.equals(copy);
    }
}
