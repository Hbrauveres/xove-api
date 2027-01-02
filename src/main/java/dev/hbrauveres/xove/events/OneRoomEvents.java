package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.stream.OutsideView;
import dev.hbrauveres.xove.stream.RoomMoment;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.WasLive;
import dev.hbrauveres.xove.stream.Watched;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.stream.WhatGoesOn;
import dev.hbrauveres.xove.stream.WhoIsIn;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.scheduling.TaskScheduler;

/**
 * {@link RoomEvents} for one of the rooms people create (workspace spec 0448). The same comparison, told
 * only to those inside; and to all the room's members, who is in and what each one shares, and that how it looks from outside is another ({@link OutsideView}). Someone without a seat has no
 * stream, and is said to {@code seatLost} to be taken out of the video; someone whose last stream ended,
 * to {@code stoppedSharing}, and with when they had gone live to {@code wasLive}, however it ended.
 * {@code goesOn} hears what goes on in it each time, told or not.
 *
 * <p>Where someone stands comes with when they last moved ({@code moves}). Both are read with {@code lock}
 * held, the one going in and out holds: an app must never take an older place for a newer one.
 */
public class OneRoomEvents extends RoomEvents {

    private final String room;
    private final RoomSeats seats;
    private final Streams streams;
    private final Watching watching;
    private final EventPublisher publisher;
    private final Object lock;
    private final Supplier<Map<String, LastMove>> moves;
    private final Consumer<String> seatLost;
    private final Consumer<String> stoppedSharing;
    private final WasLive wasLive;
    private final WhatGoesOn goesOn;
    private final PeopleDirectory people;
    /** Who is live, since the first of what they have on started. */
    private final Map<String, Instant> live = new HashMap<>();
    /** How it looked from outside when its members were last told, and how many times it has changed. */
    private OutsideView outside;
    private long version;

    public OneRoomEvents(String room, RoomSeats seats, Streams streams, Watching watching, PeopleDirectory people,
                         EventPublisher publisher, TaskScheduler scheduler, Object lock,
                         Supplier<Map<String, LastMove>> moves, Consumer<String> seatLost,
                         Consumer<String> stoppedSharing, WasLive wasLive, WhatGoesOn goesOn) {
        super(seats, streams, watching, people, publisher, scheduler);
        this.room = room;
        this.seats = seats;
        this.streams = streams;
        this.watching = watching;
        this.publisher = publisher;
        this.lock = lock;
        this.moves = moves;
        this.seatLost = seatLost;
        this.stoppedSharing = stoppedSharing;
        this.wasLive = wasLive;
        this.goesOn = goesOn;
        this.people = people;
        this.outside = look();
    }

    @Override
    void beforeReading() {
        streams.endOf(person -> !seats.isSeated(person));
    }

    @Override
    RoomState read() {
        synchronized (lock) {
            return RoomState.read(seats, streams, watching, people, moves.get());
        }
    }

    @Override
    void tell(RoomState before, RoomState now) {
        before.here().keySet().stream().filter(person -> !now.here().containsKey(person)).forEach(seatLost);
        Set<String> sharing = sharers(now);
        sharers(before).stream().filter(person -> !sharing.contains(person) && now.here().containsKey(person))
                .forEach(stoppedSharing);
        whoWasLive(now);
        goesOn.in(room, moment(now));
        before.changesTo(now).forEach(event -> {
            if (event instanceof XoveEvent.StreamEnded ended) {
                // First, so that its person's apps know why before they hear it with everyone.
                streams.takeStopped(ended.code(), ended.kind()).ifPresent(by ->
                        publisher.publishNow(new XoveEvent.InRoom(room, ended.toldToItsPerson(by))));
            }
            publisher.publishNow(new XoveEvent.InRoom(room, event));
        });
        OutsideView seen = look();
        if (!seen.equals(outside)) {
            outside = seen;
            version++;
            publisher.publishNow(XoveEvent.RoomNow.of(room, WhoIsIn.of(seen), version));
        }
    }

    private void whoWasLive(RoomState now) {
        now.streams().values().forEach(stream -> live.merge(stream.code(), stream.since(),
                (one, other) -> one.isBefore(other) ? one : other));
        Set<String> sharing = sharers(now);
        Map.copyOf(live).forEach((person, since) -> {
            if (!sharing.contains(person)) {
                live.remove(person);
                wasLive.in(room, person, since);
            }
        });
    }

    /** Not the one that's told: nobody hears from it who is connected. */
    private RoomMoment moment(RoomState now) {
        Map<String, Set<StreamKind>> live = now.streams().values().stream().collect(Collectors.groupingBy(
                XoveEvent.StreamUpdated::code, Collectors.mapping(s -> StreamKind.of(s.kind()).orElseThrow(), Collectors.toSet())));
        Map<String, Watched> playing = new HashMap<>();
        watching.everything().forEach((person, all) -> {
            Set<Watched.Playing> theirs = all.streams().stream()
                    .filter(one -> live.getOrDefault(one.sharer(), Set.of()).contains(one.kind())).collect(Collectors.toSet());
            if (now.here().containsKey(person) && !theirs.isEmpty()) {
                playing.put(person, new Watched(theirs, all.fullScreen(), all.over()));
            }
        });
        Set<String> present = new HashSet<>(seats.present());
        present.retainAll(now.here().keySet());
        return new RoomMoment(Set.copyOf(now.here().keySet()), Set.copyOf(present), live, playing);
    }

    private static Set<String> sharers(RoomState state) {
        return state.streams().values().stream().map(XoveEvent.StreamUpdated::code).collect(Collectors.toSet());
    }

    private OutsideView look() {
        return OutsideView.of(seats, streams, people);
    }
}
