package dev.hbrauveres.xove.rooms;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A code that opens nothing. {@link CodeTries} counts it. */
class UnknownCode extends ResponseStatusException {

    UnknownCode(String why) {
        super(HttpStatus.NOT_FOUND, why);
    }

    static UnknownCode invite() {
        return new UnknownCode("This invite doesn't exist.");
    }

    /** The same for a room that doesn't exist and one nobody can ask to join. */
    static UnknownCode room() {
        return new UnknownCode("This link doesn't open a room.");
    }
}
