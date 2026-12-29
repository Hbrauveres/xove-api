package dev.hbrauveres.xove.stream;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Base64;
import java.util.Optional;

/**
 * A stream as {@value #WIDE} by {@value #TALL} colours, row by row, made by whoever shares it: all that the
 * room's members get of it without being in the room (workspace ADR-0166). No text or face can be read in it.
 *
 * @param colours red, green and blue of each, in base64
 */
public record Cover(@JsonValue String colours) {

    static final int WIDE = 32;
    static final int TALL = 18;
    static final String WRONG = "A cover is " + WIDE + " by " + TALL + " colours.";
    private static final int BYTES = WIDE * TALL * 3;

    /** Written again from what was read, so it's kept in one way only. Empty when it isn't a cover. */
    static Optional<Cover> read(String colours) {
        // Longer than a cover can be: not even decoded.
        if (colours == null || colours.length() > BYTES / 3 * 4) {
            return Optional.empty();
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(colours);
            return bytes.length == BYTES
                    ? Optional.of(new Cover(Base64.getEncoder().encodeToString(bytes)))
                    : Optional.empty();
        } catch (IllegalArgumentException notBase64) {
            return Optional.empty();
        }
    }
}
