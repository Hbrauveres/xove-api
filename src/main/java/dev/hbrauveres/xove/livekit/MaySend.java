package dev.hbrauveres.xove.livekit;

import dev.hbrauveres.xove.stream.StreamKind;
import java.util.Collection;
import java.util.List;

/**
 * What someone may send into the video of a room people created. Seeing and hearing the others is always allowed.
 *
 * @param sources as LiveKit names them, in the order of {@link LiveKitTokens#PUBLISH_SOURCES}
 */
public record MaySend(List<String> sources) {

    static final String MICROPHONE = "microphone";
    static final String SCREEN_SOUND = "screen_share_audio";

    public static final MaySend EVERYTHING = new MaySend(LiveKitTokens.PUBLISH_SOURCES);
    /** Screens, their sound and cameras. */
    public static final MaySend NO_MICROPHONE = EVERYTHING.without(List.of(MICROPHONE));
    /** Timed out. */
    public static final MaySend NOTHING = new MaySend(List.of());

    /** The same but for these streams, a screen with its sound. */
    public MaySend withoutStreams(Collection<StreamKind> kinds) {
        return without(kinds.stream().flatMap(kind -> (switch (kind) {
            case SCREEN -> List.of("screen_share", SCREEN_SOUND);
            case CAMERA -> List.of("camera");
        }).stream()).toList());
    }

    private MaySend without(List<String> these) {
        return new MaySend(sources.stream().filter(source -> !these.contains(source)).toList());
    }

    /** Their microphone. */
    public boolean voice() {
        return sources.contains(MICROPHONE);
    }

    /** LiveKit takes an empty list of sources for all of them: it's this that says none. */
    boolean anything() {
        return !sources.isEmpty();
    }
}
