package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.config.XoveProperties;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.LastMove;
import dev.hbrauveres.xove.events.OneRoomEvents;
import dev.hbrauveres.xove.events.Program;
import dev.hbrauveres.xove.events.RoomPresence;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.livekit.MaySend;
import dev.hbrauveres.xove.livekit.VideoRooms;
import dev.hbrauveres.xove.room.NoSeatOfferException;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.rooms.Restriction;
import dev.hbrauveres.xove.rooms.Restrictions;
import dev.hbrauveres.xove.rooms.RoomVoices;
import dev.hbrauveres.xove.rooms.Sanctions;
import dev.hbrauveres.xove.rooms.Voice;
import dev.hbrauveres.xove.stream.InsideRoom;
import dev.hbrauveres.xove.stream.OutsideView;
import dev.hbrauveres.xove.stream.RoomViews;
import dev.hbrauveres.xove.stream.StoppedBy;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.WasLive;
import dev.hbrauveres.xove.stream.WhatGoesOn;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.stream.WhoIsIn;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

/**
 * What goes on inside every room people create (workspace spec 0448): each has its own seats, queue,
 * streams and events, with today's room's rules and numbers. A person is in one room at a time. Kept in
 * memory: after an API restart, each open app goes in again.
 *
 * <p>Who may go into a room isn't decided here ({@link InsideService}). Going in and out is one step under
 * this object's lock; telling people comes after it, so Kafka never holds the other rooms.
 */
@Component
public class LiveRooms implements RoomPresence {

    /**
     * What going in gave, when this person last moved, and the rooms it changed: {@link #tell} them once
     * nothing is held.
     */
    public record Entered(SeatStatus seat, long moved, List<InsideRoom> changed) {
        public void tell() {
            changed.forEach(room -> room.changed().run());
        }
    }

    private final XoveProperties.Room settings;
    private final Clock clock;
    private final PeopleDirectory people;
    private final EventPublisher publisher;
    private final TaskScheduler scheduler;
    private final VideoRooms video;
    private final RoomViews views;
    private final RoomVoices voices;
    private final Sanctions sanctions;
    private final Restrictions restrictions;

    /** By code: the rooms someone went into since the API started. */
    private final Map<String, InsideRoom> rooms = new HashMap<>();
    /** Who has the desktop app's stream open. */
    private final Set<String> here = new HashSet<>();
    /** Which requests are too old to be done. */
    private final Moves moves;
    private volatile WasLive wasLive = (room, person, since) -> { };
    private volatile WhatGoesOn goesOn = (room, now) -> { };
    private volatile Consumer<String> emptied = room -> { };

    public LiveRooms(XoveProperties properties, Clock clock, PeopleDirectory people, EventPublisher publisher,
                     @Qualifier("eventsScheduler") TaskScheduler scheduler, VideoRooms video, RoomViews views,
                     RoomVoices voices, Sanctions sanctions, Restrictions restrictions) {
        this.restrictions = restrictions;
        this.settings = properties.room();
        this.clock = clock;
        this.people = people;
        this.publisher = publisher;
        this.scheduler = scheduler;
        this.video = video;
        this.views = views;
        this.voices = voices;
        this.sanctions = sanctions;
        this.moves = new Moves(clock);
    }

    /** Who keeps when people were live; until it's given, nobody does. */
    @Autowired
    void tellWhoWasLive(WasLive to) {
        wasLive = to;
    }

    /** Who counts what people do; until it's given, nobody does. */
    @Autowired
    void tellWhatGoesOn(WhatGoesOn to) {
        goesOn = to;
    }

    /** Told of each room the moment nobody has a seat in it, as {@link RoomSeats} says. */
    void whenEmpty(Consumer<String> emptied) {
        this.emptied = emptied;
    }

    /**
     * A seat in this room, or a place in its queue; and out of any other.
     *
     * @param participantSid their connection to its video, if they already have one (after an API restart)
     * @param move           what the app says of this request, or null
     * @throws OutdatedMoveException when they chose something newer
     */
    public synchronized Entered enter(String room, String person, String participantSid, Move move) {
        Optional<Entered> already = already(room, person, move);
        if (already.isPresent()) {
            return already.get();
        }
        moves.mayGoIn(person, move);
        List<InsideRoom> changed = new ArrayList<>();
        rooms.forEach((code, other) -> {
            if (!code.equals(room) && other.seats().standing(person) != null) {
                putOut(other, person);
                changed.add(other);
            }
        });
        InsideRoom into = rooms.computeIfAbsent(room, this::empty);
        SeatStatus seat = into.seats().enter(person, participantSid);
        keepOnlyWhileHere(into, person);
        if (!into.seats().isSeated(person)) {
            // After an API restart someone can still be in the video, and find the room full.
            video.takeOut(room, person, () -> isInside(room, person));
        } else if (participantSid != null) {
            // Still in the video from before an API restart, which may have lost what LiveKit was to be told.
            // Not at once: their app is about to say again what it shares.
            permitSoon(room, person);
        }
        changed.add(into);
        moves.wentIn(person, move);
        return new Entered(seat, moves.of(person), changed);
    }

    /** The seat offered to them in this room; {@code move} as going in. */
    public synchronized Entered accept(String room, String person, Move move) {
        Optional<Entered> already = already(room, person, move);
        if (already.isPresent()) {
            return already.get();
        }
        moves.mayGoIn(person, move);
        moves.askedIn(person, move);
        InsideRoom into = find(room).orElseThrow(NoSeatOfferException::new);
        SeatStatus seat = into.seats().accept(person);
        keepOnlyWhileHere(into, person);
        moves.wentIn(person, move);
        return new Entered(seat, moves.of(person), List.of(into));
    }

    /** The same request twice is done once, and answered with where they stand. */
    private Optional<Entered> already(String room, String person, Move move) {
        return find(room).filter(inside -> moves.repeats(person, move))
                .map(inside -> inside.seats().standing(person))
                .map(seat -> new Entered(seat, moves.of(person), List.of()));
    }

    /** They may not go in where this asked. What their app asked before it is too old all the same. */
    public synchronized void refused(String person, Move move) {
        moves.askedIn(person, move);
    }

    /** With their app's stream closed it's as if it had just closed: nothing is kept for good. */
    private void keepOnlyWhileHere(InsideRoom room, String person) {
        if (!here.contains(person)) {
            room.seats().disconnected(person);
        }
    }

    /**
     * They go out of this room, as {@link #exit(String, String)}.
     *
     * @param move what the app says of this request, or null
     * @return when they last moved
     * @throws OutdatedMoveException when they went into a room since
     */
    public long exit(String room, String person, Move move) {
        InsideRoom left;
        long moved;
        synchronized (this) {
            moves.mayGoOut(person, move);
            moves.askedOut(person, move);
            left = rooms.get(room);
            if (left != null) {
                if (left.seats().standing(person) != null) {
                    moves.wentOut(person, move);
                }
                putOut(left, person);
            }
            moved = moves.of(person);
        }
        if (left != null) {
            left.changed().run();
        }
        return moved;
    }

    /** Out of this room, not by their choice: their seat or place, and their streams. Not being in it is fine. */
    public void exit(String room, String person) {
        find(room).ifPresent(inside -> {
            synchronized (this) {
                putOut(inside, person);
            }
            inside.changed().run();
        });
    }

    /** No longer a member of this room: out of it, and of its video whatever program they use. */
    public void noLongerMember(String room, String person) {
        exit(room, person);
        video.takeOut(room, person, () -> isInside(room, person));
    }

    /**
     * Put out of this room by who may: out of its video too, and still members, who may come back. Their apps
     * hear that it wasn't their choice. Not being in it is fine. All in one step: none of them is offered the seat
     * of another.
     *
     * @param byAdmin those of them it's done to as an admin of Xovê, and not as who looks after the room
     * @return those who were in it, or in its queue
     */
    public List<String> disconnected(String room, List<String> people, Set<String> byAdmin) {
        List<String> out = disconnected(room, people::contains, byAdmin::contains);
        // Also who only had its video open, as after an API restart.
        people.stream().filter(person -> !out.contains(person))
                .forEach(person -> video.takeOut(room, person, () -> isInside(room, person)));
        return out;
    }

    /** The same for everyone in it and in its queue, but {@code who}, the admin of Xovê who asks for it. */
    public List<String> disconnectEveryone(String room, String who) {
        return disconnected(room, person -> !person.equals(who), person -> true);
    }

    private List<String> disconnected(String room, Predicate<String> whom, Predicate<String> byAdmin) {
        List<String> out = new ArrayList<>();
        find(room).ifPresent(inside -> {
            synchronized (this) {
                inside.seats().standings().keySet().stream().filter(whom).forEach(out::add);
                out.forEach(person -> moves.disconnected(person, byAdmin.test(person)));
                out.forEach(person -> putOut(inside, person));
            }
            out.forEach(person -> video.takeOut(room, person, () -> isInside(room, person)));
            inside.changed().run();
        });
        return out;
    }

    /**
     * The whole room is restricted from this now, and it's saved; or from nothing any more, with null. What was
     * allowed again only gives back the right to send: nothing starts by it.
     */
    public void restricted(String room, Restriction.Kind kind) {
        if (kind == Restriction.Kind.CLOSED) {
            disconnected(room, person -> true, person -> true);
            closeVideoWhileClosed(room);
            return;
        }
        find(room).ifPresent(inside -> {
            if (kind == Restriction.Kind.SHARING) {
                inside.streams().all().forEach(stream ->
                        inside.streams().stopBy(StoppedBy.ADMIN, stream.code(), stream.kind()));
            }
            inside.seats().arrivals().keySet().forEach(person -> permit(room, person));
            inside.changed().run();
        });
    }

    /** Ends the video of a closed room for whoever is in it, with or without a seat; not once it's open again. */
    public void closeVideoWhileClosed(String room) {
        video.close(room, () -> !isClosed(room));
    }

    /** Nobody may be in this room now. Reads the database: never with a lock held. */
    public boolean isClosed(String room) {
        return restrictions.isClosed(room);
    }

    /**
     * These streams end, by someone who may stop them: LiveKit cuts what they send, and only each one's person is
     * told that it wasn't their choice. They may share again.
     *
     * @param byAdmin those whose streams are stopped as an admin of Xovê, and not as who looks after the room
     * @return those that were live
     */
    public List<WhoIsIn.Share> stopStreams(String room, Map<String, Set<StreamKind>> chosen, Set<String> byAdmin) {
        List<WhoIsIn.Share> stopped = new ArrayList<>();
        find(room).ifPresent(inside -> {
            chosen.forEach((person, kinds) -> {
                StoppedBy who = byAdmin.contains(person) ? StoppedBy.ADMIN : StoppedBy.MODERATOR;
                List<StreamKind> ended = kinds.stream().sorted()
                        .filter(kind -> inside.streams().stopBy(who, person, kind)).toList();
                if (!ended.isEmpty()) {
                    video.cut(room, person, ended, () -> toldMaySend(room, person));
                }
                ended.forEach(kind -> stopped.add(new WhoIsIn.Share(person, kind.id())));
            });
            inside.changed().run();
        });
        return stopped;
    }

    /** The same with every stream in it, but those of {@code who}, the admin of Xovê who asks for it. */
    public List<WhoIsIn.Share> stopEveryStream(String room, String who) {
        Map<String, Set<StreamKind>> all = new HashMap<>();
        find(room).ifPresent(inside -> inside.streams().all().stream().filter(stream -> !stream.code().equals(who))
                .forEach(stream -> all.computeIfAbsent(stream.code(), p -> new HashSet<>()).add(stream.kind())));
        return stopStreams(room, all, all.keySet());
    }

    /** Their microphone is off, until they turn it on again. Their apps are told if it was on. */
    public void turnOffMicrophone(String room, String person) {
        video.muteMicrophone(room, person,
                () -> publisher.publishNow(new XoveEvent.MicrophoneOff(person, room)));
    }

    /** The same with the sound of their screen. */
    public void muteScreen(String room, String person) {
        video.muteScreen(room, person,
                () -> publisher.publishNow(new XoveEvent.StreamMuted(person, room, StreamKind.SCREEN.id())));
    }

    /** They may share no more in this room, and it's saved: LiveKit cuts that, and their streams end. Their seat stays. */
    public void maySendLess(String room, String person) {
        permit(room, person);
        find(room).ifPresent(inside -> {
            inside.streams().endOf(person::equals);
            inside.changed().run();
        });
    }

    /** Can't come into this room in any way. Reads the database: never with a lock held. */
    public boolean isBanned(String room, String person) {
        return sanctions.ban(room, person).isPresent();
    }

    /** The room was deleted: everyone is out. */
    public void close(String room) {
        InsideRoom gone;
        synchronized (this) {
            gone = rooms.remove(room);
            if (gone != null) {
                gone.seats().standings().keySet().forEach(person -> putOut(gone, person));
            }
        }
        // Before each of them is taken out one by one, which can take a slow LiveKit a while.
        video.close(room);
        if (gone != null) {
            gone.changed().run();
        }
    }

    /** What goes on in this room, if someone went into it since the API started. */
    public synchronized Optional<InsideRoom> find(String room) {
        return Optional.ofNullable(rooms.get(room));
    }

    /** Has a seat in this room. */
    public boolean isInside(String room, String person) {
        return find(room).filter(inside -> inside.seats().isSeated(person)).isPresent();
    }

    /** What LiveKit lets them send there now. Reads the database: never with a lock held. */
    public MaySend maySend(String room, String person) {
        if (sanctions.timeOut(room, person).isPresent()) {
            return MaySend.NOTHING;
        }
        Restriction.Kind restricted = restrictions.of(room).map(Restriction::kind).orElse(null);
        if (restricted == Restriction.Kind.CLOSED) {
            return MaySend.NOTHING;
        }
        MaySend may = maySpeak(room, person) ? MaySend.EVERYTHING : MaySend.NO_MICROPHONE;
        return restricted == Restriction.Kind.SHARING ? may.withoutStreams(EnumSet.allOf(StreamKind.class)) : may;
    }

    /** The same, for LiveKit: whoever counts for how long they talk learns it with it. */
    public MaySend toldMaySend(String room, String person) {
        MaySend may = maySend(room, person);
        goesOn.maySpeak(room, person, may.voice());
        return may;
    }

    /** By its owner's choice, and what they share now; a time-out and a restriction are apart. Reads the database, as above. */
    public boolean maySpeak(String room, String person) {
        return switch (voices.of(room)) {
            case EVERYONE -> true;
            case STREAMS -> find(room).stream().flatMap(inside -> inside.streams().all().stream())
                    .anyMatch(stream -> stream.code().equals(person));
            case NOBODY -> false;
        };
    }

    /** What they may send now is told to LiveKit, which cuts what's no longer allowed. */
    public void permit(String room, String person) {
        video.permit(room, person, () -> toldMaySend(room, person));
    }

    public void permitSoon(String room, String person) {
        video.permitSoon(room, person, () -> toldMaySend(room, person));
    }

    /** The owner chose who speaks, and it's saved: it counts for everyone in the room. */
    public void voiceChanged(String room) {
        find(room).ifPresent(inside -> inside.seats().arrivals().keySet().forEach(person -> permit(room, person)));
    }

    /**
     * Their screen or camera is live, and the room was told. Where only who shares speaks, LiveKit lets them
     * before this returns: their app may open the microphone as soon as it's answered.
     */
    public void startedSharing(String room, String person) {
        if (voices.of(room) == Voice.STREAMS) {
            video.permitNow(room, person, () -> toldMaySend(room, person));
        }
    }

    /** How this room looks to a member who isn't in it. Nobody went into it yet: it's empty. */
    public OutsideView look(String room) {
        return find(room).map(views::outside).orElseGet(() -> OutsideView.empty(settings.seats()));
    }

    /** Who is in it and what they share, from memory only. */
    public WhoIsIn outside(String room) {
        return find(room).map(inside -> WhoIsIn.of(views.outside(inside))).orElse(WhoIsIn.NOBODY);
    }

    /** Where someone is, or null for nowhere; their last move, or null for none; and when the API started. */
    public record Whereabouts(InsideView inside, LastMove last, long started) {
    }

    /** Both read in one step: what an app compares its answers with. */
    public synchronized Whereabouts whereabouts(String person) {
        return new Whereabouts(whereIs(person).orElse(null), moves.last(person), moves.started());
    }

    /** The room this person is in, or waiting for; what goes on in it only with a seat. */
    public synchronized Optional<InsideView> whereIs(String person) {
        for (Map.Entry<String, InsideRoom> each : rooms.entrySet()) {
            InsideRoom room = each.getValue();
            SeatStatus seat = room.seats().standing(person);
            if (seat != null) {
                return Optional.of(new InsideView(each.getKey(), seat,
                        "in".equals(seat.status()) ? views.of(room, person) : null));
            }
        }
        return Optional.empty();
    }

    @Override
    public Program program() {
        return Program.APP;
    }

    @Override
    public void connected(String person) {
        whenHere(person, true);
    }

    @Override
    public void disconnected(String person) {
        whenHere(person, false);
    }

    /** Their name or picture is another: the room they're in tells it. */
    public void shownAnew(String person) {
        List<InsideRoom> theirs;
        synchronized (this) {
            theirs = roomsOf(person);
        }
        theirs.forEach(room -> room.changed().run());
    }

    /** Called with this object's lock held. */
    private List<InsideRoom> roomsOf(String person) {
        return rooms.values().stream().filter(room -> room.seats().standing(person) != null).toList();
    }

    private void whenHere(String person, boolean open) {
        List<InsideRoom> theirs;
        synchronized (this) {
            if (open) {
                here.add(person);
            } else {
                here.remove(person);
            }
            theirs = roomsOf(person);
            theirs.forEach(room -> {
                if (open) {
                    room.seats().connected(person);
                } else {
                    room.seats().disconnected(person);
                }
            });
        }
        theirs.forEach(room -> room.changed().run());
    }

    private static void putOut(InsideRoom room, String person) {
        room.seats().leave(person);
        room.streams().endOf(person::equals);
        room.watching().clear(person);
    }

    private InsideRoom empty(String room) {
        RoomSeats seats = new RoomSeats(settings.seats(), clock, () -> emptied.accept(room));
        Streams streams = Streams.of(settings, clock);
        Watching watching = new Watching();
        OneRoomEvents events = new OneRoomEvents(room, seats, streams, watching, people, publisher, scheduler,
                this, moves::all, person -> video.takeOut(room, person, () -> isInside(room, person)),
                person -> permit(room, person), (code, person, since) -> wasLive.in(code, person, since),
                (code, now) -> goesOn.in(code, now));
        return new InsideRoom(seats, streams, watching, events::changed);
    }
}
