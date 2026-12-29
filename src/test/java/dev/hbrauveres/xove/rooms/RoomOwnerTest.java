package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** A room always has exactly one owner, also when two things happen at the same moment. Nothing here is rolled back. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
class RoomOwnerTest {

    @Autowired RoomPeople people;
    @Autowired RoomService rooms;
    @Autowired AccessService access;
    @Autowired UserService userService;
    @Autowired RoomRepository saved;
    @Autowired RoomMemberRepository members;
    @MockitoSpyBean EventPublisher events;

    User ana;
    User bia;
    User caio;
    String room;

    @BeforeEach
    void setUp() {
        ana = people.member("Ana");
        room = rooms.create(ana, "Sofá", false).code();
        bia = people.in(room, "Bia", Role.MEMBER, 20);
        caio = people.in(room, "Caio", Role.MEMBER, 10);
    }

    @Test
    void handingItOverMakesThemTheOwnerAndMeAModerator() {
        rooms.handOver(ana, room, bia.getCode());

        assertThat(who(Role.OWNER)).containsExactly("Bia");
        assertThat(who(Role.MODERATOR)).containsExactly("Ana");
    }

    @Test
    void theDatabaseRefusesASecondOwner() {
        assertThatThrownBy(() -> people.in(room, "Duda", Role.OWNER, 0)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @RepeatedTest(5)
    void handedOverTwiceAtOnceItGoesToOneOfThem() throws Exception {
        long done = atOnce(() -> rooms.handOver(ana, room, bia.getCode()), () -> rooms.handOver(ana, room, caio.getCode()));

        assertThat(done).isEqualTo(1);
        assertThat(who(Role.OWNER)).hasSize(1).doesNotContain("Ana");
    }

    @RepeatedTest(5)
    void handedOverToSomeoneWhoIsLeavingItStillHasAnOwner() throws Exception {
        long done = atOnce(() -> rooms.handOver(ana, room, bia.getCode()), () -> {
            rooms.leave(bia, room);
            return null;
        });

        assertThat(done).as("one of the two comes too late").isEqualTo(1);
        assertThat(who(Role.OWNER)).hasSize(1);
    }

    @Test
    void markingAFavoriteNeverUndoesANewRole() throws Exception {
        // Back and forth: one round alone can miss the moment.
        for (int round = 0; round < 25; round++) {
            Role role = round % 2 == 0 ? Role.MODERATOR : Role.MEMBER;
            boolean favorite = round % 2 == 0;

            long done = atOnce(() -> rooms.give(ana, room, bia.getCode(), role), () -> rooms.favorite(bia, room, favorite));

            assertThat(done).isEqualTo(2);
            RoomView seen = rooms.mine(bia).getFirst();
            assertThat(seen.role()).as("round %d", round).isEqualTo(role);
            assertThat(seen.favorite()).as("round %d", round).isEqualTo(favorite);
        }
    }

    @RepeatedTest(5)
    void someoneRemovedFromXoveWhileMakingARoomIsInNone() throws Exception {
        User duda = people.member("Duda");
        User admin = userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);

        atOnce(() -> rooms.create(duda, "Dela", false), () -> {
            access.removeMember(duda.getCode(), admin);
            return null;
        });

        assertThat(rooms.mine(duda)).isEmpty();
    }

    private List<String> who(Role role) {
        return members.of(saved.findByCode(room).orElseThrow().getId()).stream()
                .filter(row -> row.role() == role).map(RoomMemberRepository.Row::name).toList();
    }

    /** Both start together; how many weren't refused. */
    private static long atOnce(Callable<?> one, Callable<?> other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var running = Stream.of(one, other).map(work -> threads.submit(() -> {
                start.await();
                try {
                    work.call();
                    return 1L;
                } catch (org.springframework.web.server.ResponseStatusException refused) {
                    return 0L;
                }
            })).toList();
            long done = 0;
            for (var each : running) {
                done += each.get();
            }
            return done;
        }
    }
}
