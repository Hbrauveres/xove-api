package dev.hbrauveres.xove.inside;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * What an app says of a request to go into or out of a room, so that one done late never undoes a newer
 * choice. It's optional: a request without it is done as it comes.
 *
 * @param app    this run of the app: a random word it makes when it opens
 * @param number grows with each request of that app
 * @param seen   the newest {@code moved} or {@code started} the app had been told when it asked
 */
public record Move(String app, long number, long seen) {

    /** On the request: {@code <app> <number> <seen>}. */
    public static final String HEADER = "X-Xove-Move";
    /** On its answer: when the person last moved. */
    public static final String MOVED = "X-Xove-Moved";

    private static final Pattern WRITTEN = Pattern.compile("([A-Za-z0-9_-]{8,43}) ([0-9]{1,18}) ([0-9]{1,18})");

    /** Null without the header. */
    static Move read(String header) {
        if (header == null) {
            return null;
        }
        Matcher written = WRITTEN.matcher(header);
        if (!written.matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, HEADER + " isn't written as it should be.");
        }
        return new Move(written.group(1), Long.parseLong(written.group(2)), Long.parseLong(written.group(3)));
    }
}
