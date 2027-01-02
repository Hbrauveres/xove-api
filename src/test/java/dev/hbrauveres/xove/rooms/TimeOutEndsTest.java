package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.inside.LiveRooms;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** When a time-out ends by itself, with a scheduler the test runs by hand. */
class TimeOutEndsTest {

    static final String SOFA = "S0FA0001";
    static final String ANA = "ANA00001";

    /** What's to be done, how long from now, and whether it was called off. */
    record Planned(Runnable work, Duration left, ScheduledFuture<?> future) {
    }

    final MutableClock clock = new MutableClock(Instant.parse("2027-01-02T20:00:00Z"));
    final List<Planned> planned = new ArrayList<>();
    final RoomTimeOutRepository timeOuts = mock(RoomTimeOutRepository.class);
    final RoomService rooms = mock(RoomService.class);
    final Sanctions sanctions = mock(Sanctions.class);
    final LiveRooms live = mock(LiveRooms.class);
    final Room sofa = new Room(SOFA, "Sofá", false, clock.instant());
    TimeOutEnds ends;

    @BeforeEach
    void setUp() {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        doAnswer(call -> {
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            planned.add(new Planned(call.getArgument(0), Duration.between(Instant.now(), call.getArgument(1)), future));
            return future;
        }).when(scheduler).schedule(any(Runnable.class), any(Instant.class));
        when(rooms.hold(SOFA)).thenReturn(Optional.of(sofa));
        ends = new TimeOutEnds(timeOuts, rooms, sanctions, live, scheduler,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), clock);
    }

    @Test
    void atItsTimeTheyMaySendAgainAndItsRowGoes() {
        ends.at(SOFA, ANA, clock.instant().plusSeconds(300));
        assertThat(planned.getFirst().left()).isCloseTo(Duration.ofSeconds(300), Duration.ofSeconds(20));

        when(timeOuts.forget(sofa.getId(), ANA)).thenReturn(1);
        planned.getFirst().work().run();

        verify(timeOuts).forget(sofa.getId(), ANA);
        verify(live).permit(SOFA, ANA);
        verify(rooms).tellTimeOutOver(sofa, ANA);
        assertThat(planned).hasSize(1);
    }

    @Test
    void oneThatWasEndedBeforeItsTimeIsToldOnlyThen() {
        ends.at(SOFA, ANA, clock.instant().plusSeconds(300));

        planned.getFirst().work().run();

        verify(rooms, never()).tellTimeOutOver(any(), any());
    }

    @Test
    void afterARestartEachIsWaitedForAgainAndOneThatRanOutMeanwhileEndsAtOnce() {
        when(timeOuts.ends()).thenReturn(List.of(
                new RoomTimeOutRepository.End(SOFA, ANA, clock.instant().minusSeconds(60)),
                new RoomTimeOutRepository.End(SOFA, "B1A00002", clock.instant().plusSeconds(600))));

        ends.afterARestart();

        assertThat(planned).hasSize(2);
        assertThat(planned.getFirst().left()).isNegative();
        assertThat(planned.getLast().left()).isCloseTo(Duration.ofSeconds(600), Duration.ofSeconds(20));
    }

    @Test
    void ofTwoTheSoonerIsWaitedForWhicheverComesFirst() {
        ends.at(SOFA, ANA, clock.instant().plusSeconds(600));
        ends.at(SOFA, ANA, clock.instant().plusSeconds(60));
        ends.at(SOFA, ANA, clock.instant().plusSeconds(600));

        assertThat(planned).hasSize(2);
        verify(planned.getFirst().future()).cancel(false);
        verify(planned.getLast().future(), never()).cancel(false);
    }

    @Test
    void oneThatLastsStillIsWaitedForAgain() {
        ends.at(SOFA, ANA, clock.instant().plusSeconds(60));
        when(sanctions.timeOut(SOFA, ANA)).thenReturn(Optional.of(new TimeOut(clock.instant().plusSeconds(600), null)));

        planned.getFirst().work().run();

        verify(live, never()).permit(any(), any());
        verify(timeOuts, never()).forget(any(), any());
        assertThat(planned).hasSize(2);
        assertThat(planned.getLast().left()).isCloseTo(Duration.ofSeconds(600), Duration.ofSeconds(20));
    }

    @Test
    void withTheDatabaseAwayItIsTriedAgain() {
        ends.at(SOFA, ANA, clock.instant().plusSeconds(60));
        when(rooms.hold(SOFA)).thenThrow(new DataAccessResourceFailureException("away")).thenReturn(Optional.of(sofa));

        planned.getFirst().work().run();
        verify(live, never()).permit(any(), any());
        planned.getLast().work().run();

        verify(live).permit(SOFA, ANA);
    }
}
