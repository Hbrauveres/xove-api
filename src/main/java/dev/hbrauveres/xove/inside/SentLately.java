package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.user.Codes;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What each person sent to a chat in the last minute, without a word of it: how fast they write, and which
 * request came twice. Kept in memory, and forgotten after that minute.
 */
final class SentLately {

    static final int MOST = 5;
    static final Duration WITHIN = Duration.ofSeconds(5);
    /** A request that got no answer is made again well before this. */
    static final Duration KEPT = Duration.ofMinutes(1);

    /**
     * A message that was let through.
     *
     * @param again the same request had been let through before: everyone was told already
     */
    record Turn(String message, Instant at, boolean again) {
    }

    private record Sent(String room, String mark, String message, Instant at) {
    }

    private final Clock clock;
    private final Codes codes;
    /** By person, the oldest first. */
    private final Map<String, List<Sent>> people = new HashMap<>();

    SentLately(Clock clock, Codes codes) {
        this.clock = clock;
        this.codes = codes;
    }

    /** What this same request was let through as before; empty when it's new. Counts nothing. */
    synchronized Optional<Turn> again(String person, String room, String mark) {
        Instant end = clock.instant().minus(KEPT);
        people.values().removeIf(theirs -> {
            theirs.removeIf(sent -> !sent.at().isAfter(end));
            return theirs.isEmpty();
        });
        return people.getOrDefault(person, List.of()).stream()
                .filter(sent -> mark != null && mark.equals(sent.mark()) && room.equals(sent.room()))
                .findFirst().map(sent -> new Turn(sent.message(), sent.at(), true));
    }

    /**
     * One more from this person.
     *
     * @param mark their app's own word for it, or null
     * @throws TooFastException with {@link #MOST} sent {@link #WITHIN} the last moments
     */
    synchronized Turn take(String person, String room, String mark) {
        Instant now = clock.instant();
        Optional<Turn> before = again(person, room, mark);
        if (before.isPresent()) {
            return before.get();
        }
        List<Sent> theirs = people.getOrDefault(person, List.of());
        if (theirs.size() >= MOST) {
            Instant next = theirs.get(theirs.size() - MOST).at().plus(WITHIN);
            if (next.isAfter(now)) {
                throw new TooFastException(next, Duration.between(now, next));
            }
        }
        Sent sent = new Sent(room, mark, codes.draw(), now);
        people.computeIfAbsent(person, p -> new ArrayList<>()).add(sent);
        return new Turn(sent.message(), now, false);
    }
}
