package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.user.User;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** A room's fixed link, asking to join by it, the answers, and who hears of it (workspace spec 0449). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@Transactional
class RoomAsksTest {

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired RoomService rooms;
    @Autowired CodeTries tries;
    @Autowired JdbcTemplate db;
    @Autowired EntityManager saved;
    @MockitoSpyBean EventPublisher events;

    User ana;
    User bia;
    User caio;
    User guest;
    String room;

    @BeforeEach
    void setUp() throws Exception {
        tries.reset();
        ana = people.member("Ana");
        room = calls.room(ana, "Sofá");
        bia = people.in(room, "Bia", Role.MODERATOR, 20);
        caio = people.in(room, "Caio", Role.MEMBER, 10);
        guest = people.member("Gui");
        asking(true);
        Mockito.clearInvocations(events);
    }

    @Test
    void whoLooksAfterTheRoomHearsWhoAsksAndLetsThemIn() throws Exception {
        ask(guest, "{\"message\":\"  It's me  \"}").andExpect(status().isOk()).andExpect(jsonPath("$.waiting").value(true));

        assertThat(told(XoveEvent.RoomAsked.class)).extracting(XoveEvent.RoomAsked::person)
                .containsExactlyInAnyOrder(ana.getCode(), bia.getCode());
        assertThat(told(XoveEvent.RoomAsked.class).getFirst().asker().name()).isEqualTo("Gui");
        assertThat(told(XoveEvent.RoomChanged.class).getLast().people())
                .containsExactlyInAnyOrder(ana.getCode(), bia.getCode());
        calls.get(ana, "").andExpect(jsonPath("$[0].asks").value(1));
        calls.get(caio, "").andExpect(jsonPath("$[0].asks").value(0));
        calls.get(bia, "/" + room + "/asks").andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("Gui")).andExpect(jsonPath("$[0].message").value("It's me"));

        answer(bia, guest, "let-in").andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));

        assertThat(told(XoveEvent.RoomAnswered.class))
                .containsExactly(new XoveEvent.RoomAnswered(guest.getCode(), room, "Sofá", true));
        calls.get(guest, "").andExpect(jsonPath("$[0].code").value(room)).andExpect(jsonPath("$[0].role").value("MEMBER"));
        calls.get(ana, "").andExpect(jsonPath("$[0].asks").value(0));
        answer(ana, guest, "let-in").andExpect(status().isConflict());
    }

    @Test
    void whoIsTurnedAwayCanAskAgainAfterADay() throws Exception {
        ask(guest, null);
        answer(ana, guest, "turn-away").andExpect(status().isOk());

        assertThat(told(XoveEvent.RoomAnswered.class))
                .containsExactly(new XoveEvent.RoomAnswered(guest.getCode(), room, "Sofá", false));
        door(guest).andExpect(jsonPath("$.waiting").value(false)).andExpect(jsonPath("$.again").isNotEmpty());
        ask(guest, null).andExpect(status().isConflict());
        calls.get(ana, "/" + room + "/asks").andExpect(jsonPath("$", hasSize(0)));

        saved.flush();
        db.update("update room_asks set turned_away_at = now() - interval '25 hours' where user_id = ?", guest.getId());
        saved.clear();
        door(guest).andExpect(jsonPath("$.again").isEmpty());
        ask(guest, null).andExpect(status().isOk());
        calls.get(ana, "/" + room + "/asks").andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void withAskingOffTheLinkIsLikeOneThatOpensNothing() throws Exception {
        asking(false);

        String nothing = calls.api(guest, "GET", "/api/doors/00000000", null).andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString().replace("00000000", room);
        String off = door(guest).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(off).isEqualTo(nothing);
        ask(guest, null).andExpect(status().isNotFound());
        calls.api(guest, "GET", "/api/doors/" + room + "/picture", null).andExpect(status().isNotFound());
        door(caio).andExpect(status().isOk()).andExpect(jsonPath("$.room").value(room));
    }

    @Test
    void whoAlreadyWaitsStillSeesItOnceAskingIsOff() throws Exception {
        ask(guest, null);
        asking(false);

        door(guest).andExpect(status().isOk()).andExpect(jsonPath("$.waiting").value(true));
        door(people.member("Leo")).andExpect(status().isNotFound());
    }

    @Test
    void whoWaitsHearsWhenTheRoomIsDeleted() throws Exception {
        ask(guest, null);
        calls.delete(ana, "/" + room).andExpect(status().isNoContent());

        assertThat(told(XoveEvent.RoomAnswered.class))
                .containsExactly(new XoveEvent.RoomAnswered(guest.getCode(), room, "Sofá", false));
    }

    @Test
    void whoIsNoLongerOnXoveNoLongerWaits() throws Exception {
        ask(guest, null);
        rooms.leaveAll(guest);

        calls.get(ana, "/" + room + "/asks").andExpect(jsonPath("$", hasSize(0)));
        calls.get(ana, "").andExpect(jsonPath("$[0].asks").value(0));
    }

    @Test
    void onlyTheOwnerAndModeratorsAnswer() throws Exception {
        ask(guest, null);
        for (User other : new User[] {caio, guest}) {
            var refused = other == caio ? status().isForbidden() : status().isNotFound();
            calls.get(other, "/" + room + "/asks").andExpect(refused);
            answer(other, guest, "let-in").andExpect(refused);
            answer(other, guest, "turn-away").andExpect(refused);
        }
        calls.get(guest, "").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void nobodyAsksTwiceOrFromInside() throws Exception {
        ask(guest, null);
        ask(guest, null).andExpect(status().isConflict());
        ask(caio, null).andExpect(status().isConflict());
        ask(people.member("Leo"), "{\"message\":\"" + "a".repeat(501) + "\"}").andExpect(status().isBadRequest());
        ask(people.stranger("Nina"), null).andExpect(status().isForbidden());
    }

    @Test
    void anInviteAnswersWhatTheyAsked() throws Exception {
        ask(guest, null);
        calls.api(guest, "POST", "/api/invites/" + calls.invite(ana, room, "DAY") + "/use", null).andExpect(status().isOk());

        calls.get(ana, "/" + room + "/asks").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void theyWaitInTheOrderTheyAsked() throws Exception {
        ask(guest, null);
        ask(people.member("Leo"), null);

        calls.get(ana, "/" + room + "/asks").andExpect(jsonPath("$[*].name", contains("Gui", "Leo")));
    }

    private void asking(boolean on) throws Exception {
        calls.put(ana, "/" + room, "{\"asking\":" + on + "}").andExpect(status().isOk());
    }

    private ResultActions door(User who) throws Exception {
        return calls.api(who, "GET", "/api/doors/" + room, null);
    }

    private ResultActions ask(User who, String body) throws Exception {
        return calls.api(who, "POST", "/api/doors/" + room + "/ask", body);
    }

    private ResultActions answer(User who, User asker, String how) throws Exception {
        return calls.post(who, "/" + room + "/asks/" + asker.getCode() + "/" + how, null);
    }

    private <T extends XoveEvent> List<T> told(Class<T> kind) {
        return Mockito.mockingDetails(events).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("publish"))
                .map(call -> call.getArgument(0)).filter(kind::isInstance).map(kind::cast).toList();
    }
}
