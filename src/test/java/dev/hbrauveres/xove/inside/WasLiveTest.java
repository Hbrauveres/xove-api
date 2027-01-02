package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.config.XoveProperties;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.livekit.VideoRooms;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.rooms.Restriction;
import dev.hbrauveres.xove.rooms.Restrictions;
import dev.hbrauveres.xove.rooms.RoomVoices;
import dev.hbrauveres.xove.rooms.Sanctions;
import dev.hbrauveres.xove.stream.RoomViews;
import dev.hbrauveres.xove.stream.SharingConnection;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.stream.StreamSettings;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.scheduling.TaskScheduler;

/** When someone stops being live, and since when they were: once, however it ends (workspace #455). */
class WasLiveTest {

    static final String SOFA = "S0FA0001";
    static final String GAMES = "GAMES002";
    static final String ANA = "ANA00001";
    static final String BIA = "BIA00002";

    record Told(String room, String person, Instant since) {
    }

    final Instant start = Instant.parse("2027-01-01T20:00:00Z");
    final MutableClock clock = new MutableClock(start);
    final List<Told> told = new ArrayList<>();
    LiveRooms rooms;

    @BeforeEach
    void setUp() {
        XoveProperties settings = new XoveProperties(null, new XoveProperties.Room(4, null, null, null), null);
        PeopleDirectory people = new PeopleDirectory();
        rooms = new LiveRooms(settings, clock, people, mock(EventPublisher.class), mock(TaskScheduler.class),
                mock(VideoRooms.class),
                new RoomViews(Streams.of(settings.room(), clock), new RoomSeats(4, clock), new Watching(), people),
                mock(RoomVoices.class), mock(Sanctions.class), mock(Restrictions.class));
        rooms.tellWhoWasLive((room, person, since) -> told.add(new Told(room, person, since)));
        for (String person : List.of(ANA, BIA)) {
            rooms.connected(person);
            rooms.enter(SOFA, person, null, null).tell();
            // A seat that's never used in the video would run out.
            rooms.find(SOFA).orElseThrow().seats().joined(person, "PA_1");
        }
        share(ANA, StreamKind.SCREEN);
    }

    @Test
    void aScreenAndACameraAreOneTimeFromTheFirstToTheLast() {
        clock.advance(Duration.ofMinutes(5));
        share(ANA, StreamKind.CAMERA);
        stop(ANA, StreamKind.SCREEN);
        assertThat(told).isEmpty();

        stop(ANA, StreamKind.CAMERA);
        assertThat(told).containsExactly(new Told(SOFA, ANA, start));
    }

    @Test
    void theNextTimeIsAnother() {
        stop(ANA, StreamKind.SCREEN);
        clock.advance(Duration.ofMinutes(5));
        share(ANA, StreamKind.SCREEN);
        stop(ANA, StreamKind.SCREEN);

        assertThat(told).containsExactly(new Told(SOFA, ANA, start), new Told(SOFA, ANA, start.plusSeconds(300)));
    }

    @Test
    void aReconnectionIsTheSameTime() {
        clock.advance(Duration.ofMinutes(5));
        share(ANA, StreamKind.SCREEN);
        stop(ANA, StreamKind.SCREEN);

        assertThat(told).containsExactly(new Told(SOFA, ANA, start));
    }

    @ParameterizedTest
    @ValueSource(strings = {"goes out", "goes into another room", "is no longer a member", "closes the app", "the room is deleted",
            "is disconnected", "is disconnected with others", "is timed out", "is stopped by a moderator"})
    void howeverItEndsItIsToldOnce(String how) {
        Map<String, Consumer<LiveRooms>> ways = Map.of(
                "goes out", live -> live.exit(SOFA, ANA),
                "goes into another room", live -> live.enter(GAMES, ANA, null, null).tell(),
                "is no longer a member", live -> live.noLongerMember(SOFA, ANA),
                "closes the app", live -> {
                    live.disconnected(ANA);
                    clock.advance(Duration.ofSeconds(30));
                    live.find(SOFA).orElseThrow().changed().run();
                },
                "the room is deleted", live -> live.close(SOFA),
                "is disconnected", live -> live.disconnected(SOFA, List.of(ANA), Set.of()),
                "is disconnected with others", live -> live.disconnected(SOFA, List.of(BIA, ANA), Set.of()),
                "is stopped by a moderator", live -> live.stopStreams(SOFA, Map.of(ANA, Set.of(StreamKind.SCREEN)), Set.of()),
                "is timed out", live -> live.maySendLess(SOFA, ANA));

        ways.get(how).accept(rooms);

        assertThat(told).containsExactly(new Told(SOFA, ANA, start));
    }

    @Test
    void withOneOfTwoStreamsStoppedByAModeratorTheyAreStillLive() {
        share(ANA, StreamKind.CAMERA);

        rooms.stopStreams(SOFA, Map.of(ANA, Set.of(StreamKind.SCREEN)), Set.of());
        assertThat(told).isEmpty();

        rooms.stopStreams(SOFA, Map.of(ANA, Set.of(StreamKind.SCREEN, StreamKind.CAMERA)), Set.of());
        assertThat(told).containsExactly(new Told(SOFA, ANA, start));
    }

    /** Each once, also when it's closed right after. */
    @ParameterizedTest
    @EnumSource(value = Restriction.Kind.class, names = {"SHARING", "CLOSED"})
    void aRestrictionThatEndsStreamsTellsOfEveryoneWhoWasLive(Restriction.Kind kind) {
        clock.advance(Duration.ofMinutes(1));
        share(BIA, StreamKind.SCREEN);

        rooms.restricted(SOFA, kind);
        rooms.restricted(SOFA, Restriction.Kind.CLOSED);
        rooms.restricted(SOFA, null);

        assertThat(told).containsExactlyInAnyOrder(new Told(SOFA, ANA, start), new Told(SOFA, BIA, start.plusSeconds(60)));
    }

    @Test
    void withNobodyNewWhoIsLiveStaysLive() {
        rooms.restricted(SOFA, Restriction.Kind.PEOPLE);

        assertThat(told).isEmpty();
    }

    private void share(String person, StreamKind kind) {
        var inside = rooms.find(SOFA).orElseThrow();
        inside.streams().start(person, kind, new SharingConnection("PA_1", "TR_" + kind), StreamSettings.defaultFor(kind));
        inside.changed().run();
    }

    private void stop(String person, StreamKind kind) {
        var inside = rooms.find(SOFA).orElseThrow();
        inside.streams().stop(person, kind);
        inside.changed().run();
    }
}
