package dev.hbrauveres.xove.events;

/**
 * An event as Kafka hands it back: its name, who may hear it, and its fields as JSON, ready to be
 * written into a tab's stream as they are.
 */
public record Delivered(String type, Audience audience, String data) {
}
