package dev.hbrauveres.xove.rooms;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** Someone new who asks for access with a room's invite (workspace spec 0449). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class InvitedToXoveTest {

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired CodeTries tries;
    @Autowired AccessService access;
    @Autowired UserService userService;
    @Autowired JdbcTemplate db;
    @Autowired EntityManager saved;

    User ana;
    User nina;
    User admin;
    String room;
    String invite;

    @BeforeEach
    void setUp() throws Exception {
        tries.reset();
        ana = people.member("Ana");
        room = calls.room(ana, "Sofá");
        invite = calls.invite(ana, room, "HOUR");
        nina = people.stranger("Nina");
        admin = userService.recordGoogleLogin("sub-admin-0449", "admin@example.com", "Admin", null);
    }

    @Test
    void approvedTheyAreInTheRoomEvenAfterTheInvitesEnd() throws Exception {
        request(nina, invite).andExpect(status().isCreated());
        calls.get(ana, "/" + room + "/invites").andExpect(jsonPath("$[0].state").value("WAITING"));
        use(people.member("Leo")).andExpect(status().isGone());
        itEnds();

        access.approve(nina.getCode(), admin);

        calls.get(nina, "").andExpect(jsonPath("$[0].code").value(room)).andExpect(jsonPath("$[0].role").value("MEMBER"));
        calls.get(ana, "/" + room + "/invites").andExpect(jsonPath("$[0].usedBy.name").value("Nina"));
    }

    @Test
    void declinedSomeoneElseCanUseItUntilItEnds() throws Exception {
        request(nina, invite);
        access.decline(nina.getCode(), admin);

        use(people.member("Leo")).andExpect(status().isOk());
    }

    @Test
    void declinedAfterItEndedNobodyCan() throws Exception {
        request(nina, invite);
        itEnds();
        access.decline(nina.getCode(), admin);

        use(people.member("Leo")).andExpect(status().isGone());
    }

    @Test
    void aNewRequestLetsGoOfTheInviteOfAnOldOne() throws Exception {
        request(nina, invite);
        access.decline(nina.getCode(), admin);
        saved.flush();
        // As an older API leaves it, which knows nothing of invites.
        db.update("update room_invites set held_by = ? where code = ?", nina.getId(), invite);
        saved.clear();

        request(nina, calls.invite(ana, room, "DAY")).andExpect(status().isCreated());
        saved.flush();
        saved.clear();
        use(people.member("Leo")).andExpect(status().isOk());
    }

    @Test
    void otherPeoplesWrongCodesNeverStopSomeoneWithoutAnInvite() throws Exception {
        for (int i = 0; i < CodeTries.WRONG; i++) {
            calls.api(ana, "GET", "/api/invites/00000000", null);
        }

        request(nina, invite).andExpect(status().isTooManyRequests());
        request(nina, "").andExpect(status().isCreated());
    }

    @Test
    void revokedOrWithItsRoomGoneTheyStillGetIntoXove() throws Exception {
        request(nina, invite);
        calls.revoke(ana, room, invite).andExpect(status().isNoContent());
        User rui = people.stranger("Rui");
        String another = calls.room(ana, "Outra");
        request(rui, calls.invite(ana, another, "DAY")).andExpect(status().isCreated());
        calls.delete(ana, "/" + another).andExpect(status().isNoContent());
        saved.flush();
        saved.clear();

        access.approve(nina.getCode(), admin);
        access.approve(rui.getCode(), admin);

        calls.get(nina, "").andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        calls.get(rui, "").andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void oneThatCantBeUsedSaysWhyAndWithoutOneTheyAskAsBefore() throws Exception {
        calls.revoke(ana, room, invite);
        request(nina, invite).andExpect(status().isGone());
        request(nina, "00000000").andExpect(status().isNotFound());
        request(nina, "").andExpect(status().isCreated());
    }

    private void itEnds() {
        saved.flush();
        db.update("update room_invites set ends_at = now() - interval '1 minute' where code = ?", invite);
        saved.clear();
    }

    private ResultActions request(User who, String with) throws Exception {
        return calls.api(who, "POST", "/api/access-requests", "{\"invite\":\"" + with + "\"}");
    }

    private ResultActions use(User who) throws Exception {
        return calls.api(who, "POST", "/api/invites/" + invite + "/use", null);
    }
}
