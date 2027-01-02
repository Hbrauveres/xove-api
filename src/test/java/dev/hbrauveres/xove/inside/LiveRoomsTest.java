package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.config.XoveProperties;
import dev.hbrauveres.xove.events.Audience;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.Program;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.livekit.MaySend;
import dev.hbrauveres.xove.livekit.VideoRooms;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.rooms.Restriction;
import dev.hbrauveres.xove.rooms.Restrictions;
import dev.hbrauveres.xove.rooms.RoomVoices;
import dev.hbrauveres.xove.rooms.Sanctions;
import dev.hbrauveres.xove.rooms.TimeOut;
import dev.hbrauveres.xove.rooms.Voice;
import dev.hbrauveres.xove.stream.Cover;
import dev.hbrauveres.xove.stream.CoverTest;
import dev.hbrauveres.xove.stream.InsideRoom;
import dev.hbrauveres.xove.stream.OutsideView;
import dev.hbrauveres.xove.stream.RoomViews;
import dev.hbrauveres.xove.stream.SharingConnection;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.stream.StreamSettings;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.stream.WhoIsIn;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;

/** Two rooms side by side, and a person in one at a time (workspace spec 0448). Seats for two each. */
class LiveRoomsTest {

    static final String SOFA = "S0FA0001";
    static final String GAMES = "GAMES002";
    static final String ANA = "ANA00001";
    static final String BIA = "BIA00002";
    static final String CAU = "CAU00003";

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-28T20:00:00Z"));
    final List<XoveEvent> told = new CopyOnWriteArrayList<>();
    final VideoRooms video = mock(VideoRooms.class);
    final RoomVoices voices = mock(RoomVoices.class);
    final Sanctions sanctions = mock(Sanctions.class);
    final Restrictions restrictions = mock(Restrictions.class);
    final PeopleDirectory people = new PeopleDirectory();
    LiveRooms rooms;

    @BeforeEach
    void setUp() {
        EventPublisher publisher = mock(EventPublisher.class);
        doAnswer(call -> told.add(call.getArgument(0))).when(publisher).publishNow(any());
        XoveProperties settings = new XoveProperties(null, new XoveProperties.Room(2, null, null, null), null);
        rooms = new LiveRooms(settings, clock, people, publisher, mock(TaskScheduler.class), video,
                new RoomViews(Streams.of(settings.room(), clock), new RoomSeats(2, clock), new Watching(), people), voices, sanctions,
                restrictions);
        for (String person : List.of(ANA, BIA, CAU)) {
            rooms.connected(person);
        }
    }

    @Test
    void aRestrictionSaysWhatMayBeSentWhateverTheRoomsVoice() {
        go(ANA, SOFA);
        when(voices.of(SOFA)).thenReturn(Voice.EVERYONE);
        List<String> withSharing = restricted(Restriction.Kind.SHARING);
        List<String> withPeople = restricted(Restriction.Kind.PEOPLE);
        List<String> withClosed = restricted(Restriction.Kind.CLOSED);
        when(voices.of(SOFA)).thenReturn(Voice.STREAMS);

        assertThat(withSharing).containsExactly("microphone");
        assertThat(withPeople).containsExactlyElementsOf(MaySend.EVERYTHING.sources());
        assertThat(withClosed).isEmpty();
        assertThat(restricted(Restriction.Kind.SHARING)).as("nobody streams, so nobody speaks").isEmpty();
    }

    @Test
    void liftedOnlyTheRightToSendComesBackAndNothingStarts() {
        go(ANA, SOFA);
        go(BIA, SOFA);

        rooms.restricted(SOFA, null);

        verify(video).permit(eq(SOFA), eq(ANA), any());
        verify(video).permit(eq(SOFA), eq(BIA), any());
        assertThat(rooms.find(SOFA).orElseThrow().streams().all()).isEmpty();
    }

    @Test
    void closedEveryoneIsOutAndNobodyIsOfferedASeat() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        go(CAU, SOFA);

        rooms.restricted(SOFA, Restriction.Kind.CLOSED);

        assertThat(rooms.find(SOFA).orElseThrow().seats().standings()).isEmpty();
        verify(video).close(eq(SOFA), any());
    }

    @Test
    void everyoneButWhoAsksIsPutOutAndStopped() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        go(CAU, SOFA);
        share(ANA, SOFA);
        share(BIA, SOFA);

        assertThat(rooms.stopEveryStream(SOFA, ANA)).containsExactly(new WhoIsIn.Share(BIA, "screen"));
        assertThat(rooms.disconnectEveryone(SOFA, ANA)).containsExactlyInAnyOrder(BIA, CAU);

        assertThat(rooms.isInside(SOFA, ANA)).isTrue();
        assertThat(rooms.outside(SOFA).streams()).containsExactly(screen(ANA));
    }

    private List<String> restricted(Restriction.Kind kind) {
        when(restrictions.of(SOFA)).thenReturn(Optional.of(new Restriction(kind, null, null)));
        return rooms.maySend(SOFA, ANA).sources();
    }

    @Test
    void nothingOfOneRoomShowsInAnother() {
        people.remember(ANA, "Ana", 0);
        go(ANA, SOFA);
        go(BIA, GAMES);
        share(ANA, SOFA);
        rooms.find(SOFA).orElseThrow().watching().watch(ANA, ANA, StreamKind.SCREEN);

        InsideView anas = rooms.whereIs(ANA).orElseThrow();
        InsideView bias = rooms.whereIs(BIA).orElseThrow();
        assertThat(anas.room()).isEqualTo(SOFA);
        assertThat(anas.view().here()).extracting(h -> h.code()).containsExactly(ANA);
        assertThat(anas.view().streams()).hasSize(1);
        assertThat(anas.view().watching()).hasSize(1);
        assertThat(bias.room()).isEqualTo(GAMES);
        assertThat(bias.view().here()).extracting(h -> h.code()).containsExactly(BIA);
        assertThat(bias.view().streams()).isEmpty();
        assertThat(bias.view().watching()).isEmpty();
        assertThat(rooms.outside(SOFA)).isEqualTo(new WhoIsIn(List.of(face(ANA, "Ana")), List.of(screen(ANA))));
        assertThat(rooms.outside(GAMES)).isEqualTo(new WhoIsIn(List.of(face(BIA, "Member")), List.of()));
    }

    @Test
    void eachRoomTellsItsOwnPeopleAndItsMembersOnlyWhoIsInAndWhatTheyShare() {
        go(ANA, SOFA);
        told.clear();

        share(ANA, SOFA);

        assertThat(told).extracting(XoveEvent::type).containsExactly("stream.updated", "room.now");
        assertThat(told).extracting(XoveEvent::audience).containsExactly(Audience.inside(SOFA), Audience.room(SOFA));
        assertThat(told.getLast()).isEqualTo(new XoveEvent.RoomNow(SOFA, 1, true, 2, List.of(face(ANA, "Member")), List.of(screen(ANA))));
    }

    @Test
    void whateverIsSeenFromOutsideIsTold() {
        go(ANA, SOFA);
        share(ANA, SOFA);
        InsideRoom sofa = rooms.find(SOFA).orElseThrow();
        told.clear();

        Cover cover = CoverTest.of(7);
        sofa.streams().cover(ANA, StreamKind.SCREEN, cover);
        sofa.changed().run();
        sofa.streams().cover(ANA, StreamKind.SCREEN, cover);
        sofa.changed().run();
        sofa.watching().watch(ANA, ANA, StreamKind.SCREEN);
        sofa.changed().run();

        assertThat(told.stream().filter(XoveEvent.RoomNow.class::isInstance))
                .as("once for the cover: the same one again, or who watches what, isn't seen from outside")
                .containsExactly(new XoveEvent.RoomNow(SOFA, 1, true, 3, List.of(face(ANA, "Member")), List.of(screen(ANA))));
        assertThat(rooms.look(SOFA).streams()).extracting(OutsideView.Live::cover).containsExactly(cover);
        assertThat(rooms.look(GAMES)).as("nobody went into it").isEqualTo(OutsideView.empty(rooms.look(SOFA).total()));
    }

    @Test
    void whoWaitsAndASecondStreamAreToldOutsideThoughAsManyAreIn() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        share(ANA, SOFA);
        InsideRoom sofa = rooms.find(SOFA).orElseThrow();
        long version = lastVersion();

        go(CAU, SOFA);
        assertThat(rooms.look(SOFA).waiting()).isEqualTo(1);
        assertThat(lastVersion()).as("someone waits").isEqualTo(version + 1);
        rooms.exit(SOFA, CAU);
        assertThat(lastVersion()).as("they left the queue").isEqualTo(version + 2);
        share(BIA, SOFA);
        assertThat(lastVersion()).as("a second stream").isEqualTo(version + 3);
        sofa.streams().stop(BIA, StreamKind.SCREEN);
        sofa.changed().run();
        assertThat(lastVersion()).as("it ended").isEqualTo(version + 4);
    }

    @Test
    void aNewNameIsToldByTheRoomItsPersonIsInAndByNoOther() {
        people.remember(ANA, "Ana", 0);
        go(ANA, SOFA);
        go(BIA, GAMES);
        told.clear();

        people.renamed(ANA, "Ana Clara");
        rooms.shownAnew(ANA);

        assertThat(told.stream().filter(XoveEvent.RoomNow.class::isInstance))
                .containsExactly(new XoveEvent.RoomNow(SOFA, 1, false, 2, List.of(face(ANA, "Ana Clara")), List.of()));
        assertThat(rooms.look(SOFA).people()).extracting(OutsideView.Present::name).containsExactly("Ana Clara");
    }

    @Test
    void whoIsInIsToldInTheOrderTheyCameAndEachStreamInTheOrderItStarted() {
        go(BIA, SOFA);
        clock.advance(Duration.ofSeconds(1));
        go(ANA, SOFA);
        share(ANA, SOFA);
        clock.advance(Duration.ofSeconds(1));
        share(BIA, SOFA);

        XoveEvent.RoomNow both = lastNow();
        assertThat(both.here()).extracting(WhoIsIn.Face::code).containsExactly(BIA, ANA);
        assertThat(both.streams()).containsExactly(screen(ANA), screen(BIA));
        assertThat(rooms.outside(SOFA)).as("the list says the same").isEqualTo(new WhoIsIn(both.here(), both.streams()));

        rooms.exit(SOFA, ANA);

        assertThat(lastNow().here()).extracting(WhoIsIn.Face::code).containsExactly(BIA);
        assertThat(lastNow().streams()).containsExactly(screen(BIA));
    }

    @Test
    void goingIntoAnotherRoomLeavesTheFirst() {
        go(ANA, SOFA);
        share(ANA, SOFA);

        go(ANA, GAMES);

        assertThat(rooms.whereIs(ANA).orElseThrow().room()).isEqualTo(GAMES);
        assertThat(rooms.outside(SOFA)).isEqualTo(WhoIsIn.NOBODY);
        verify(video).takeOut(eq(SOFA), eq(ANA), any());
        verify(video, never()).takeOut(eq(GAMES), any(), any());
    }

    @Test
    void aPlaceInTheQueueIsLeftTooAndTheNextMovesUp() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        go(CAU, SOFA);
        assertThat(rooms.whereIs(CAU).orElseThrow().view()).as("no inside while waiting").isNull();

        go(CAU, GAMES);

        assertThat(rooms.whereIs(CAU).orElseThrow().room()).isEqualTo(GAMES);
        assertThat(rooms.find(SOFA).orElseThrow().seats().occupancy().waiting()).isZero();
    }

    @Test
    void whoLeavesGivesTheirSeatToTheNext() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        go(CAU, SOFA);

        rooms.exit(SOFA, ANA);

        assertThat(rooms.whereIs(ANA)).isEmpty();
        assertThat(rooms.whereIs(CAU).orElseThrow().seat().status()).isEqualTo("offered");
    }

    @Test
    void goingIntoTwoRoomsAtOnceEndsInOne() throws Exception {
        for (int round = 0; round < 50; round++) {
            CyclicBarrier start = new CyclicBarrier(2);
            try (var threads = Executors.newFixedThreadPool(2)) {
                for (String room : List.of(SOFA, GAMES)) {
                    threads.submit(() -> {
                        start.await(5, TimeUnit.SECONDS);
                        go(ANA, room);
                        return null;
                    });
                }
            }
            assertThat(rooms.outside(SOFA).people() + rooms.outside(GAMES).people()).as("round %d", round).isEqualTo(1);
        }
    }

    @Test
    void aClosedAppKeepsItsSeatForThirtySecondsAndThenItsStreamsEndToo() {
        go(ANA, SOFA);
        rooms.find(SOFA).orElseThrow().seats().joined(ANA, "PA_ana");
        share(ANA, SOFA);

        rooms.disconnected(ANA);
        clock.advance(Duration.ofSeconds(29));
        assertThat(rooms.isInside(SOFA, ANA)).isTrue();

        clock.advance(Duration.ofSeconds(1));
        rooms.find(SOFA).orElseThrow().changed().run();
        assertThat(rooms.outside(SOFA)).isEqualTo(WhoIsIn.NOBODY);
        verify(video).takeOut(eq(SOFA), eq(ANA), any());
    }

    @Test
    void anAppWhoseStreamIsntOpenKeepsNothingForGood() {
        rooms.disconnected(ANA);

        go(ANA, SOFA);
        rooms.find(SOFA).orElseThrow().seats().joined(ANA, "PA_ana");
        clock.advance(Duration.ofSeconds(30));

        assertThat(rooms.isInside(SOFA, ANA)).isFalse();
    }

    @Test
    void aSeatAcceptedWithTheStreamClosedIsntKeptForGoodEither() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        go(CAU, SOFA);
        rooms.exit(SOFA, ANA);
        rooms.disconnected(CAU);

        rooms.accept(SOFA, CAU, null).tell();
        rooms.find(SOFA).orElseThrow().seats().joined(CAU, "PA_cau");
        assertThat(rooms.isInside(SOFA, CAU)).isTrue();
        clock.advance(Duration.ofSeconds(30));

        assertThat(rooms.isInside(SOFA, CAU)).isFalse();
    }

    @Test
    void whoIsInTheVideoOfAFullRoomAfterARestartIsTakenOut() {
        go(ANA, SOFA);
        go(BIA, SOFA);

        rooms.enter(SOFA, CAU, "PA_cau", null);

        assertThat(rooms.whereIs(CAU).orElseThrow().seat().status()).isEqualTo("waiting");
        verify(video).takeOut(eq(SOFA), eq(CAU), any());
        verify(video, never()).takeOut(eq(SOFA), eq(ANA), any());
    }

    @Test
    void noLongerAMemberIsOutOfItAndOfItsVideoEvenWithoutASeat() {
        rooms.noLongerMember(SOFA, BIA);
        verify(video).takeOut(eq(SOFA), eq(BIA), any());

        go(ANA, SOFA);
        rooms.noLongerMember(SOFA, ANA);
        assertThat(rooms.whereIs(ANA)).isEmpty();
    }

    @Test
    void aDeletedRoomPutsEveryoneOutAndClosesItsVideo() {
        go(ANA, SOFA);
        go(BIA, SOFA);

        rooms.close(SOFA);

        assertThat(rooms.whereIs(ANA)).isEmpty();
        assertThat(rooms.whereIs(BIA)).isEmpty();
        verify(video).close(SOFA);
    }

    @Test
    void whoMaySpeakFollowsTheRoomsVoiceAndWhatTheyShareInThatRoom() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        go(CAU, GAMES);
        share(ANA, SOFA);
        share(CAU, GAMES);

        when(voices.of(SOFA)).thenReturn(Voice.EVERYONE);
        assertThat(speakers(SOFA)).containsExactly(ANA, BIA, CAU);
        when(voices.of(SOFA)).thenReturn(Voice.STREAMS);
        assertThat(speakers(SOFA)).as("what Cau shares is in another room").containsExactly(ANA);
        when(voices.of(SOFA)).thenReturn(Voice.NOBODY);
        assertThat(speakers(SOFA)).isEmpty();
    }

    @Test
    void anotherVoiceIsToldForEveryoneWithASeatInThatRoomOnly() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        go(CAU, GAMES);

        rooms.voiceChanged(SOFA);

        verify(video).permit(eq(SOFA), eq(ANA), any());
        verify(video).permit(eq(SOFA), eq(BIA), any());
        verify(video, never()).permit(any(), eq(CAU), any());
    }

    @Test
    void onlyTheLastStreamEndingTakesTheVoiceAway() {
        go(ANA, SOFA);
        share(ANA, SOFA);
        InsideRoom sofa = rooms.find(SOFA).orElseThrow();
        sofa.streams().start(ANA, StreamKind.CAMERA, new SharingConnection("PA_1", "TR_2"),
                StreamSettings.defaultFor(StreamKind.CAMERA));
        sofa.changed().run();

        sofa.streams().stop(ANA, StreamKind.SCREEN);
        sofa.changed().run();
        verify(video, never()).permit(any(), any(), any());

        sofa.streams().trackUnpublished(ANA, "TR_2");
        sofa.changed().run();
        verify(video).permit(eq(SOFA), eq(ANA), any());
    }

    @Test
    void aStreamThatStartsIsWaitedForOnlyWhereTheVoiceDependsOnIt() {
        go(ANA, SOFA);
        share(ANA, SOFA);

        when(voices.of(SOFA)).thenReturn(Voice.EVERYONE);
        rooms.startedSharing(SOFA, ANA);
        verify(video, never()).permitNow(any(), any(), any());

        when(voices.of(SOFA)).thenReturn(Voice.STREAMS);
        rooms.startedSharing(SOFA, ANA);
        verify(video).permitNow(eq(SOFA), eq(ANA), any());
    }

    @Test
    void whoWasInTheVideoBeforeARestartIsToldAgainOnceTheirStreamsAreBack() {
        rooms.enter(SOFA, ANA, "PA_ana", null);
        go(BIA, SOFA);

        verify(video).permitSoon(eq(SOFA), eq(ANA), any());
        verify(video, never()).permitSoon(any(), eq(BIA), any());
        verify(video, never()).permit(any(), any(), any());
    }

    @Test
    void itSaysWhichRoomEmptied() {
        List<String> emptied = new CopyOnWriteArrayList<>();
        rooms.whenEmpty(emptied::add);
        go(ANA, SOFA);
        go(BIA, SOFA);
        go(CAU, GAMES);

        go(ANA, GAMES);
        assertThat(emptied).isEmpty();
        rooms.exit(SOFA, BIA);
        assertThat(emptied).containsExactly(SOFA);
        rooms.close(GAMES);
        assertThat(emptied).as("deleted").containsExactly(SOFA, GAMES);
    }

    @Test
    void whoIsPutOutLosesSeatStreamsAndVideoHearsItWasntTheirsAndMayComeBack() {
        go(ANA, SOFA);
        share(ANA, SOFA);
        told.clear();

        rooms.disconnected(SOFA, List.of(ANA), Set.of());

        assertThat(rooms.whereIs(ANA)).isEmpty();
        assertThat(rooms.find(SOFA).orElseThrow().streams().all()).isEmpty();
        verify(video, atLeastOnce()).takeOut(eq(SOFA), eq(ANA), any());
        assertThat(seatsToldTo(ANA)).singleElement().satisfies(seat -> {
            assertThat(seat.status()).isEqualTo("out");
            assertThat(seat.disconnected()).isTrue();
        });

        told.clear();
        go(ANA, SOFA);
        rooms.exit(SOFA, ANA, null);
        assertThat(seatsToldTo(ANA)).extracting(XoveEvent.SeatUpdated::status).containsExactly("in", "out");
        assertThat(seatsToldTo(ANA)).as("this time by their choice").extracting(XoveEvent.SeatUpdated::disconnected)
                .containsOnlyNulls();
    }

    @Test
    void whoOnlyWaitsIsPutOutOfTheQueueToo() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        go(CAU, SOFA);

        rooms.disconnected(SOFA, List.of(CAU), Set.of());

        assertThat(rooms.whereIs(CAU)).isEmpty();
        assertThat(seatsToldTo(CAU).getLast().disconnected()).isTrue();
    }

    @Test
    void puttingSomeoneOutOfTheRoomTheyJustLeftForAnotherChangesNothingInTheOther() {
        go(ANA, SOFA);
        go(ANA, GAMES);

        rooms.disconnected(SOFA, List.of(ANA), Set.of());

        assertThat(rooms.isInside(GAMES, ANA)).isTrue();
        rooms.exit(GAMES, ANA, null);
        assertThat(seatsToldTo(ANA).getLast().disconnected()).isNull();
    }

    @Test
    void goingInAskedBeforeBeingPutOutAndRepeatedAfterDoesNothing() {
        Move move = new Move("the-app-0", 1, clock.millis());
        rooms.enter(SOFA, ANA, null, move).tell();
        rooms.disconnected(SOFA, List.of(ANA), Set.of());

        assertThatThrownBy(() -> rooms.enter(SOFA, ANA, null, move)).isInstanceOf(OutdatedMoveException.class);
    }

    /** Bia and Cau wait: neither is offered the seat of who goes out with them. */
    @Test
    void severalAreOutInOneStepAndWhoWasntThereIsntNamed() {
        go(ANA, SOFA);
        go("DAV1D004", SOFA);
        go(BIA, SOFA);
        go(CAU, SOFA);
        told.clear();

        assertThat(rooms.disconnected(SOFA, List.of(ANA, "DAV1D004", BIA, "N0B0DY05"), Set.of())).containsExactly(ANA, "DAV1D004", BIA);

        assertThat(seatsToldTo(BIA)).extracting(XoveEvent.SeatUpdated::status).containsExactly("out");
        assertThat(seatsToldTo(ANA)).singleElement().extracting(XoveEvent.SeatUpdated::disconnected).isEqualTo(true);
        assertThat(seatsToldTo(CAU)).extracting(XoveEvent.SeatUpdated::status).containsExactly("offered");
    }

    @Test
    void aStreamStoppedByAModeratorEndsForEveryoneAndOnlyItsPersonHearsWhy() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        share(ANA, SOFA);
        told.clear();

        assertThat(rooms.stopStreams(SOFA, Map.of(ANA, Set.of(StreamKind.SCREEN, StreamKind.CAMERA), BIA, Set.of(StreamKind.SCREEN)), Set.of()))
                .as("only what was live").containsExactly(new WhoIsIn.Share(ANA, "screen"));

        List<XoveEvent> ended = told.stream().filter(event -> event.type().equals("stream.ended")).toList();
        assertThat(ended).extracting(XoveEvent::audience).containsExactly(
                Audience.person(ANA).on(Program.APP), Audience.inside(SOFA));
        assertThat(ended).extracting(event -> ((XoveEvent.StreamEnded) ((XoveEvent.InRoom) event).event()).byModerator())
                .containsExactly(true, null);
        verify(video).cut(eq(SOFA), eq(ANA), eq(List.of(StreamKind.SCREEN)), any());
        verify(video, never()).cut(eq(SOFA), eq(BIA), any(), any());
        assertThat(rooms.isInside(SOFA, ANA)).isTrue();

        told.clear();
        var sofa = rooms.find(SOFA).orElseThrow();
        sofa.streams().start(ANA, StreamKind.SCREEN, new SharingConnection("PA_1", "TR_2"), StreamSettings.defaultFor(StreamKind.SCREEN));
        sofa.changed().run();
        sofa.streams().stop(ANA, StreamKind.SCREEN);
        sofa.changed().run();
        assertThat(told.stream().filter(event -> event.type().equals("stream.ended")))
                .as("another share, ended by herself").singleElement().extracting(XoveEvent::audience).isEqualTo(Audience.inside(SOFA));
    }

    @Test
    void aTimeOutEndsTheirStreamsInThatRoomAndKeepsTheirSeat() {
        go(ANA, SOFA);
        go(BIA, SOFA);
        share(ANA, SOFA);
        share(BIA, SOFA);

        rooms.maySendLess(SOFA, ANA);

        assertThat(rooms.isInside(SOFA, ANA)).isTrue();
        assertThat(rooms.find(SOFA).orElseThrow().streams().all()).extracting(stream -> stream.code()).containsExactly(BIA);
        verify(video, atLeastOnce()).permit(eq(SOFA), eq(ANA), any());
    }

    @Test
    void whoIsTimedOutSendsNothingWhateverTheVoiceAndThenWhatItSays() {
        go(ANA, SOFA);
        when(voices.of(any())).thenReturn(Voice.EVERYONE);
        when(sanctions.timeOut(SOFA, ANA)).thenReturn(Optional.of(new TimeOut(clock.instant().plusSeconds(60), null)));
        assertThat(rooms.maySend(SOFA, ANA)).isEqualTo(MaySend.NOTHING);
        assertThat(rooms.maySend(GAMES, ANA)).as("another room").isEqualTo(MaySend.EVERYTHING);

        when(sanctions.timeOut(SOFA, ANA)).thenReturn(Optional.empty());
        assertThat(rooms.maySend(SOFA, ANA)).isEqualTo(MaySend.EVERYTHING);
        when(voices.of(SOFA)).thenReturn(Voice.NOBODY);
        assertThat(rooms.maySend(SOFA, ANA)).isEqualTo(MaySend.NO_MICROPHONE);
    }

    private List<XoveEvent.SeatUpdated> seatsToldTo(String person) {
        return told.stream().filter(XoveEvent.InRoom.class::isInstance).map(e -> ((XoveEvent.InRoom) e).event())
                .filter(XoveEvent.SeatUpdated.class::isInstance).map(XoveEvent.SeatUpdated.class::cast)
                .filter(seat -> seat.code().equals(person)).toList();
    }

    private List<String> speakers(String room) {
        return List.of(ANA, BIA, CAU).stream().filter(person -> rooms.maySpeak(room, person)).toList();
    }

    /** The last one its members were told of the sofa's look from outside. */
    private long lastVersion() {
        return lastNow().version();
    }

    private XoveEvent.RoomNow lastNow() {
        return told.stream().filter(XoveEvent.RoomNow.class::isInstance).map(XoveEvent.RoomNow.class::cast)
                .filter(now -> now.code().equals(SOFA)).toList().getLast();
    }

    private static WhoIsIn.Face face(String code, String name) {
        return new WhoIsIn.Face(code, name, null);
    }

    private static WhoIsIn.Live screen(String code) {
        return new WhoIsIn.Live(code, "screen", true);
    }

    private void go(String person, String room) {
        rooms.enter(room, person, null, null).tell();
    }

    private void share(String person, String room) {
        var inside = rooms.find(room).orElseThrow();
        inside.streams().start(person, StreamKind.SCREEN, new SharingConnection("PA_1", "TR_1"),
                StreamSettings.defaultFor(StreamKind.SCREEN));
        inside.changed().run();
    }
}
