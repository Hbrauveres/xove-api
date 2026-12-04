package dev.hbrauveres.xove.events;

/**
 * Being here is having a tab's stream open (workspace spec 0282): the hub says when a person's first
 * tab opens and when their last one closes.
 */
public interface RoomPresence {

    void connected(String code);

    void disconnected(String code);
}
