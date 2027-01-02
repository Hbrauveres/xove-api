package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.events.LastMove;
import java.time.Clock;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * When each person last chose where to be, and from which of their apps: which requests are too old to be
 * done. In memory, as the seats are: after an API restart, whatever was asked before it is too old. Used only
 * with {@link LiveRooms}' lock held.
 *
 * <p>Of one app, the numbers say which request is newer. Between two apps they can't, so a request says what
 * its app knew: one made without knowing of the other's move is older. The moments are this API's own; no
 * clock of an app counts.
 */
final class Moves {

    /** More than one person has open at once; the one unused for the longest is forgotten. */
    static final int MOST_APPS = 8;

    /** The newest numbers of one app: of anything it asked, and of going in. */
    private record Numbers(long any, long in) {
        static final Numbers NONE = new Numbers(-1, -1);
    }

    private static final class Of {
        /** The last time they went into or out of a room, and the last time into one; by which app. */
        long moved;
        String by;
        long wentIn;
        String wentInBy;
        /** Put out by someone since. */
        boolean disconnected;
        /** By one of Xovê's admins. */
        boolean byAdmin;
        final Map<String, Numbers> apps = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Numbers> eldest) {
                return size() > MOST_APPS;
            }
        };

        Numbers of(Move move) {
            return apps.getOrDefault(move.app(), Numbers.NONE);
        }
    }

    private final Clock clock;
    private final long started;
    private final Map<String, Of> people = new HashMap<>();
    private long last;

    Moves(Clock clock) {
        this.clock = clock;
        this.started = clock.millis();
        this.last = started;
    }

    /** When it began to count. What was asked before, knowing less than this, is too old. */
    long started() {
        return started;
    }

    /** When this person last moved; 0 for never, since the API started. */
    long of(String person) {
        Of theirs = people.get(person);
        return theirs == null ? 0 : theirs.moved;
    }

    /** This person's last move; null for none, since the API started. */
    LastMove last(String person) {
        return all().get(person);
    }

    /** Everyone's last move. */
    Map<String, LastMove> all() {
        Map<String, LastMove> all = new HashMap<>();
        people.forEach((person, theirs) -> {
            if (theirs.moved > 0) {
                all.put(person, new LastMove(theirs.moved, theirs.by, theirs.disconnected, theirs.byAdmin));
            }
        });
        return all;
    }

    /** This very request was the newest of its app already: it came twice. */
    boolean repeats(String person, Move move) {
        Of theirs = people.get(person);
        return move != null && theirs != null && theirs.of(move).in() == move.number() && move.app().equals(theirs.by);
    }

    /** @throws OutdatedMoveException when they chose something newer than going in with this */
    void mayGoIn(String person, Move move) {
        if (move != null && move.seen() < started) {
            throw refused(person, move);
        }
        Of theirs = people.get(person);
        if (move == null || theirs == null) {
            return;
        }
        boolean newer = move.number() > theirs.of(move).any();
        if (!newer || !(move.app().equals(theirs.by) || move.seen() >= theirs.moved)) {
            throw refused(person, move);
        }
    }

    /**
     * Going out undoes only going in, so only that can be newer: an app that wants no room any more tells
     * each one it asked for, and those may arrive in any order.
     *
     * @throws OutdatedMoveException when they went in after this
     */
    void mayGoOut(String person, Move move) {
        Of theirs = people.get(person);
        if (move == null || theirs == null) {
            return;
        }
        boolean older = move.number() < theirs.of(move).in();
        if (older || !(move.app().equals(theirs.wentInBy) || move.seen() >= theirs.wentIn)) {
            throw refused(person, move);
        }
    }

    /** Refused, it's still newer than what its app asked before it. */
    private OutdatedMoveException refused(String person, Move move) {
        asked(person, move, false);
        return new OutdatedMoveException(Math.max(started, of(person)));
    }

    void wentIn(String person, Move move) {
        askedIn(person, move);
        Of theirs = moved(person, move);
        theirs.wentIn = theirs.moved;
        theirs.wentInBy = theirs.by;
    }

    void wentOut(String person, Move move) {
        moved(person, move);
    }

    /** Someone else put them out of where they are: no move of theirs, so it makes no request of theirs old. */
    void disconnected(String person, boolean byAdmin) {
        Of theirs = people.get(person);
        if (theirs != null) {
            theirs.disconnected = true;
            theirs.byAdmin = byAdmin;
        }
    }

    /** Going in, also when it's refused. What its app asked before is too old all the same. */
    void askedIn(String person, Move move) {
        asked(person, move, true);
    }

    /** Going out, also of where they aren't. */
    void askedOut(String person, Move move) {
        asked(person, move, false);
    }

    private void asked(String person, Move move, boolean in) {
        if (move == null) {
            return;
        }
        Of theirs = people.computeIfAbsent(person, p -> new Of());
        Numbers before = theirs.of(move);
        theirs.apps.put(move.app(), new Numbers(Math.max(before.any(), move.number()),
                in ? Math.max(before.in(), move.number()) : before.in()));
    }

    private Of moved(String person, Move move) {
        // Never twice the same, nor back, whatever the clock does.
        last = Math.max(last + 1, clock.millis());
        Of theirs = people.computeIfAbsent(person, p -> new Of());
        theirs.moved = last;
        theirs.by = move == null ? null : move.app();
        theirs.disconnected = false;
        theirs.byAdmin = false;
        return theirs;
    }
}
