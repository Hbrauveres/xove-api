package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.stream.StreamQualities;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import dev.hbrauveres.xove.user.PeopleDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * The room's deadlines run out by themselves (workspace spec 0282, ADR-0123): the next one is scheduled,
 * and when it comes, what changed is published with no request at all. On a fixed clock, a scheduler
 * that holds its task for the test to run, and a publisher that keeps what it's given.
 */
class RoomEventsTest {

    static final String ANA = "ANA00001";
    static final String BIA = "BIA00002";

    MutableClock clock;
    RoomSeats seats;
    final List<XoveEvent> published = new ArrayList<>();
    final List<Instant> scheduled = new ArrayList<>();
    Runnable due;
    RoomEvents room;

    /** Holds what it's asked to run, at the time it's asked for; cancelling drops it. */
    final class HeldScheduler extends ThreadPoolTaskScheduler {
        @Override
        public ScheduledFuture<?> schedule(Runnable task, Instant at) {
            scheduled.add(at);
            due = task;
            return new Held();
        }
    }

    /** A task the test runs by hand. */
    final class Held implements ScheduledFuture<Void> {
        @Override public long getDelay(TimeUnit unit) { return 0; }
        @Override public int compareTo(Delayed o) { return 0; }
        @Override public boolean cancel(boolean interrupt) { due = null; return true; }
        @Override public boolean isCancelled() { return false; }
        @Override public boolean isDone() { return false; }
        @Override public Void get() { return null; }
        @Override public Void get(long timeout, TimeUnit unit) { return null; }
    }

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-04T20:00:00Z"));
        seats = new RoomSeats(1, clock);
        EventPublisher publisher = new EventPublisher(null, null, null, null) {
            @Override
            public void publishNow(XoveEvent event) {
                published.add(event);
            }
        };
        room = new RoomEvents(seats, new Streams(6, StreamQualities.parse("1080p:12,720p:3.5", "720p:4"), clock), new Watching(), new PeopleDirectory(), publisher,
                new HeldScheduler());
    }

    /** In the room, with the video joined and the tab's stream open. */
    void inTheRoom(String code) {
        seats.enter(code);
        seats.joined(code, "PA_" + code);
        room.connected(code);
    }

    @Test
    void aClosedTabsSeatIsGivenToTheNextAt30SecondsWithNoRequest() {
        inTheRoom(ANA);
        seats.enter(BIA);
        room.connected(BIA);
        published.clear();

        room.disconnected(ANA);
        assertThat(room.scheduledFor()).contains(clock.instant().plusSeconds(30));

        clock.advance(Duration.ofSeconds(30));
        due.run();

        assertThat(published).contains(new XoveEvent.SeatUpdated(ANA, "out", null, null, null, null, null, null, null));
        assertThat(published).filteredOn(e -> e instanceof XoveEvent.SeatUpdated s && s.code().equals(BIA))
                .singleElement().extracting(e -> ((XoveEvent.SeatUpdated) e).status()).isEqualTo("offered");
        assertThat(room.scheduledFor()).contains(clock.instant().plusSeconds(60));
    }

    @Test
    void anUnansweredOfferMovesOnAt60Seconds() {
        inTheRoom(ANA);
        seats.enter(BIA);
        room.connected(BIA);
        room.disconnected(ANA);
        clock.advance(Duration.ofSeconds(30));
        due.run();
        published.clear();

        clock.advance(Duration.ofSeconds(60));
        due.run();

        // Alone in the queue, Bia goes to its end, which is its start: offered again, until a new time.
        assertThat(published).filteredOn(e -> e instanceof XoveEvent.SeatUpdated).singleElement()
                .extracting(e -> ((XoveEvent.SeatUpdated) e).until()).isEqualTo(clock.instant().plusSeconds(60));
    }

    @Test
    void comingBackInTimeCancelsTheDeadline() {
        inTheRoom(ANA);
        room.disconnected(ANA);

        room.connected(ANA);

        assertThat(room.scheduledFor()).isEmpty();
        assertThat(due).isNull();
    }

    @Test
    void theSameDeadlineIsScheduledOnce() {
        inTheRoom(ANA);
        room.disconnected(ANA);
        room.changed();
        room.changed();

        assertThat(scheduled).hasSize(1);
    }
}
