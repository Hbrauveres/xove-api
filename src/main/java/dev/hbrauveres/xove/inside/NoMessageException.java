package dev.hbrauveres.xove.inside;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A message the API doesn't know, or no longer. */
class NoMessageException extends ResponseStatusException {

    NoMessageException() {
        super(HttpStatus.NOT_FOUND, "No such message");
    }
}
