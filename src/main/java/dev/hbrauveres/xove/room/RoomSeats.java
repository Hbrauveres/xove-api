package dev.hbrauveres.xove.room;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The room's seats and the queue behind them (spec 0060). Plain Java: no Spring,
 * no HTTP, no database.
 *
 * Rules:
 * - a LiveKit token is only for someone with a seat, so the room never holds more
 *   than {@code capacity} people, sharers included;
 * - with a free seat and nobody waiting, you're in; otherwise you join the end of the queue;
 * - a seat whose person left is kept for them: 30 seconds after they closed the tab,
 *   60 seconds after their connection dropped; one never used, 60 seconds;
 * - a place in the queue is kept the same way: 30 seconds after "leave" (the tab
 *   closing), 90 seconds after the last poll (a tab in the background may poll only
 *   about once a minute in Chrome: 90 seconds leaves it a margin);
 * - a free seat is offered to the first in the queue, and held for them for 60 seconds,
 *   even while they're away; they accept or cancel; with no answer they go to the
 *   end of the queue and the seat is offered to the next.
 *
 * Presence (workspace spec 0282): someone with a tab's event stream open is here. While they are,
 * their seat or place is theirs with no request at all, and the video dropping changes nothing (the
 * page reconnects it). When their last stream closes, both are kept 30 seconds, then given up. The
 * rules above about the video and the polls apply only to someone without a stream (an older page).
 *
 * Whatever has run out is tidied away each time someone asks, by the clock; {@link #nextDeadline()}
 * says when the next thing runs out, so the room's events can tidy it then. State lives in memory;
 * after an API restart, the pages in the room enter again.
 */
public class RoomSeats {

    static final Duration CLOSED_TAB = Duration.ofSeconds(30);
    static final Duration DROPPED = Duration.ofSeconds(60);
    /** A waiting page that stopped polling: Chrome lets a hidden tab poll about once a minute. */
    static final Duration QUEUE_SILENCE = Duration.ofSeconds(90);
    static final Duration NEVER_USED = Duration.ofSeconds(60);
    static final Duration OFFER = Duration.ofSeconds(60);

    private final int capacity;
    private final Clock clock;
    /** By user id. */
    private final Map<String, Seat> seats = new HashMap<>();
    /** In order: the first is next. */
    private final List<Waiting> queue = new ArrayList<>();
    /** Who has a tab's event stream open (workspace spec 0282). */
    private final Set<String> here = new HashSet<>();

    public RoomSeats(int capacity, Clock clock) {
        if (capacity < 1) {
            throw new IllegalArgumentException("The room needs at least one seat");
        }
        this.capacity = capacity;
        this.clock = clock;
    }

    /** Asks to be in the room, or polls the queue. Also brings back someone away, in time. */
    public synchronized SeatStatus enter(String code) {
        return enter(code, null);
    }

    /**
     * Same, from a page already connected to LiveKit on {@code participantSid}: after an API
     * restart, LiveKit doesn't report that connection joining again, so the page says so.
     */
    public synchronized SeatStatus enter(String code, String participantSid) {
        Objects.requireNonNull(code, "code");
        Instant now = tidy();
        Seat seat = seats.get(code);
        boolean connected = participantSid != null && !participantSid.isBlank();
        if (seat == null && connected && queue.isEmpty() && free() > 0) {
            seat = Seat.reserved(now);
            seats.put(code, seat);
        }
        if (seat != null && connected) {
            seat.participantSid = participantSid;
            seat.until = null;
            return SeatStatus.in();
        }
        if (seat != null) {
            if (seat.participantSid == null || seat.until != null) {
                // Back from away, or still on the way in: they have a minute to join LiveKit.
                seat.participantSid = null;
                seat.until = now.plus(NEVER_USED);
            }
            return SeatStatus.in();
        }
        Waiting waiting = find(code);
        if (waiting == null) {
            if (queue.isEmpty() && free() > 0) {
                seats.put(code, Seat.reserved(now));
                return SeatStatus.in();
            }
            waiting = new Waiting(code);
            queue.add(waiting);
            makeOffers(now);
        }
        waiting.lastSeen = now;
        waiting.awayUntil = null;
        return statusOf(waiting);
    }

    /** Takes the seat offered to this person. */
    public synchronized SeatStatus accept(String code) {
        Instant now = tidy();
        Waiting waiting = find(code);
        if (waiting == null || waiting.offerUntil == null) {
            throw new NoSeatOfferException();
        }
        queue.remove(waiting);
        seats.put(code, Seat.reserved(now));
        return SeatStatus.in();
    }

    /** Leaves the queue, or turns down the offer. Not being in the queue is fine. */
    public synchronized void cancel(String code) {
        Instant now = tidy();
        Waiting waiting = find(code);
        if (waiting != null) {
            queue.remove(waiting);
            makeOffers(now);
        }
    }

    /** The waiting page is closing: the place is kept for 30 seconds. */
    public synchronized void leave(String code) {
        Instant now = tidy();
        Waiting waiting = find(code);
        if (waiting != null) {
            waiting.awayUntil = now.plus(CLOSED_TAB);
        }
    }

    /** This person's first tab opened its event stream: they're here, and nothing of theirs runs out. */
    public synchronized void connected(String code) {
        tidy();
        here.add(code);
        Seat seat = seats.get(code);
        if (seat != null) {
            seat.awayUntil = null;
        }
        Waiting waiting = find(code);
        if (waiting != null) {
            waiting.awayUntil = null;
        }
    }

    /** This person's last tab closed its event stream: their seat or place is kept 30 seconds. */
    public synchronized void disconnected(String code) {
        Instant now = tidy();
        here.remove(code);
        Seat seat = seats.get(code);
        if (seat != null) {
            seat.awayUntil = now.plus(CLOSED_TAB);
        }
        Waiting waiting = find(code);
        if (waiting != null) {
            waiting.awayUntil = now.plus(CLOSED_TAB);
        }
    }

    /** LiveKit says this person joined the room on this connection. */
    public synchronized void joined(String code, String participantSid) {
        tidy();
        Seat seat = seats.get(code);
        if (seat != null) {
            seat.participantSid = participantSid;
            seat.until = null;
        }
    }

    /**
     * LiveKit says this person's connection left the room.
     *
     * @param closedTab true when they left on purpose (closed the tab); false when the connection dropped
     */
    public synchronized void left(String code, String participantSid, boolean closedTab) {
        Instant now = tidy();
        Seat seat = seats.get(code);
        // With their stream open, the page is there: it connects the video again by itself.
        if (seat != null && !here.contains(code) && participantSid != null && participantSid.equals(seat.participantSid)) {
            seat.until = now.plus(closedTab ? CLOSED_TAB : DROPPED);
        }
    }

    /**
     * Where this person stands now, without asking for anything: a seat, a place, an offer; or null,
     * with none of these (workspace spec 0282: a tab's snapshot, the room's events).
     */
    public synchronized SeatStatus standing(String code) {
        tidy();
        if (seats.containsKey(code)) {
            return SeatStatus.in();
        }
        Waiting waiting = find(code);
        return waiting == null ? null : statusOf(waiting);
    }

    /** Where everyone seated or waiting stands, for the room's events (workspace spec 0282). */
    public synchronized Map<String, SeatStatus> standings() {
        tidy();
        Map<String, SeatStatus> all = new LinkedHashMap<>();
        seats.keySet().stream().sorted().forEach(code -> all.put(code, SeatStatus.in()));
        queue.forEach(w -> all.put(w.code, statusOf(w)));
        return all;
    }

    /** When the next thing runs out (a kept seat or place, an offer, a seat never used); empty when nothing will. */
    public synchronized Optional<Instant> nextDeadline() {
        tidy();
        Stream<Instant> ofSeats = seats.values().stream().flatMap(s -> Stream.of(s.until, s.awayUntil));
        Stream<Instant> ofQueue = queue.stream().flatMap(w -> Stream.of(w.awayUntil, w.offerUntil,
                here.contains(w.code) ? null : w.lastSeen.plus(QUEUE_SILENCE)));
        return Stream.concat(ofSeats, ofQueue).filter(Objects::nonNull).min(Instant::compareTo);
    }

    /** Has a seat, whether in the room, on the way in, or away for a moment. */
    public synchronized boolean isSeated(String code) {
        tidy();
        return seats.containsKey(code);
    }

    /**
     * When this person's seat will be given up, if they're away or haven't joined LiveKit yet;
     * empty while they're connected, or without a seat.
     */
    public synchronized Optional<Instant> keptUntil(String code) {
        tidy();
        Seat seat = seats.get(code);
        return seat == null ? Optional.empty() : Optional.ofNullable(seat.until);
    }

    /**
     * When each seated person arrived (spec 0158): the moment their seat was first given. A
     * reload keeps the seat, so it keeps the time; a seat that ran out starts again.
     */
    public synchronized Map<String, Instant> arrivals() {
        tidy();
        Map<String, Instant> since = new HashMap<>();
        seats.forEach((code, seat) -> since.put(code, seat.since));
        return since;
    }

    /** How full the room is, for the people panel (spec 0104). */
    public synchronized Occupancy occupancy() {
        tidy();
        return new Occupancy(capacity, seats.size(), queue.size());
    }

    private int free() {
        long offers = queue.stream().filter(w -> w.offerUntil != null).count();
        return (int) (capacity - seats.size() - offers);
    }

    /** Drops what ran out, moves the unanswered offers to the end, and offers the free seats. */
    private Instant tidy() {
        Instant now = clock.instant();
        seats.values().removeIf(seat -> (seat.until != null && !now.isBefore(seat.until))
                || (seat.awayUntil != null && !now.isBefore(seat.awayUntil)));
        queue.removeIf(w -> (w.awayUntil != null && !now.isBefore(w.awayUntil))
                || (!here.contains(w.code) && !now.isBefore(w.lastSeen.plus(QUEUE_SILENCE))));
        List<Waiting> unanswered = queue.stream()
                .filter(w -> w.offerUntil != null && !now.isBefore(w.offerUntil))
                .toList();
        for (Waiting w : unanswered) {
            queue.remove(w);
            w.offerUntil = null;
            queue.add(w);
        }
        makeOffers(now);
        return now;
    }

    private void makeOffers(Instant now) {
        int free = free();
        for (Waiting w : queue) {
            if (free <= 0) {
                return;
            }
            if (w.offerUntil == null) {
                w.offerUntil = now.plus(OFFER);
                free--;
            }
        }
    }

    private SeatStatus statusOf(Waiting waiting) {
        return waiting.offerUntil != null
                ? SeatStatus.offered(waiting.offerUntil, clock.instant())
                : SeatStatus.waiting(queue.indexOf(waiting) + 1);
    }

    private Waiting find(String code) {
        return queue.stream().filter(w -> w.code.equals(code)).findFirst().orElse(null);
    }

    /** Empties the room and the queue. Only for tests, which share one across a Spring context. */
    public synchronized void clear() {
        seats.clear();
        queue.clear();
        here.clear();
    }

    /**
     * A seat: connected to LiveKit ({@code participantSid}, no deadline), or kept until {@code until}.
     * {@code since} is when it was given, for "here N min" (spec 0158).
     */
    private static final class Seat {
        String participantSid;
        Instant until;
        /** Their last stream closed: kept until then (workspace spec 0282). */
        Instant awayUntil;
        Instant since;

        static Seat reserved(Instant now) {
            Seat seat = new Seat();
            seat.until = now.plus(NEVER_USED);
            seat.since = now;
            return seat;
        }
    }

    private static final class Waiting {
        final String code;
        Instant lastSeen;
        Instant awayUntil;
        Instant offerUntil;

        Waiting(String code) {
            this.code = code;
        }
    }
}
