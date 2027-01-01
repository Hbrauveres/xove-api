package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** Timing out, banning and disconnecting: who may, on whom, what each closes and what gives it back (workspace #104). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class ModerationTest {

    static final Instant NOW = Instant.parse("2027-01-02T20:00:00Z");
    static final String WHY = "spoilers, again";

    @TestConfiguration
    static class TimeInTheTestsHands {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired CodeTries tries;
    @Autowired AccessService access;
    @Autowired UserService userService;
    @Autowired EntityManager saved;
    @Autowired JdbcTemplate db;
    @MockitoSpyBean EventPublisher events;
    @Autowired MutableClock clock;

    User ana;
    User bia;
    User caio;
    User davi;
    String room;

    @BeforeEach
    void setUp() throws Exception {
        now(NOW);
        tries.reset();
        ana = people.member("Ana");
        room = calls.room(ana, "Sofá");
        bia = people.in(room, "Bia", Role.MODERATOR, 30);
        caio = people.in(room, "Caio", Role.MEMBER, 20);
        davi = people.in(room, "Davi", Role.MEMBER, 10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST /members/{person}/disconnect", "PUT /members/{person}/time-out",
            "DELETE /members/{person}/time-out", "PUT /bans/{person}"})
    void nobodyActsOnThemselvesNorAModeratorOnTheOwnerOrAnotherOne(String call) throws Exception {
        User other = people.in(room, "Edu", Role.MODERATOR, 5);

        on(bia, call, bia).andExpect(status().isForbidden());
        on(ana, call, ana).andExpect(status().isForbidden());
        on(bia, call, ana).andExpect(status().isForbidden());
        on(bia, call, other).andExpect(status().isForbidden());
        on(caio, call, davi).andExpect(status().isForbidden());
        on(bia, call, people.member("Outside")).andExpect(status().isNotFound());

        on(bia, call, caio).andExpect(status().isNoContent());
        on(ana, call, other).andExpect(status().isNoContent());
    }

    @Test
    void whoIsTimedOutSeesUntilWhenAndWhyInTheirRoomAndNobodyElseDoes() throws Exception {
        timeOut(bia, caio, NOW.plusSeconds(3600), "  spoilers,\\n again ").andExpect(status().isNoContent());

        calls.get(caio, "").andExpect(jsonPath("$[0].timeOut.until").value("2027-01-02T21:00:00Z"))
                .andExpect(jsonPath("$[0].timeOut.reason").value(WHY));
        calls.get(davi, "").andExpect(jsonPath("$[0].timeOut").doesNotExist());
        assertThat(body(calls.get(davi, "/" + room + "/members"))).doesNotContain(WHY);

        now(NOW.plusSeconds(3600));
        calls.get(caio, "").andExpect(jsonPath("$[0].timeOut").doesNotExist());
        calls.get(ana, "/" + room + "/bans").andExpect(jsonPath("$.timeOuts", hasSize(0)));
    }

    @Test
    void aTimeOutLastsFromAMinuteToAYear() throws Exception {
        for (Duration wrong : new Duration[] {Duration.ofHours(-1), Duration.ofSeconds(20), Duration.ofDays(367)}) {
            timeOut(ana, caio, NOW.plus(wrong), null).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.detail").value("A time-out lasts from 1 minute to 1 year."));
        }
        calls.put(ana, "/" + room + "/members/" + caio.getCode() + "/time-out", "{}")
                .andExpect(status().isUnprocessableContent());
        timeOut(ana, caio, NOW.plusSeconds(3600), "x".repeat(201)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("A reason holds up to 200 characters."));
        calls.get(caio, "").andExpect(jsonPath("$[0].timeOut").doesNotExist());

        // "1 minute from now", a moment ago.
        timeOut(ana, caio, NOW.plusSeconds(59), null).andExpect(status().isNoContent());
        timeOut(ana, caio, NOW.plus(Duration.ofDays(366)), null).andExpect(status().isNoContent());
    }

    @Test
    void anotherReplacesItAndEndingItTwiceIsFine() throws Exception {
        timeOut(bia, caio, NOW.plusSeconds(3600), WHY);
        timeOut(ana, caio, NOW.plusSeconds(600), null);

        calls.get(bia, "/" + room + "/bans").andExpect(jsonPath("$.timeOuts", hasSize(1)))
                .andExpect(jsonPath("$.timeOuts[0].code").value(caio.getCode()))
                .andExpect(jsonPath("$.timeOuts[0].by.code").value(ana.getCode()))
                .andExpect(jsonPath("$.timeOuts[0].until").value("2027-01-02T20:10:00Z"))
                .andExpect(jsonPath("$.timeOuts[0].reason").value(nullValue()));

        for (int i = 0; i < 2; i++) {
            on(bia, "DELETE /members/{person}/time-out", caio).andExpect(status().isNoContent());
        }
        calls.get(caio, "").andExpect(jsonPath("$[0].timeOut").doesNotExist());
    }

    @Test
    void leavingForGoodAndComingBackDoesntLiftIt() throws Exception {
        timeOut(bia, caio, NOW.plusSeconds(3600), WHY);

        calls.post(caio, "/" + room + "/leave", null).andExpect(status().isNoContent());
        calls.get(bia, "/" + room + "/bans").andExpect(jsonPath("$.timeOuts", hasSize(0)));
        use(caio, calls.invite(ana, room, "HOUR")).andExpect(status().isOk())
                .andExpect(jsonPath("$.timeOut.reason").value(WHY));
        calls.get(bia, "/" + room + "/bans").andExpect(jsonPath("$.timeOuts", hasSize(1)));
    }

    @Test
    void becomingAModeratorOrTheOwnerEndsIt() throws Exception {
        timeOut(bia, caio, NOW.plusSeconds(3600), null);
        calls.put(ana, "/" + room + "/members/" + caio.getCode(), "{\"role\":\"MODERATOR\"}").andExpect(status().isOk());
        calls.get(caio, "").andExpect(jsonPath("$[0].timeOut").doesNotExist());

        // One who was a moderator already, and the same role again or a lower one: it lasts.
        timeOut(ana, caio, NOW.plusSeconds(3600), null);
        for (String role : new String[] {"MODERATOR", "MEMBER"}) {
            calls.put(ana, "/" + room + "/members/" + caio.getCode(), "{\"role\":\"" + role + "\"}");
            calls.get(caio, "").andExpect(jsonPath("$[0].timeOut").exists());
        }

        calls.post(ana, "/" + room + "/owner", "{\"code\":\"" + caio.getCode() + "\"}").andExpect(status().isOk());
        calls.get(caio, "").andExpect(jsonPath("$[0].role").value("OWNER"))
                .andExpect(jsonPath("$[0].timeOut").doesNotExist());
    }

    @Test
    void whoIsLeftTheRoomByAnOwnerRemovedFromXoveIsNoLongerTimedOut() throws Exception {
        timeOut(ana, bia, NOW.plusSeconds(3600), null);

        access.removeMember(ana.getCode(), admin());

        calls.get(bia, "").andExpect(jsonPath("$[0].role").value("OWNER"))
                .andExpect(jsonPath("$[0].timeOut").doesNotExist());
    }

    @Test
    void aBanClosesEveryWayIn() throws Exception {
        calls.put(ana, "/" + room, "{\"asking\":true}");
        String kept = calls.invite(ana, room, "WEEK");

        ban(bia, caio, WHY).andExpect(status().isNoContent());

        calls.get(caio, "").andExpect(jsonPath("$", hasSize(0)));
        calls.get(caio, "/" + room + "/members").andExpect(status().isNotFound());
        calls.post(caio, "/" + room + "/enter", null).andExpect(status().isNotFound());
        calls.post(caio, "/" + room + "/video", null).andExpect(status().isNotFound());
        for (ResultActions way : new ResultActions[] {
                use(caio, kept),
                calls.api(caio, "GET", "/api/invites/" + kept, null),
                calls.api(caio, "GET", "/api/invites/" + kept + "/picture", null),
                calls.api(caio, "GET", "/api/doors/" + room, null),
                calls.api(caio, "GET", "/api/doors/" + room + "/picture", null),
                calls.api(caio, "POST", "/api/doors/" + room + "/ask", "{}")}) {
            way.andExpect(status().isForbidden()).andExpect(jsonPath("$.detail").value("You're banned from this room."));
        }
        // The invite is as good as it was, for someone else.
        use(people.member("Gui"), kept).andExpect(status().isOk());
    }

    /** Someone who waits isn't a member, and only a member is banned: here both, as if they had crossed. */
    @Test
    void aRequestStillWaitingGoesWithTheBan() throws Exception {
        calls.put(ana, "/" + room, "{\"asking\":true}");
        User gui = people.member("Gui");
        calls.api(gui, "POST", "/api/doors/" + room + "/ask", "{}").andExpect(status().isOk());
        people.put(room, gui, Role.MEMBER, 0);

        ban(ana, gui, null).andExpect(status().isNoContent());

        calls.get(ana, "/" + room + "/asks").andExpect(jsonPath("$", hasSize(0)));
        calls.post(ana, "/" + room + "/asks/" + gui.getCode() + "/let-in", null).andExpect(status().isConflict());
    }

    @Test
    void theInvitesOfABannedModeratorAreRevoked() throws Exception {
        String theirs = calls.invite(bia, room, "WEEK");

        ban(ana, bia, null);

        use(people.member("Gui"), theirs).andExpect(status().isGone());
    }

    /** Taken off Xovê and asking to come back with an invite, which would put them in the room once let in. */
    @Test
    void askingForAccessWithAnInviteIsNoWayAroundABan() throws Exception {
        ban(ana, caio, null);
        access.removeMember(caio.getCode(), admin());

        calls.api(caio, "POST", "/api/access-requests", "{\"invite\":\"" + calls.invite(ana, room, "WEEK") + "\"}")
                .andExpect(status().isForbidden());
        calls.api(caio, "POST", "/api/access-requests", "{}").andExpect(status().is2xxSuccessful());
        access.approve(caio.getCode(), admin());

        calls.get(caio, "").andExpect(jsonPath("$", hasSize(0)));
        use(caio, calls.invite(ana, room, "WEEK")).andExpect(status().isForbidden());
    }

    @Test
    void unbanningGivesBackOnlyTheChanceToComeIn() throws Exception {
        ban(ana, bia, null);
        for (int i = 0; i < 2; i++) {
            on(ana, "DELETE /bans/{person}", bia).andExpect(status().isNoContent());
        }

        calls.get(bia, "").andExpect(jsonPath("$", hasSize(0)));
        use(bia, calls.invite(ana, room, "HOUR")).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("MEMBER"));
    }

    @Test
    void bansAreListedTheNewestFirstAndASecondBanKeepsTheFirstsReason() throws Exception {
        ban(bia, caio, WHY);
        now(NOW.plusSeconds(60));
        ban(ana, davi, null);
        ban(ana, caio, "another").andExpect(status().isNoContent());

        calls.get(bia, "/" + room + "/bans").andExpect(jsonPath("$.bans[*].name", contains("Davi", "Caio")))
                .andExpect(jsonPath("$.bans[1].by.name").value("Bia"))
                .andExpect(jsonPath("$.bans[1].at").value("2027-01-02T20:00:00Z"))
                .andExpect(jsonPath("$.bans[1].reason").value(WHY))
                .andExpect(jsonPath("$.bans[1].picture").value(nullValue()));
        calls.get(people.in(room, "Edu", Role.MEMBER, 0), "/" + room + "/bans").andExpect(status().isForbidden());
    }

    @Test
    void aDeletedRoomTakesItsBansAndTimeOutsWithIt() throws Exception {
        timeOut(ana, caio, NOW.plusSeconds(3600), null);
        ban(ana, davi, null);

        calls.delete(ana, "/" + room).andExpect(status().isNoContent());
        saved.flush();

        assertThat(rowsOf(caio) + rowsOf(davi)).isZero();
    }

    @Test
    void aDeletedAccountTakesItsOwnAndLeavesWhatItDidToOthers() throws Exception {
        timeOut(ana, caio, NOW.plusSeconds(3600), null);
        ban(bia, davi, null);
        saved.flush();

        db.update("delete from users where id in (?, ?)", caio.getId(), bia.getId());
        saved.clear();

        assertThat(rowsOf(caio)).isZero();
        calls.get(ana, "/" + room + "/bans").andExpect(jsonPath("$.bans[0].name").value("Davi"))
                .andExpect(jsonPath("$.bans[0].by").value(nullValue()));
    }

    private int rowsOf(User person) {
        return db.queryForObject("""
                select (select count(*) from room_bans where user_id = ?) + (select count(*) from room_time_outs where user_id = ?)
                """, Integer.class, person.getId(), person.getId());
    }

    private static String body(ResultActions answer) throws Exception {
        return answer.andReturn().getResponse().getContentAsString();
    }

    private void now(Instant now) {
        clock.set(now);
    }

    private User admin() {
        return userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
    }

    private ResultActions use(User who, String invite) throws Exception {
        return calls.api(who, "POST", "/api/invites/" + invite + "/use", null);
    }

    private ResultActions timeOut(User me, User person, Instant until, String reason) throws Exception {
        return calls.put(me, "/" + room + "/members/" + person.getCode() + "/time-out",
                "{\"until\":\"" + until + "\"" + (reason == null ? "" : ",\"reason\":\"" + reason + "\"") + "}");
    }

    private ResultActions ban(User me, User person, String reason) throws Exception {
        return calls.put(me, "/" + room + "/bans/" + person.getCode(), reason == null ? "{}" : "{\"reason\":\"" + reason + "\"}");
    }

    /** With a body that's right for it, whoever's it is. */
    private ResultActions on(User me, String call, User person) throws Exception {
        String method = call.split(" ")[0];
        String body = Map.of("PUT", "{\"until\":\"" + NOW.plusSeconds(3600) + "\"}").get(method);
        return calls.send(me, method, "/" + room + call.split(" ")[1].replace("{person}", person.getCode()), body);
    }
}
