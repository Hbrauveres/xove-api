package dev.hbrauveres.xove.events;

/**
 * Being here is having a stream open (workspace spec 0282): the hub says when a person's first one opens
 * and when their last one closes. The web's streams and the desktop app's count apart: each is being in
 * its own rooms (workspace ADR-0165).
 */
public interface RoomPresence {

    /** Whose streams this one hears about. */
    default Program program() {
        return Program.WEB;
    }

    void connected(String code);

    void disconnected(String code);
}
