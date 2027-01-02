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
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** When a room's restriction ends by itself, with a scheduler the test runs by hand. */
class RestrictionEndsTest {

    static final String SOFA = "S0FA0001";
    static final String GAMES = "GAMES002";

    record Planned(Runnable work, Duration left) {
    }

    final MutableClock clock = new MutableClock(Instant.parse("2027-01-02T20:00:00Z"));
    final List<Planned> planned = new ArrayList<>();
    final RoomRestrictionRepository restrictions = mock(RoomRestrictionRepository.class);
    final Restrictions now = mock(Restrictions.class);
    final RoomService rooms = mock(RoomService.class);
    final LiveRooms live = mock(LiveRooms.class);
    final Room sofa = new Room(SOFA, "Sofá", false, clock.instant());
    RestrictionEnds ends;

    @BeforeEach
    void setUp() {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        doAnswer(call -> {
            planned.add(new Planned(call.getArgument(0), Duration.between(Instant.now(), call.getArgument(1))));
            return mock(ScheduledFuture.class);
        }).when(scheduler).schedule(any(Runnable.class), any(Instant.class));
        when(rooms.hold(SOFA)).thenReturn(Optional.of(sofa));
        ends = new RestrictionEnds(restrictions, now, rooms, live, scheduler,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), clock);
    }

    @Test
    void atItsTimeItsRowGoesItsMembersAreToldAndWhoIsInsideMaySendAgain() {
        when(restrictions.forget(sofa.getId())).thenReturn(1);
        ends.at(SOFA, clock.instant().plusSeconds(300));
        assertThat(planned.getFirst().left()).isCloseTo(Duration.ofSeconds(300), Duration.ofSeconds(20));

        planned.getFirst().work().run();

        verify(rooms).tellRestricted(sofa);
        verify(live).restricted(SOFA, null);
        assertThat(planned).hasSize(1);
    }

    @Test
    void oneThatWasLiftedBeforeIsToldOnlyThen() {
        ends.at(SOFA, clock.instant().plusSeconds(300));

        planned.getFirst().work().run();

        verify(rooms, never()).tellRestricted(any());
    }

    @Test
    void anotherInItsPlaceStaysAndIsWaitedForOnlyIfItEnds() {
        ends.at(SOFA, clock.instant().plusSeconds(60));
        when(now.of(SOFA)).thenReturn(
                Optional.of(new Restriction(Restriction.Kind.CLOSED, clock.instant().plusSeconds(600), "why")),
                Optional.of(new Restriction(Restriction.Kind.CLOSED, null, "why")));

        planned.getFirst().work().run();
        assertThat(planned).hasSize(2);
        assertThat(planned.getLast().left()).isCloseTo(Duration.ofSeconds(600), Duration.ofSeconds(20));
        planned.getLast().work().run();

        assertThat(planned).hasSize(2);
        verify(live, never()).restricted(any(), any());
        verify(restrictions, never()).forget(any());
    }

    @Test
    void afterARestartEachIsWaitedForAndAClosedRoomsVideoIsClosedAgain() {
        when(restrictions.kept()).thenReturn(List.of(
                new RoomRestrictionRepository.Kept(SOFA, Restriction.Kind.CLOSED, null),
                new RoomRestrictionRepository.Kept(GAMES, Restriction.Kind.SHARING, clock.instant().minusSeconds(60))));

        ends.afterARestart();

        assertThat(planned).hasSize(1);
        assertThat(planned.getFirst().left()).isNegative();
        verify(live).closeVideoWhileClosed(SOFA);
        verify(live, never()).closeVideoWhileClosed(GAMES);
    }
}
