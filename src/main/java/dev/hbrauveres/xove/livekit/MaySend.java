package dev.hbrauveres.xove.livekit;

import java.util.List;

/** What someone may send into the video of a room people created. Seeing and hearing the others is always allowed. */
public enum MaySend {
    EVERYTHING(LiveKitTokens.PUBLISH_SOURCES),
    /** Screens, their sound and cameras. */
    NO_MICROPHONE(LiveKitTokens.PUBLISH_SOURCES.stream().filter(source -> !source.equals("microphone")).toList()),
    /** Timed out. */
    NOTHING(List.of());

    private final List<String> sources;

    MaySend(List<String> sources) {
        this.sources = sources;
    }

    /** As LiveKit names them. */
    List<String> sources() {
        return sources;
    }

    /** LiveKit takes an empty list of sources for all of them: it's this that says none. */
    boolean anything() {
        return !sources.isEmpty();
    }
}
