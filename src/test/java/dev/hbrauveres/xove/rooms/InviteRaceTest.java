package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.user.User;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Not in one transaction: each person's is their own, as they really are. Its people and room are only this test's. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
class InviteRaceTest {

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired CodeTries tries;

    @Test
    void ofTwoPeopleAtTheSameTimeExactlyOneGetsIn() throws Exception {
        tries.reset();
        User ana = people.member("Ana");
        String room = calls.room(ana, "Corrida");
        String invite = calls.invite(ana, room, "HOUR");
        List<Callable<Integer>> both = List.of(uses(people.member("Bia"), invite), uses(people.member("Caio"), invite));

        try (var threads = Executors.newFixedThreadPool(2)) {
            var answers = threads.invokeAll(both).stream().map(done -> {
                try {
                    return done.get();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }).toList();
            assertThat(answers).containsExactlyInAnyOrder(200, 410);
        }
        calls.delete(ana, "/" + room);
    }

    private Callable<Integer> uses(User who, String invite) {
        return () -> calls.api(who, "POST", "/api/invites/" + invite + "/use", null).andReturn().getResponse().getStatus();
    }
}
