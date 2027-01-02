package dev.hbrauveres.xove.stream;

import dev.hbrauveres.xove.config.XoveProperties;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The live streams of the room (spec 0060). Plain Java: no Spring, no HTTP, no database.
 *
 * Rules:
 * - up to {@link #places()} streams at once (the room's setting, spec 0191); each is one person's screen or camera;
 * - a person has at most one of each; starting the same kind again replaces their own
 *   (a reconnect, or registering again after an API restart) and keeps its start time;
 * - nobody is pushed out: when the places are full, starting is refused;
 * - only its person can change or stop a stream; stopping one you don't have is a no-op;
 * - LiveKit reports end a stream when they're about its track, or all of a person's
 *   streams when they're about its connection (spec 0038).
 *
 * State lives in memory, so an API restart empties it; browsers still sending
 * register their streams again.
 */
public class Streams {

    private final int places;
    private final StreamQualities qualities;
    private final Clock clock;
    private final List<Stream> streams = new ArrayList<>();
    /** How many stopped tracks are remembered. */
    private static final int MOST_STOPPED = 100;
    /** The tracks a moderator stopped, the oldest first: none of them is registered again. */
    private final Set<String> stoppedTracks = new LinkedHashSet<>();
    /** Whose stream of which kind a moderator stopped, until its person is told. */
    private final Map<String, StoppedBy> toldStopped = new HashMap<>();

    /** A room's streams, with as many places and the qualities the settings say (specs 0191, 0386). */
    public static Streams of(XoveProperties.Room settings, Clock clock) {
        return new Streams(settings.streamPlaces(),
                StreamQualities.parse(settings.screenQualities(), settings.cameraQualities()), clock);
    }

    public Streams(int places, StreamQualities qualities, Clock clock) {
        this.places = places;
        this.qualities = qualities;
        this.clock = clock;
    }

    /** How many streams can be live at once. */
    public int places() {
        return places;
    }

    /** Every live stream, oldest first. */
    public synchronized List<Stream> all() {
        return streams.stream().sorted(Comparator.comparing(Stream::since)).toList();
    }

    public synchronized int free() {
        return places - streams.size();
    }

    /**
     * @throws IllegalArgumentException when the connection is incomplete or the settings don't fit the kind
     * @throws StreamsFullException     when all the places are taken by others
     * @throws StreamStoppedException   when a moderator stopped this very track
     */
    public synchronized Stream start(String code, StreamKind kind,
                                     SharingConnection connection, StreamSettings settings) {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(kind, "kind");
        if (connection == null || !connection.isComplete()) {
            throw new IllegalArgumentException("The stream's connection and track are required");
        }
        if (settings == null || !settings.isValidFor(kind)) {
            throw new IllegalArgumentException(StreamSettings.invalidFor(kind));
        }
        if (stoppedTracks.contains(connection.trackSid())) {
            throw new StreamStoppedException();
        }
        settings = qualities.fit(kind, settings);
        int mine = indexOf(code, kind);
        if (mine >= 0) {
            Stream again = streams.get(mine).with(connection, settings);
            streams.set(mine, again);
            return again;
        }
        if (streams.size() >= places) {
            throw new StreamsFullException(places);
        }
        toldStopped.remove(keyOf(code, kind.id()));
        Stream stream = new Stream(code, kind, connection, settings, clock.instant(), null, null, true);
        streams.add(stream);
        return stream;
    }

    /** With whether Home may show a picture of it, or null for as it was: a new stream's may be shown. */
    public synchronized Stream start(String code, StreamKind kind, SharingConnection connection,
                                     StreamSettings settings, Boolean preview) {
        Stream stream = start(code, kind, connection, settings);
        return preview == null ? stream : preview(code, kind, preview);
    }

    /** Its person lets Home show a picture of it, or doesn't. */
    public synchronized Stream preview(String code, StreamKind kind, boolean on) {
        int mine = indexOf(code, kind);
        if (mine < 0) {
            throw new NotYourStreamException();
        }
        Stream stream = streams.get(mine).with(on);
        streams.set(mine, stream);
        return stream;
    }

    /** Its person sends the stream with new settings. */
    public synchronized void changeSettings(String code, StreamKind kind, StreamSettings settings) {
        int mine = indexOf(code, kind);
        if (mine < 0) {
            throw new NotYourStreamException();
        }
        if (settings == null || !settings.isValidFor(kind)) {
            throw new IllegalArgumentException(StreamSettings.invalidFor(kind));
        }
        Stream stream = streams.get(mine);
        streams.set(mine, stream.with(stream.connection(), qualities.fit(kind, settings)));
    }

    /** Its person's app gives it a new cover. */
    public synchronized void cover(String code, StreamKind kind, Cover cover) {
        int mine = indexOf(code, kind);
        if (mine < 0) {
            throw new NotYourStreamException();
        }
        streams.set(mine, streams.get(mine).with(cover));
    }

    /** This person's live stream of that kind. */
    public synchronized Optional<Stream> find(String code, StreamKind kind) {
        int theirs = indexOf(code, kind);
        return theirs < 0 ? Optional.empty() : Optional.of(streams.get(theirs));
    }

    /**
     * A new still of {@code of}, in place of its last.
     *
     * @return false, and it isn't kept, when its person turned that off meanwhile
     * @throws NotYourStreamException when that stream ended meanwhile, even if another of its kind started
     */
    public synchronized boolean still(Stream of, Still still) {
        int mine = indexOf(of.code(), of.kind());
        if (mine < 0 || !streams.get(mine).since().equals(of.since())
                || !streams.get(mine).connection().equals(of.connection())) {
            throw new NotYourStreamException();
        }
        if (!streams.get(mine).preview()) {
            return false;
        }
        streams.set(mine, streams.get(mine).with(still));
        return true;
    }

    /** Nobody looks at it any more. */
    public synchronized void noStill(String code, StreamKind kind) {
        int theirs = indexOf(code, kind);
        if (theirs >= 0) {
            streams.set(theirs, streams.get(theirs).with((Still) null));
        }
    }

    public synchronized void stop(String code, StreamKind kind) {
        streams.removeIf(s -> s.isOf(code, kind));
    }

    /**
     * The same, by someone who may stop theirs. A request of its app that was on its way doesn't bring it back;
     * sharing again does.
     *
     * @return whether it was live
     */
    public synchronized boolean stopBy(StoppedBy who, String code, StreamKind kind) {
        int theirs = indexOf(code, kind);
        if (theirs < 0) {
            return false;
        }
        if (stoppedTracks.size() >= MOST_STOPPED) {
            stoppedTracks.remove(stoppedTracks.iterator().next());
        }
        stoppedTracks.add(streams.remove(theirs).connection().trackSid());
        toldStopped.put(keyOf(code, kind.id()), who);
        return true;
    }

    /** Who ended this stream, when it wasn't its person: said once for each, to whoever tells them. */
    public synchronized Optional<StoppedBy> takeStopped(String code, String kind) {
        return Optional.ofNullable(toldStopped.remove(keyOf(code, kind)));
    }

    private static String keyOf(String code, String kind) {
        return code + ":" + kind;
    }

    /** Ends every stream of the people this says are out. */
    public synchronized void endOf(Predicate<String> out) {
        streams.removeIf(s -> out.test(s.code()));
    }

    /**
     * LiveKit says one of this person's connections left the room.
     *
     * @return true if that ended any stream
     */
    public synchronized boolean connectionLeft(String code, String participantSid) {
        return streams.removeIf(s -> s.code().equals(code)
                && s.connection().participantSid().equals(participantSid));
    }

    /**
     * LiveKit says this person stopped publishing a track.
     *
     * @return true if that ended a stream
     */
    public synchronized boolean trackUnpublished(String code, String trackSid) {
        return streams.removeIf(s -> s.code().equals(code) && s.connection().trackSid().equals(trackSid));
    }

    private int indexOf(String code, StreamKind kind) {
        for (int i = 0; i < streams.size(); i++) {
            if (streams.get(i).isOf(code, kind)) {
                return i;
            }
        }
        return -1;
    }

    /** Ends every stream. Only for tests, which share one list across a Spring context. */
    synchronized void clear() {
        streams.clear();
        stoppedTracks.clear();
        toldStopped.clear();
    }
}
