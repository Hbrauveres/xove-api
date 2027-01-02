package dev.hbrauveres.xove.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.hbrauveres.xove.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RoomSeatsTest {

    private static final String ANA = "ANA00001";
    private static final String BRUNO = "BRN00002";
    private static final String CAIO = "CA100003";
    private static final String DORA = "DRA00004";

    private MutableClock clock;
    /** Two seats, so the queue is easy to reach. */
    private RoomSeats seats;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-10-03T20:00:00Z"));
        seats = new RoomSeats(2, clock);
    }

    private void wait(int seconds) {
        clock.advance(Duration.ofSeconds(seconds));
    }

    /** Ana and Bruno in the room, connected to LiveKit. */
    private void fillTheRoom() {
        seats.enter(ANA);
        seats.joined(ANA, "PA_ana");
        seats.enter(BRUNO);
        seats.joined(BRUNO, "PA_bruno");
    }

    // ---- occupancy (spec 0104) ----

    @Test
    void tellsHowManySeatsAreTakenAndHowManyWait() {
        assertThat(seats.occupancy()).isEqualTo(new Occupancy(2, 0, 0));

        fillTheRoom();
        seats.enter(CAIO);
        seats.enter(DORA);

        assertThat(seats.occupancy()).isEqualTo(new Occupancy(2, 2, 2));
    }

    @Test
    void aKeptSeatStillCountsAsTaken() {
        fillTheRoom();
        seats.disconnected(ANA);

        assertThat(seats.occupancy().taken()).isEqualTo(2);
        wait(31);
        assertThat(seats.occupancy().taken()).isEqualTo(1);
    }

    // ---- arrivals (spec 0158) ----

    @Test
    void remembersWhenEachPersonArrived() {
        Instant at = clock.instant();
        seats.enter(ANA);
        seats.joined(ANA, "PA_ana");
        wait(90);
        seats.enter(BRUNO);

        assertThat(seats.arrivals()).containsOnly(
                java.util.Map.entry(ANA, at), java.util.Map.entry(BRUNO, at.plusSeconds(90)));
    }

    @Test
    void aReloadKeepsTheArrival() {
        Instant at = clock.instant();
        fillTheRoom();
        wait(600);
        seats.disconnected(ANA);
        wait(10);
        seats.connected(ANA);
        seats.enter(ANA);
        seats.joined(ANA, "PA_ana2");

        assertThat(seats.arrivals()).containsEntry(ANA, at);
    }

    @Test
    void comingBackAfterTheSeatRanOutArrivesAgain() {
        fillTheRoom();
        seats.disconnected(ANA);
        wait(31);
        Instant back = clock.instant();
        seats.enter(ANA);

        assertThat(seats.arrivals()).containsEntry(ANA, back);
    }

    @Test
    void nobodyWaitingIsListed() {
        fillTheRoom();
        seats.enter(CAIO);

        assertThat(seats.arrivals()).containsOnlyKeys(ANA, BRUNO);
    }

    // ---- seats ----

    @Test
    void withAFreeSeatYoureIn() {
        assertThat(seats.enter(ANA)).isEqualTo(SeatStatus.in());
        assertThat(seats.isSeated(ANA)).isTrue();
    }

    @Test
    void enteringAgainChangesNothing() {
        seats.enter(ANA);
        seats.joined(ANA, "PA_ana");

        assertThat(seats.enter(ANA)).isEqualTo(SeatStatus.in());
        assertThat(seats.enter(BRUNO)).isEqualTo(SeatStatus.in());
    }

    @Test
    void whenTheRoomIsFullYouWaitInOrderOfArrival() {
        fillTheRoom();

        assertThat(seats.enter(CAIO)).isEqualTo(SeatStatus.waiting(1));
        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.waiting(2));
        assertThat(seats.isSeated(CAIO)).isFalse();
    }

    @Test
    void aSeatNeverUsedIsGivenUpAfterOneMinute() {
        seats.enter(ANA);

        wait(59);
        assertThat(seats.isSeated(ANA)).isTrue();
        wait(1);
        assertThat(seats.isSeated(ANA)).isFalse();
    }

    @Test
    void theSettingMustBeAtLeastOneSeat() {
        assertThatThrownBy(() -> new RoomSeats(0, clock)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---- leaving the room keeps the seat for a while ----

    // After an API restart, LiveKit doesn't say "joined" again: the room's page says it's connected.
    @Test
    void enteringFromALiveConnectionConfirmsTheSeat() {
        assertThat(seats.enter(ANA, "PA_ana")).isEqualTo(SeatStatus.in());
        wait(120);
        assertThat(seats.isSeated(ANA)).isTrue();

        seats.disconnected(ANA);
        wait(30);
        assertThat(seats.isSeated(ANA)).isFalse();
    }

    @Test
    void enteringAgainFromALiveConnectionConfirmsAReservedSeat() {
        seats.enter(ANA);
        wait(50);

        seats.enter(ANA, "PA_ana");
        wait(120);

        assertThat(seats.isSeated(ANA)).isTrue();
        assertThat(seats.keptUntil(ANA)).isEmpty();
    }

    @Test
    void anOfferSaysHowManySecondsAreLeft() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.disconnected(ANA);
        wait(30);
        seats.enter(CAIO);

        wait(15);

        assertThat(seats.enter(CAIO).seconds()).isEqualTo(45);
    }

    @Test
    void joiningWithoutASeatGivesNone() {
        seats.joined(ANA, "PA_ana");

        assertThat(seats.isSeated(ANA)).isFalse();
    }

    // ---- the offer ----

    @Test
    void whenASeatFreesTheFirstInTheQueueGetsAnOfferFor60Seconds() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.enter(DORA);
        seats.disconnected(ANA);
        wait(30);

        assertThat(seats.enter(CAIO)).isEqualTo(SeatStatus.offered(clock.instant().plusSeconds(60), clock.instant()));
        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.waiting(2));
    }

    @Test
    void acceptingTheOfferTakesTheSeat() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.enter(DORA);
        seats.disconnected(ANA);
        wait(30);
        seats.enter(CAIO);

        assertThat(seats.accept(CAIO)).isEqualTo(SeatStatus.in());
        assertThat(seats.isSeated(CAIO)).isTrue();
        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.waiting(1));
    }

    @Test
    void acceptingWithoutAnOfferIsRefused() {
        fillTheRoom();
        seats.enter(CAIO);

        assertThatThrownBy(() -> seats.accept(CAIO)).isInstanceOf(NoSeatOfferException.class);
        assertThatThrownBy(() -> seats.accept(DORA)).isInstanceOf(NoSeatOfferException.class);
    }

    @Test
    void noAnswerIn60SecondsMovesYouToTheEndAndOffersTheNext() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.enter(DORA);
        seats.disconnected(ANA);
        wait(30);
        seats.enter(CAIO);

        wait(59);
        seats.enter(CAIO);
        seats.enter(DORA);
        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.waiting(2));
        wait(1);

        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.offered(clock.instant().plusSeconds(60), clock.instant()));
        assertThat(seats.enter(CAIO)).isEqualTo(SeatStatus.waiting(2));
        assertThatThrownBy(() -> seats.accept(CAIO)).isInstanceOf(NoSeatOfferException.class);
    }

    @Test
    void theOfferWaitsEvenWhenTheFirstIsAway() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.enter(DORA);
        // Caio's connection drops: he stops polling, and keeps his place for 90 seconds.
        seats.disconnected(ANA);
        wait(30);

        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.waiting(2));
        wait(30);
        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.waiting(2));

        wait(30);
        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.offered(clock.instant().plusSeconds(60), clock.instant()));
    }

    @Test
    void cancellingLeavesTheQueueAndTheNextGetsTheOffer() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.enter(DORA);
        seats.disconnected(ANA);
        wait(30);
        seats.enter(CAIO);

        seats.cancel(CAIO);

        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.offered(clock.instant().plusSeconds(60), clock.instant()));
        // Coming back after cancelling is a new arrival, behind Dora.
        assertThat(seats.enter(CAIO)).isEqualTo(SeatStatus.waiting(2));
    }

    @Test
    void twoFreeSeatsMakeTwoOffers() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.enter(DORA);
        seats.disconnected(ANA);
        seats.disconnected(BRUNO);
        wait(30);

        assertThat(seats.enter(CAIO)).isEqualTo(SeatStatus.offered(clock.instant().plusSeconds(60), clock.instant()));
        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.offered(clock.instant().plusSeconds(60), clock.instant()));
    }

    @Test
    void anOfferedSeatIsntGivenToSomeoneNew() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.disconnected(ANA);
        wait(30);
        seats.enter(CAIO);

        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.waiting(2));
    }

    // ---- leaving the queue keeps the place for a while (its tab's stream, below) ----

    @Test
    void comingBackToTheQueueInTimeKeepsTheSamePlace() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.enter(DORA);
        seats.disconnected(CAIO);
        wait(20);
        seats.connected(CAIO);

        assertThat(seats.enter(CAIO)).isEqualTo(SeatStatus.waiting(1));
        wait(40);
        seats.enter(CAIO);
        assertThat(seats.enter(DORA)).isEqualTo(SeatStatus.waiting(2));
    }

    // ---- presence: an open event stream (workspace spec 0282) ----

    @Test
    void closingTheLastStreamKeepsTheSeatFor30SecondsThenOffersIt() {
        fillTheRoom();
        seats.connected(ANA);
        seats.enter(CAIO);
        seats.connected(CAIO);

        seats.disconnected(ANA);
        wait(29);
        assertThat(seats.isSeated(ANA)).isTrue();
        wait(1);

        assertThat(seats.isSeated(ANA)).isFalse();
        assertThat(seats.standing(CAIO).status()).isEqualTo("offered");
    }

    @Test
    void reconnectingWithin30SecondsKeepsTheSameSeat() {
        fillTheRoom();
        seats.connected(ANA);
        seats.disconnected(ANA);
        wait(29);
        seats.connected(ANA);
        wait(60);

        assertThat(seats.isSeated(ANA)).isTrue();
        assertThat(seats.nextDeadline()).isEmpty();
    }

    @Test
    void aPlaceInTheQueueIsKeptWhileTheStreamIsOpenWithoutAnyRequest() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.connected(CAIO);
        wait(600);

        assertThat(seats.standing(CAIO)).isEqualTo(SeatStatus.waiting(1));
    }

    @Test
    void aClosedStreamKeepsThePlaceFor30Seconds() {
        fillTheRoom();
        seats.enter(CAIO);
        seats.enter(DORA);
        seats.connected(CAIO);
        seats.connected(DORA);

        seats.disconnected(CAIO);
        wait(30);

        assertThat(seats.standing(CAIO)).isNull();
        assertThat(seats.standing(DORA)).isEqualTo(SeatStatus.waiting(1));
    }

    @Test
    void theNextDeadlineIsTheEarliestOne() {
        fillTheRoom();
        seats.connected(ANA);
        seats.enter(CAIO);
        seats.connected(CAIO);
        assertThat(seats.nextDeadline()).isEmpty();

        seats.disconnected(ANA);
        Instant kept = clock.instant().plusSeconds(30);
        assertThat(seats.nextDeadline()).contains(kept);

        wait(30);
        assertThat(seats.nextDeadline()).contains(clock.instant().plusSeconds(60));
    }

    @Test
    void standingsNameEveryoneSeatedOrWaiting() {
        fillTheRoom();
        seats.enter(CAIO);

        assertThat(seats.standings()).containsOnlyKeys(ANA, BRUNO, CAIO);
        assertThat(seats.standings().get(CAIO)).isEqualTo(SeatStatus.waiting(1));
    }

    // ---- emptied, and what needs a seat (spec 0102) ----

    @Test
    void itSaysWhenTheLastSeatIsGivenUpHoweverItWas() {
        List<String> emptied = new ArrayList<>();
        seats = new RoomSeats(2, clock, () -> emptied.add("empty"));
        fillTheRoom();
        seats.enter(CAIO);

        seats.leave(ANA);
        seats.leave(CAIO);
        assertThat(emptied).as("Bruno is still there").isEmpty();
        seats.leave(BRUNO);
        assertThat(emptied).hasSize(1);
        seats.leave(BRUNO);
        assertThat(emptied).as("it was empty already").hasSize(1);

        seats.enter(ANA);
        seats.disconnected(ANA);
        wait(30);
        seats.occupancy();
        assertThat(emptied).as("nobody came back in time").hasSize(2);
    }

    @Test
    void onlySomeoneWithASeatDoesWhatNeedsOne() {
        fillTheRoom();
        seats.enter(CAIO);

        assertThat(seats.whileSeated(ANA, () -> "done")).contains("done");
        assertThat(seats.<String>whileSeated(CAIO, () -> {
            throw new AssertionError("only waiting");
        })).isEmpty();
    }
}
