package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.config.XoveProperties;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.livekit.VideoRooms;
import dev.hbrauveres.xove.room.NoSeatOfferException;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.rooms.Restrictions;
import dev.hbrauveres.xove.rooms.RoomVoices;
import dev.hbrauveres.xove.rooms.Sanctions;
import dev.hbrauveres.xove.stream.RoomViews;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;

/** A request done late never undoes a newer choice, of the same app or of another one. Rooms for two. */
class LateRequestsTest {

    static final String SOFA = "S0FA0001";
    static final String GAMES = "GAMES002";
    static final String ANA = "ANA00001";
    static final String BIA = "BIA00002";
    static final String CAU = "CAU00003";

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-30T20:00:00Z"));
    final List<XoveEvent> told = new CopyOnWriteArrayList<>();
    LiveRooms rooms;

    /** One of a person's apps: it numbers what it asks, and remembers the newest move it heard of. */
    final class App {
        final String name;
        final String person;
        long number;
        long seen = clock.instant().toEpochMilli();

        App(String name, String person) {
            this.name = name;
            this.person = person;
        }

        /** A request as it leaves the app. It may arrive at any time. */
        Move asks() {
            return new Move(name, ++number, seen);
        }

        void enters(String room) {
            arrives(room, asks());
        }

        void arrives(String room, Move move) {
            LiveRooms.Entered entered = rooms.enter(room, person, null, move);
            entered.tell();
            seen = Math.max(seen, entered.moved());
        }

        void exits(String room) {
            seen = Math.max(seen, rooms.exit(room, person, asks()));
        }

        /** Its events reached it. */
        void hears() {
            LiveRooms.Whereabouts now = rooms.whereabouts(person);
            seen = Math.max(now.started(), now.last() == null ? 0 : now.last().at());
        }
    }

    final App pc = new App("the-pc-0", ANA);
    final App laptop = new App("laptop-0", ANA);

    @BeforeEach
    void setUp() {
        rooms = started();
    }

    /** As the API is right after it starts: it knows nobody's place. */
    private LiveRooms started() {
        EventPublisher publisher = mock(EventPublisher.class);
        doAnswer(call -> told.add(call.getArgument(0))).when(publisher).publishNow(any());
        XoveProperties settings = new XoveProperties(null, new XoveProperties.Room(2, null, null, null), null);
        PeopleDirectory people = new PeopleDirectory();
        LiveRooms started = new LiveRooms(settings, clock, people, publisher, mock(TaskScheduler.class), mock(VideoRooms.class),
                new RoomViews(Streams.of(settings.room(), clock), new RoomSeats(2, clock), new Watching(), people),
                mock(RoomVoices.class), mock(Sanctions.class), mock(Restrictions.class));
        List.of(ANA, BIA, CAU).forEach(started::connected);
        return started;
    }

    @Test
    void goingInLateAfterGoingOutDoesNothing() {
        Move late = pc.asks();
        pc.exits(SOFA);

        outdated(() -> pc.arrives(SOFA, late));

        assertThat(where(ANA)).isNull();
    }

    @Test
    void goingOutLateAfterGoingInAgainDoesNothing() {
        pc.enters(SOFA);
        Move late = pc.asks();
        pc.enters(SOFA);

        outdated(() -> rooms.exit(SOFA, ANA, late));

        assertThat(where(ANA)).isEqualTo(SOFA);
    }

    @Test
    void goingIntoTheRoomBeforeLateDoesNothing() {
        Move late = pc.asks();
        pc.enters(GAMES);

        outdated(() -> pc.arrives(SOFA, late));

        assertThat(where(ANA)).isEqualTo(GAMES);
    }

    @Test
    void whatWasAskedInOrderIsDoneThoughNoAnswerArrived() {
        rooms.enter(SOFA, ANA, null, pc.asks()).tell();
        rooms.enter(GAMES, ANA, null, pc.asks()).tell();
        rooms.exit(GAMES, ANA, pc.asks());
        assertThat(where(ANA)).isNull();
        rooms.enter(SOFA, ANA, null, pc.asks()).tell();
        assertThat(where(ANA)).isEqualTo(SOFA);
    }

    @Test
    void theSameRequestTwiceIsDoneOnce() {
        Move twice = pc.asks();
        pc.arrives(SOFA, twice);
        long moved = rooms.whereabouts(ANA).last().at();
        told.clear();

        LiveRooms.Entered again = rooms.enter(SOFA, ANA, null, twice);
        again.tell();
        assertThat(again.seat().status()).isEqualTo("in");
        assertThat(again.moved()).isEqualTo(moved);
        assertThat(told).isEmpty();

        laptop.hears();
        laptop.enters(GAMES);
        outdated(() -> rooms.enter(SOFA, ANA, null, twice));
        assertThat(where(ANA)).isEqualTo(GAMES);
    }

    @Test
    void goingOutTwiceDoesntUndoTheOtherAppsRoomInBetween() {
        pc.enters(SOFA);
        Move twice = pc.asks();
        rooms.exit(SOFA, ANA, twice);
        assertThat(rooms.exit(SOFA, ANA, twice)).as("nothing changed").isEqualTo(rooms.whereabouts(ANA).last().at());

        laptop.hears();
        laptop.enters(SOFA);

        outdated(() -> rooms.exit(SOFA, ANA, twice));
        assertThat(where(ANA)).isEqualTo(SOFA);
    }

    @Test
    void lateRequestsOfOneAppDontUndoWhatTheOtherChoseSince() {
        pc.enters(SOFA);
        Move lateOut = pc.asks();
        Move lateIn = pc.asks();
        laptop.hears();
        laptop.enters(SOFA);
        outdated(() -> rooms.exit(SOFA, ANA, lateOut));
        laptop.enters(GAMES);
        outdated(() -> pc.arrives(SOFA, lateIn));

        assertThat(where(ANA)).isEqualTo(GAMES);
    }

    @Test
    void whoKnowsOfTheOtherAppsChoiceMayChangeIt() {
        pc.enters(SOFA);
        laptop.hears();
        laptop.enters(SOFA);
        pc.hears();
        pc.exits(SOFA);
        assertThat(where(ANA)).isNull();

        laptop.hears();
        laptop.enters(GAMES);
        pc.hears();
        pc.enters(SOFA);
        assertThat(where(ANA)).isEqualTo(SOFA);
    }

    @Test
    void aRefusalSaysTheNewestMoveSoAskingAgainWorks() {
        pc.enters(SOFA);
        laptop.hears();
        laptop.enters(GAMES);

        assertThatThrownBy(() -> pc.enters(SOFA)).isInstanceOfSatisfying(OutdatedMoveException.class,
                no -> pc.seen = no.moved());
        pc.enters(SOFA);

        assertThat(where(ANA)).isEqualTo(SOFA);
    }

    @Test
    void goingOutOfWhereImNotIsntAMoveTheOtherAppHasToKnowOf() {
        laptop.enters(SOFA);
        pc.hears();
        pc.exits(GAMES);

        laptop.exits(SOFA);

        assertThat(where(ANA)).isNull();
    }

    @Test
    void aRefusedRequestMakesTheOnesBeforeItOldToo() {
        Move late = pc.asks();
        rooms.refused(ANA, pc.asks());
        outdated(() -> pc.arrives(SOFA, late));

        Move later = pc.asks();
        assertThatThrownBy(() -> rooms.accept(SOFA, ANA, pc.asks())).isInstanceOf(NoSeatOfferException.class);
        outdated(() -> pc.arrives(SOFA, later));
        assertThat(where(ANA)).isNull();
    }

    @Test
    void aSeatTakenLateIsRefusedAndTakenTwiceIsTakenOnce() {
        App caus = new App("caus-app", CAU);
        rooms.enter(SOFA, ANA, null, null).tell();
        rooms.enter(SOFA, BIA, null, null).tell();
        caus.enters(SOFA);
        rooms.exit(SOFA, ANA, null);
        Move takes = caus.asks();
        assertThat(rooms.accept(SOFA, CAU, takes).seat().status()).isEqualTo("in");
        assertThat(rooms.accept(SOFA, CAU, takes).seat().status()).isEqualTo("in");

        caus.exits(SOFA);
        outdated(() -> rooms.accept(SOFA, CAU, takes));
        assertThat(where(CAU)).isNull();
    }

    @Test
    void withoutTheMarkEveryRequestIsDoneAsItComes() {
        rooms.enter(SOFA, ANA, null, null).tell();
        rooms.enter(GAMES, ANA, null, null).tell();
        rooms.enter(SOFA, ANA, null, null).tell();
        assertThat(where(ANA)).isEqualTo(SOFA);
        rooms.exit(SOFA, ANA, null);
        rooms.exit(SOFA, ANA, null);
        assertThat(where(ANA)).isNull();

        pc.hears();
        pc.enters(SOFA);
        rooms.exit(SOFA, ANA, null);
        assertThat(where(ANA)).as("also beside an app that marks them").isNull();
        rooms.enter(GAMES, ANA, null, null).tell();
        assertThat(where(ANA)).isEqualTo(GAMES);
    }

    @Test
    void anAppWithoutTheMarkIsAChoiceForOneWithIt() {
        pc.enters(SOFA);
        Move late = pc.asks();
        rooms.enter(GAMES, ANA, null, null).tell();

        outdated(() -> pc.arrives(SOFA, late));

        assertThat(where(ANA)).isEqualTo(GAMES);
    }

    @Test
    void afterARestartWhatWasAskedBeforeItIsTooOldAndWhoeverAsksAgainIsHeard() {
        pc.enters(SOFA);
        long before = pc.seen;
        Move late = pc.asks();
        Move lateOut = pc.asks();
        clock.advance(Duration.ofSeconds(2));
        rooms = started();
        assertThat(rooms.whereabouts(ANA))
                .isEqualTo(new LiveRooms.Whereabouts(null, null, clock.instant().toEpochMilli()));

        outdated(() -> pc.arrives(SOFA, late));
        assertThat(where(ANA)).isNull();

        pc.hears();
        pc.enters(SOFA);
        assertThat(where(ANA)).isEqualTo(SOFA);
        assertThat(pc.seen).isGreaterThan(before);
        outdated(() -> rooms.exit(SOFA, ANA, lateOut));

        laptop.hears();
        laptop.enters(SOFA);
        outdated(() -> rooms.exit(SOFA, ANA, lateOut));
        assertThat(where(ANA)).isEqualTo(SOFA);
    }

    @Test
    void anAppCutByARestartGoesOutOfTheRoomItsLastRequestTookItInto() {
        pc.enters(SOFA);
        clock.advance(Duration.ofSeconds(2));
        rooms = started();
        long shown = pc.seen;
        pc.hears();
        rooms.enter(GAMES, ANA, null, pc.asks()).tell();

        rooms.exit(GAMES, ANA, new Move(pc.name, ++pc.number, shown));

        assertThat(where(ANA)).isNull();
    }

    @Test
    void aRefusedRequestIsStillNewerThanTheOnesBeforeIt() {
        Move late = pc.asks();
        laptop.enters(SOFA);
        outdated(() -> rooms.exit(SOFA, ANA, new Move(pc.name, ++pc.number, pc.seen)));
        long told = rooms.whereabouts(ANA).last().at();

        outdated(() -> pc.arrives(GAMES, new Move(pc.name, late.number(), told)));

        assertThat(where(ANA)).isEqualTo(SOFA);
    }

    @Test
    void movesAreInOrderEvenWithAClockThatGoesBack() {
        pc.enters(SOFA);
        long first = pc.seen;
        clock.advance(Duration.ofMinutes(-5));
        pc.enters(GAMES);

        assertThat(pc.seen).isGreaterThan(first);
    }

    @Test
    void onePersonsRequestsSayNothingOfAnothers() {
        App bias = new App(pc.name, BIA);
        pc.number = 50;
        pc.enters(SOFA);

        bias.enters(SOFA);

        assertThat(where(BIA)).isEqualTo(SOFA);
    }

    @Test
    void newsOfWhereSomeoneIsSayWhenTheyMoved() {
        pc.enters(SOFA);
        pc.enters(GAMES);
        assertThat(seatNews()).containsExactly("S0FA0001 in 1 the-pc-0", "S0FA0001 out 2 the-pc-0", "GAMES002 in 2 the-pc-0");
        told.clear();

        pc.enters(GAMES);
        assertThat(seatNews()).as("chosen again: the other app has to know").containsExactly("GAMES002 in 3 the-pc-0");
        told.clear();

        rooms.exit(GAMES, ANA);
        assertThat(seatNews()).as("put out, which nobody chose").containsExactly("GAMES002 out 3 the-pc-0");
    }

    /** What one app asked for, all at once and in any order: it ends as the last thing it asked for. */
    @Test
    void inWhateverOrderTheyArriveTheLastOneAskedForCounts() throws Exception {
        Random random = new Random(464);
        for (int round = 0; round < 300; round++) {
            List.of(SOFA, GAMES).forEach(room -> rooms.exit(room, ANA, null));
            told.clear();
            App app = new App("round-" + (1000 + round), ANA);
            app.hears();
            List<Runnable> requests = new ArrayList<>();
            String wanted = null;
            for (int i = 0; i < 6; i++) {
                if (wanted != null && random.nextInt(3) == 0) {
                    // No answer came, so it may be in either.
                    for (String room : List.of(SOFA, GAMES)) {
                        Move move = app.asks();
                        requests.add(() -> rooms.exit(room, ANA, move));
                    }
                    wanted = null;
                } else {
                    String room = random.nextBoolean() ? SOFA : GAMES;
                    Move move = app.asks();
                    requests.add(() -> rooms.enter(room, ANA, null, move).tell());
                    wanted = room;
                }
            }
            Collections.shuffle(requests, random);
            atOnce(requests);
            assertThat(where(ANA)).as("round %d", round).isEqualTo(wanted);
            assertThat(lastSeatNews(wanted)).as("round %d", round).isTrue();
        }
    }

    /** What an app hears last of its room is how it is, with the newest move there is. */
    private boolean lastSeatNews(String wanted) {
        String now = " " + (wanted == null ? "out " : "in ");
        List<String> news = told.stream().map(LateRequestsTest::seatNews).filter(n -> n != null)
                .filter(n -> wanted == null || n.startsWith(wanted)).toList();
        return news.isEmpty() ? wanted == null : news.getLast().contains(now);
    }

    private static void atOnce(List<Runnable> requests) throws Exception {
        CyclicBarrier start = new CyclicBarrier(requests.size());
        try (var threads = Executors.newFixedThreadPool(requests.size())) {
            List<Future<Object>> all = new ArrayList<>();
            for (Runnable request : requests) {
                all.add(threads.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        request.run();
                    } catch (OutdatedMoveException tooLate) {
                        // As many as are older.
                    }
                    return null;
                }));
            }
            for (Future<Object> one : all) {
                one.get(10, TimeUnit.SECONDS);
            }
        }
    }

    /** Room, place, which move it was, counted from the first, and which app asked for it. */
    private List<String> seatNews() {
        long start = clock.instant().toEpochMilli();
        return told.stream().filter(XoveEvent.InRoom.class::isInstance).map(XoveEvent.InRoom.class::cast)
                .filter(news -> news.event() instanceof XoveEvent.SeatUpdated).map(news -> {
                    XoveEvent.SeatUpdated seat = (XoveEvent.SeatUpdated) news.event();
                    return news.room() + " " + seat.status() + " " + (seat.moved() - start) + " " + seat.by();
                }).toList();
    }

    private static String seatNews(XoveEvent event) {
        return event instanceof XoveEvent.InRoom(String room, XoveEvent.SeatUpdated seat)
                ? room + " " + seat.status() + " " + seat.moved() : null;
    }

    private String where(String person) {
        return rooms.whereIs(person).map(InsideView::room).orElse(null);
    }

    private static void outdated(Runnable request) {
        assertThatThrownBy(request::run).isInstanceOf(OutdatedMoveException.class);
    }
}
