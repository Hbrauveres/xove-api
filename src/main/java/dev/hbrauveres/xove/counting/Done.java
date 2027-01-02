package dev.hbrauveres.xove.counting;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeMap;
import java.util.TreeSet;

/** What one person did that isn't in the database yet. Not safe for two threads: {@link Counting} holds it. */
final class Done {

    /** What can be done in a row. */
    enum Run {
        LIVE(Count.LONGEST_LIVE), WATCHING(Count.LONGEST_WATCH);

        final Count longest;

        Run(Count longest) {
            this.longest = longest;
        }
    }

    /**
     * A part of a time in a row.
     *
     * @param millis  how long it was, without its gaps
     * @param watched someone watched during it
     */
    record Part(Instant from, Instant to, long millis, boolean watched) {

        boolean goesOnWith(Part next) {
            return !next.from.isAfter(to.plus(Counting.GAP));
        }

        Part and(Part next) {
            return new Part(from, next.to.isAfter(to) ? next.to : to, millis + next.millis, watched || next.watched);
        }
    }

    final Map<Count, Long> counts = new EnumMap<>(Count.class);
    final Map<Run, List<Part>> runs = new EnumMap<>(Run.class);
    final NavigableSet<LocalDate> nights = new TreeSet<>();
    /** By room. */
    final Map<String, NavigableSet<LocalDate>> days = new TreeMap<>();
    final Map<Achievement, Instant> earned = new EnumMap<>(Achievement.class);

    void count(Count what, long amount) {
        if (amount > 0) {
            counts.merge(what, amount, what.most ? Math::max : Long::sum);
        }
    }

    void run(Run what, Part part) {
        List<Part> parts = runs.computeIfAbsent(what, w -> new ArrayList<>());
        if (!parts.isEmpty() && parts.getLast().goesOnWith(part)) {
            parts.set(parts.size() - 1, parts.getLast().and(part));
        } else {
            parts.add(part);
        }
    }

    void day(String room, LocalDate day) {
        days.computeIfAbsent(room, r -> new TreeSet<>()).add(day);
    }

    void earn(Achievement what, Instant at) {
        earned.putIfAbsent(what, at);
    }

    /** What came after this is added to it. */
    void then(Done later) {
        later.counts.forEach(this::count);
        later.runs.forEach((what, parts) -> parts.forEach(part -> run(what, part)));
        nights.addAll(later.nights);
        later.days.forEach((room, theirs) -> theirs.forEach(day -> day(room, day)));
        later.earned.forEach(this::earn);
    }
}
