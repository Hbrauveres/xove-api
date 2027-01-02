package dev.hbrauveres.xove.rooms;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** Who may speak in a room; its owner and moderators choose. */
public enum Voice {
    /** Anyone in it, at any time. */
    EVERYONE("everyone"),
    /** Whoever shares a screen or a camera, for as long as they do. */
    STREAMS("streams"),
    NOBODY("nobody");

    private final String id;

    Voice(String id) {
        this.id = id;
    }

    /** How the apps name it. */
    @JsonValue
    public String id() {
        return id;
    }

    /** Only these names: anything else is a body that can't be read, 400. */
    @JsonCreator
    static Voice of(String id) {
        return Arrays.stream(values()).filter(voice -> voice.id.equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Voice is everyone, streams or nobody."));
    }
}
