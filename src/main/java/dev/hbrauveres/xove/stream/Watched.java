package dev.hbrauveres.xove.stream;

import java.util.Set;

/**
 * All that plays at someone's, as their app says it. Only for counting it: nobody in the room is told more than
 * what's on their stage ({@link Watching.Watch}).
 *
 * @param streams    what's on their stage, and what plays beside it
 * @param fullScreen the room is in full screen
 * @param over       its small picture is over another program
 */
public record Watched(Set<Playing> streams, boolean fullScreen, boolean over) {

    /** One person's screen or camera. */
    public record Playing(String sharer, StreamKind kind) {
    }

    public Watched {
        streams = Set.copyOf(streams);
    }
}
