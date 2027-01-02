package dev.hbrauveres.xove.rooms;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * What happened lately in my rooms, the newest first.
 *
 * @param next what to ask for the following page with, or null on the last one
 */
public record EarlierView(List<Entry> entries, String next) {

    /** Who, in which room (its code), and what: {@code live} from {@code from} until {@code at}, or {@code joined} at {@code at}. */
    public record Entry(String room, String code, String name, String picture,
                        @Schema(allowableValues = {"live", "joined"}) String what,
                        @Schema(description = "When they went live; null for joined") Instant from, Instant at) {
    }
}
