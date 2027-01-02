package dev.hbrauveres.xove.counting;

import dev.hbrauveres.xove.counting.Done.Part;
import dev.hbrauveres.xove.counting.Done.Run;
import dev.hbrauveres.xove.stream.RoomMoment;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.stream.Watched;
import dev.hbrauveres.xove.stream.WhatGoesOn;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * What people do in the rooms people create, counted as it happens (workspace #476): only totals, in memory,
 * until {@link Counts} writes them down. Who watches whom is used and forgotten.
 *
 * <p>The API measures the time itself. A room says what goes on in it at each change, and between two changes
 * nothing was different: so the time since the last one goes to whoever it belongs to.
 */
@Component
public class Counting implements WhatGoesOn {

    /** No step is longer: a clock that jumps, or a PC that slept, adds no more than this. */
    static final Duration STEP = Duration.ofMinutes(2);
    /** A gap this long doesn't end a time in a row. It isn't counted either. */
    static final Duration GAP = Duration.ofMinutes(5);
    /** After the API starts everyone comes back into their rooms, and nobody is the first. */
    static final Duration EVERYONE_COMES_BACK = Duration.ofMinutes(5);
    /** How many must watch, at least, for a full house. */
    static final int FULL_HOUSE = 3;
    /** How many streams of others at once are several. */
    static final int SEVERAL = 4;
    private static final int NIGHT_FROM = 3;
    private static final int NIGHT_TO = 6;

    private static final class Going {
        RoomMoment last;
        Instant at;
        /** Who came into it empty, until someone else comes or they leave; or null. */
        String first;
    }

    /** Since when what someone says they talked can be true: they came in, may speak, or last said so. */
    private static final class Talk {
        final String room;
        Instant since;
        /** Whether they may speak, as last told; null: nobody said yet. */
        Boolean may;

        Talk(String room, Instant since) {
            this.room = room;
            this.since = since;
        }
    }

    private record Visit(String room, LocalDate day) {
    }

    private final Clock clock;
    private final Instant started;
    private final Map<String, Going> rooms = new HashMap<>();
    /** What isn't written yet, by person. */
    private Map<String, Done> done = new HashMap<>();
    /** What time it is where people are, as their app said when they came in. */
    private final Map<String, ZoneOffset> offsets = new HashMap<>();
    /** The last day that was counted for each person, so it isn't at every change. */
    private final Map<String, Visit> visits = new HashMap<>();
    /** Of each person in a room whose app is connected. */
    private final Map<String, Talk> talks = new HashMap<>();

    public Counting(Clock clock) {
        this.clock = clock;
        this.started = clock.instant();
    }

    /** What time it is where this person is, or null when their app doesn't say. */
    public synchronized void isAt(String person, ZoneOffset offset) {
        if (offset == null) {
            offsets.remove(person);
        } else {
            offsets.put(person, offset);
        }
    }

    /** A message of theirs was sent; {@code answers}: to someone else's. */
    public synchronized void wrote(String person, boolean answers) {
        of(person).count(Count.MESSAGES, 1);
        if (answers) {
            of(person).count(Count.REPLIES, 1);
        }
    }

    /** A message of theirs has this many reactions of others now. */
    public synchronized void gotReactions(String person, int reactions) {
        of(person).count(Count.REACTIONS, reactions);
    }

    /**
     * They say they talked for so long since the last time they said so. Nobody else can tell, so what counts is
     * never more than the time there was for it: since then, since they came in and since they may speak, and
     * {@link #STEP} at most. Said twice, or by two apps at once, the second has no time left.
     *
     * @param may they may speak there right now
     */
    public synchronized void talked(String room, String person, long seconds, boolean may) {
        Talk talk = talks.get(person);
        if (talk == null || !talk.room.equals(room)) {
            return;
        }
        Instant now = clock.instant();
        boolean mightNot = Boolean.FALSE.equals(talk.may);
        Duration time = Duration.between(talk.since, now);
        talk.since = now;
        talk.may = may;
        if (!may || mightNot) {
            return;
        }
        if (time.compareTo(STEP) > 0) {
            time = STEP;
        }
        of(person).count(Count.TALKED, Math.min(time.toMillis(), Math.min(seconds, STEP.toSeconds()) * 1000));
    }

    @Override
    public synchronized void maySpeak(String room, String person, boolean may) {
        Talk talk = talks.get(person);
        if (talk != null && talk.room.equals(room)) {
            if (may && !Boolean.TRUE.equals(talk.may)) {
                talk.since = clock.instant();
            }
            talk.may = may;
        }
    }

    @Override
    public synchronized void in(String room, RoomMoment now) {
        Instant at = clock.instant();
        Going going = rooms.computeIfAbsent(room, r -> new Going());
        if (going.last != null) {
            settle(room, going, at);
        }
        whoCame(going, now, at);
        whoMayHaveTalked(room, now, at);
        going.last = now;
        going.at = at;
        begin(room, now, at);
        if (now.seated().isEmpty()) {
            rooms.remove(room);
        }
    }

    /**
     * What everyone did up to now, and no longer here.
     *
     * @return by person
     */
    synchronized Map<String, Done> take() {
        Instant at = clock.instant();
        rooms.forEach((room, going) -> settle(room, going, at));
        Map<String, Done> all = done;
        done = new HashMap<>();
        return all;
    }

    /** It couldn't be written: it waits for the next time. */
    synchronized void giveBack(String person, Done earlier) {
        Done since = done.put(person, earlier);
        if (since != null) {
            earlier.then(since);
        }
    }

    private Done of(String person) {
        return done.computeIfAbsent(person, p -> new Done());
    }

    /** The time since the last moment goes to whoever it belongs to, by what went on then. */
    private void settle(String room, Going going, Instant now) {
        Instant from = going.at;
        going.at = now;
        if (!from.isBefore(now)) {
            return;
        }
        if (from.isBefore(now.minus(STEP))) {
            from = now.minus(STEP);
        }
        long millis = Duration.between(from, now).toMillis();
        for (String person : going.last.present()) {
            if (going.last.live().containsKey(person)) {
                boolean watched = isWatched(going.last, person);
                if (watched) {
                    of(person).count(Count.STREAMED, millis);
                    night(person, from);
                    night(person, now);
                }
                of(person).run(Run.LIVE, new Part(from, now, millis, watched));
            }
            if (watches(going.last, person)) {
                of(person).count(Count.WATCHED, millis);
                of(person).run(Run.WATCHING, new Part(from, now, millis, false));
                if (going.last.watching().get(person).fullScreen()) {
                    of(person).count(Count.FULL_SCREEN, millis);
                }
                if (ofOthers(going.last, person) >= SEVERAL) {
                    of(person).count(Count.SEVERAL_AT_ONCE, millis);
                }
            }
            visit(room, person, now);
        }
    }

    /** What counts for having happened, however short. */
    private void begin(String room, RoomMoment now, Instant at) {
        visits.entrySet().removeIf(visit -> visit.getValue().room().equals(room) && !now.seated().contains(visit.getKey()));
        for (String person : now.present()) {
            visit(room, person, at);
            if (watches(now, person) && now.watching().get(person).over()) {
                of(person).earn(Achievement.SIDE_BY_SIDE, at);
            }
            Set<StreamKind> shares = now.live().getOrDefault(person, Set.of());
            if (shares.isEmpty()) {
                continue;
            }
            if (shares.contains(StreamKind.SCREEN)) {
                of(person).earn(Achievement.FIRST_STREAM, at);
            }
            if (shares.contains(StreamKind.CAMERA)) {
                of(person).earn(Achievement.FACE_TO_FACE, at);
            }
            if (shares.size() > 1) {
                of(person).earn(Achievement.DOUBLE_FEATURE, at);
            }
            if (everyoneWatches(now, person)) {
                of(person).earn(Achievement.FULL_HOUSE, at);
            }
            of(person).run(Run.LIVE, new Part(at, at, 0, isWatched(now, person)));
        }
    }

    /** Whoever left, or whose app isn't connected, has no time to have talked in. */
    private void whoMayHaveTalked(String room, RoomMoment now, Instant at) {
        talks.entrySet().removeIf(talk -> talk.getValue().room.equals(room) && !now.present().contains(talk.getKey()));
        now.present().forEach(person -> {
            Talk talk = talks.get(person);
            if (talk == null || !talk.room.equals(room)) {
                talks.put(person, new Talk(room, at));
            }
        });
    }

    private void whoCame(Going going, RoomMoment now, Instant at) {
        Set<String> before = going.last == null ? Set.of() : going.last.seated();
        if (going.first != null && !now.seated().contains(going.first)) {
            going.first = null;
        }
        Set<String> came = new HashSet<>(now.seated());
        came.removeAll(before);
        if (going.first != null && !came.isEmpty()) {
            of(going.first).count(Count.ARRIVALS, 1);
            going.first = null;
        } else if (before.isEmpty() && came.size() == 1 && !at.isBefore(started.plus(EVERYONE_COMES_BACK))) {
            going.first = came.iterator().next();
        }
    }

    private static boolean watches(RoomMoment now, String person) {
        return ofOthers(now, person) > 0;
    }

    /** How many streams of others play at this person's. */
    private static long ofOthers(RoomMoment now, String person) {
        Watched theirs = now.watching().get(person);
        return theirs == null ? 0 : theirs.streams().stream().filter(one -> !one.sharer().equals(person)).count();
    }

    private static boolean has(RoomMoment now, String viewer, String sharer) {
        Watched theirs = now.watching().get(viewer);
        return theirs != null && theirs.streams().stream().anyMatch(one -> one.sharer().equals(sharer));
    }

    private static boolean isWatched(RoomMoment now, String person) {
        return now.present().stream().anyMatch(other -> !other.equals(person) && has(now, other, person));
    }

    private static boolean everyoneWatches(RoomMoment now, String person) {
        return now.seated().size() > FULL_HOUSE && now.seated().stream().filter(other -> !other.equals(person))
                .allMatch(other -> now.present().contains(other) && has(now, other, person));
    }

    private void night(String person, Instant at) {
        ZoneOffset offset = offsets.get(person);
        if (offset != null) {
            OffsetDateTime there = at.atOffset(offset);
            if (there.getHour() >= NIGHT_FROM && there.getHour() < NIGHT_TO) {
                of(person).nights.add(there.toLocalDate());
            }
        }
    }

    private void visit(String room, String person, Instant at) {
        ZoneOffset offset = offsets.get(person);
        if (offset == null) {
            return;
        }
        Visit visit = new Visit(room, at.atOffset(offset).toLocalDate());
        if (!visit.equals(visits.put(person, visit))) {
            of(person).day(room, visit.day());
        }
    }
}
