package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.stream.SharingConnection;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.stream.StreamQualities;
import dev.hbrauveres.xove.stream.StreamSettings;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the room's events say, from what changed (workspace spec 0282). */
class RoomStateTest {

    static final String ANA = "ANA00001";
    static final String BIA = "BIA00002";
    static final String CAU = "CAU00003";

    MutableClock clock;
    RoomSeats seats;
    Streams streams;
    Watching watching;
    PeopleDirectory people;
    RoomState before;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-04T20:00:00Z"));
        seats = new RoomSeats(2, clock);
        streams = new Streams(6, StreamQualities.parse("1080p:12,720p:3.5", "720p:4"), clock);
        watching = new Watching();
        people = new PeopleDirectory();
        people.remember(ANA, "Ana", 0);
        people.remember(BIA, "Bia", 2);
        before = RoomState.EMPTY;
    }

    /** The events since the last call, by name. */
    List<String> changes() {
        RoomState now = RoomState.read(seats, streams, watching, people);
        List<String> names = before.changesTo(now).stream().map(XoveEvent::type).toList();
        before = now;
        return names;
    }

    @Test
    void anEmptyRoomSaysHowFullItIsOnce() {
        assertThat(changes()).containsExactly("seats.updated");
        assertThat(changes()).isEmpty();
    }

    @Test
    void enteringGivesASeatAnArrivalAndTheSeatsCount() {
        changes();
        seats.enter(ANA);

        assertThat(changes()).containsExactly("seats.updated", "person.arrived", "seat.updated");
    }

    @Test
    void aStreamStartsChangesAndEnds() {
        seats.enter(ANA);
        changes();

        streams.start(ANA, StreamKind.SCREEN, new SharingConnection("PA", "TR"), StreamSettings.defaultFor(StreamKind.SCREEN));
        assertThat(changes()).containsExactly("stream.updated");
        streams.stop(ANA, StreamKind.SCREEN);
        assertThat(changes()).containsExactly("stream.ended");
    }

    @Test
    void aRenameUpdatesTheStreamAndTheArrivalOnTheirNextChange() {
        seats.enter(ANA);
        streams.start(ANA, StreamKind.CAMERA, new SharingConnection("PA", "TR"), StreamSettings.defaultFor(StreamKind.CAMERA));
        changes();

        people.renamed(ANA, "Ana Clara");

        RoomState now = RoomState.read(seats, streams, watching, people);
        List<XoveEvent> events = before.changesTo(now);
        assertThat(events).extracting(XoveEvent::type).containsExactly("stream.updated", "person.arrived");
        assertThat(events.getFirst()).isInstanceOfSatisfying(XoveEvent.StreamUpdated.class,
                s -> assertThat(s.name()).isEqualTo("Ana Clara"));
    }

    @Test
    void theQueueMovesAndTheOfferIsToldOnceAsItsSecondsGoDown() {
        seats.enter(ANA);
        seats.enter(BIA);
        seats.enter(CAU);
        changes();

        seats.cancel(ANA);
        seats.connected(BIA);
        seats.disconnected(BIA);
        clock.advance(Duration.ofSeconds(30));
        List<String> freed = changes();
        assertThat(freed).contains("person.left", "seat.updated");
        clock.advance(Duration.ofSeconds(5));
        assertThat(changes()).isEmpty();
    }

    @Test
    void someoneWithNoSeatAndNoPlaceIsOut() {
        seats.enter(ANA);
        seats.connected(ANA);
        changes();

        seats.disconnected(ANA);
        clock.advance(Duration.ofSeconds(30));
        RoomState now = RoomState.read(seats, streams, watching, people);

        assertThat(before.changesTo(now)).filteredOn(e -> e instanceof XoveEvent.SeatUpdated)
                .singleElement().isEqualTo(new XoveEvent.SeatUpdated(ANA, "out", null, null, null, null, null, null, null));
    }

    @Test
    void watchingIsToldAndCleared() {
        seats.enter(ANA);
        seats.enter(BIA);
        streams.start(ANA, StreamKind.SCREEN, new SharingConnection("PA", "TR"), StreamSettings.defaultFor(StreamKind.SCREEN));
        changes();

        watching.watch(BIA, ANA, StreamKind.SCREEN);
        assertThat(changes()).containsExactly("watch.updated");
        watching.clear(BIA);
        assertThat(changes()).containsExactly("watch.cleared");
    }
}
