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
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The room's seats and the queue behind them (spec 0060). Plain Java: no Spring,
 * no HTTP, no database.
 *
 * Rules:
 * - a LiveKit token is only for someone with a seat, so the room never holds more
 *   than {@code capacity} people, sharers included;
 * - with a free seat and nobody waiting, you're in; otherwise you join the end of the queue;
 * - a seat or a place in the queue is kept 30 seconds after its person's last tab closes (below);
 *   a seat never used (no LiveKit connection), 60 seconds;
 * - a free seat is offered to the first in the queue, and held for them for 60 seconds,
 *   even while they're away; they accept or cancel; with no answer they go to the
 *   end of the queue and the seat is offered to the next.
 *
 * Presence (workspace spec 0282): someone with a tab's event stream open is here. While they are,
 * their seat or place is theirs with no request at all, and the video dropping changes nothing (the
 * page reconnects it). When their last stream closes, both are kept 30 seconds, then given up.
 *
 * Whatever has run out is tidied away each time someone asks, by the clock; {@link #nextDeadline()}
 * says when the next thing runs out, so the room's events can tidy it then. State lives in memory;
 * after an API restart, the pages in the room enter again.
 */
public class RoomSeats {

    static final Duration CLOSED_TAB = Duration.ofSeconds(30);
    static final Duration NEVER_USED = Duration.ofSeconds(60);
    static final Duration OFFER = Duration.ofSeconds(60);

    private final int capacity;
    private final Clock clock;
    private final Runnable emptied;
    /** By user id. */
    private final Map<String, Seat> seats = new HashMap<>();
    /** In order: the first is next. */
    private final List<Waiting> queue = new ArrayList<>();
    /** Who has a tab's event stream open (workspace spec 0282). */
    private final Set<String> here = new HashSet<>();

    public RoomSeats(int capacity, Clock clock) {
        this(capacity, clock, () -> { });
    }

    /**
     * @param emptied told the moment the last seat is given up, with this object's lock held: it may ask
     *                nothing of the room, nor wait
     */
    public RoomSeats(int capacity, Clock clock, Runnable emptied) {
        if (capacity < 1) {
            throw new IllegalArgumentException("The room needs at least one seat");
        }
        this.capacity = capacity;
        this.clock = clock;
        this.emptied = emptied;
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

    /** Out of the room: gives up a seat, a place in the queue or an offer. Having none is fine. */
    public synchronized void leave(String code) {
        Instant now = tidy();
        if (seats.remove(code) != null) {
            tellIfEmpty();
        }
        queue.removeIf(w -> w.code.equals(code));
        makeOffers(now);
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
        Stream<Instant> ofQueue = queue.stream().flatMap(w -> Stream.of(w.awayUntil, w.offerUntil));
        return Stream.concat(ofSeats, ofQueue).filter(Objects::nonNull).min(Instant::compareTo);
    }

    /** Has a seat, whether in the room, on the way in, or away for a moment. */
    public synchronized boolean isSeated(String code) {
        tidy();
        return seats.containsKey(code);
    }

    /** Who has a seat and isn't away: their program is connected. */
    public synchronized Set<String> present() {
        tidy();
        return seats.entrySet().stream().filter(seat -> seat.getValue().awayUntil == null).map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Does this while they have a seat for sure: nobody's seat is given or given up meanwhile.
     *
     * @param work quick, and it never answers null
     * @return its answer; empty, and nothing done, without a seat
     */
    public synchronized <T> Optional<T> whileSeated(String code, Supplier<T> work) {
        return isSeated(code) ? Optional.of(work.get()) : Optional.empty();
    }

    /** Does this while nobody's seat changes, for someone who needs none. */
    public synchronized void whileHeld(Runnable work) {
        work.run();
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
        if (seats.values().removeIf(seat -> (seat.until != null && !now.isBefore(seat.until))
                || (seat.awayUntil != null && !now.isBefore(seat.awayUntil)))) {
            tellIfEmpty();
        }
        queue.removeIf(w -> w.awayUntil != null && !now.isBefore(w.awayUntil));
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

    private void tellIfEmpty() {
        if (seats.isEmpty()) {
            emptied.run();
        }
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
        Instant awayUntil;
        Instant offerUntil;

        Waiting(String code) {
            this.code = code;
        }
    }
}
