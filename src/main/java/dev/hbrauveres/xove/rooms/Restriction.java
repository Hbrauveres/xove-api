package dev.hbrauveres.xove.rooms;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Instant;
import java.util.Arrays;

/**
 * What a whole room can't do for now, by one of Xovê's admins (workspace ADR-0164).
 *
 * @param until  null for until it's lifted
 * @param reason only for the room's members; else it isn't there
 */
public record Restriction(Kind kind, Instant until, @JsonInclude(JsonInclude.Include.NON_NULL) String reason) {

    public enum Kind {
        /** Nobody sends a screen or a camera. */
        SHARING("sharing", "Nobody can share in this room for now."),
        /** Nobody new comes in. */
        PEOPLE("people", "This room isn't taking new people for now."),
        /** Nobody goes in, and nobody new comes in. */
        CLOSED("closed", "This room is closed for now.");

        private final String id;
        private final String said;

        Kind(String id, String said) {
            this.id = id;
            this.said = said;
        }

        /** How the apps name it. */
        @JsonValue
        public String id() {
            return id;
        }

        String said() {
            return said;
        }

        boolean letsPeopleJoin() {
            return this == SHARING;
        }

        boolean letsPeopleShare() {
            return this == PEOPLE;
        }

        /** Only these names: anything else is a body that can't be read, 400. */
        @JsonCreator
        static Kind of(String id) {
            return Arrays.stream(values()).filter(kind -> kind.id.equals(id)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("A restriction is sharing, people or closed."));
        }
    }

    /** As anyone but the room's members may read it. */
    Restriction withoutReason() {
        return new Restriction(kind, until, null);
    }

    /** Null for none, and for one that's over by then. */
    static Restriction lasting(Kind kind, Instant until, String reason, Instant now) {
        return kind != null && (until == null || until.isAfter(now)) ? new Restriction(kind, until, reason) : null;
    }
}
