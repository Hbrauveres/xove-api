package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.Snapshots;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.profile.TestImages;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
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
    @Autowired Snapshots snapshots;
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
                calls.api(caio, "GET", "/api/doors/" + room, null),
                calls.api(caio, "POST", "/api/doors/" + room + "/ask", "{}")}) {
            way.andExpect(status().isForbidden()).andExpect(jsonPath("$.detail").value("You're banned from this room."))
                    .andExpect(jsonPath("$.banned.reason").value(WHY)).andExpect(jsonPath("$.banned.room.name").value("Sofá"));
        }
        // The invite is as good as it was, for someone else.
        use(people.member("Gui"), kept).andExpect(status().isOk());
    }

    /** The picture too, also once the invite is used and with asking off: they know the room already. */
    @Test
    void whoIsBannedIsToldWhichRoomItWasWithItsPicture() throws Exception {
        calls.picture(ana, room, TestImages.png(64, 64, false), 0, 0, 64, 64).andExpect(status().isOk());
        String used = calls.invite(ana, room, "WEEK");
        use(people.member("Gui"), used).andExpect(status().isOk());
        ban(bia, caio, null);

        for (String link : List.of("/api/invites/" + used, "/api/doors/" + room)) {
            String answer = body(calls.api(caio, "GET", link, null).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.banned.reason").value(nullValue())));
            String picture = JsonPath.read(answer, "$.banned.room.picture");
            calls.api(caio, "GET", picture, null).andExpect(status().isOk());
        }
        User stranger = people.member("Hugo");
        calls.api(stranger, "GET", "/api/invites/" + used + "/picture", null).andExpect(status().isGone());
        calls.api(stranger, "GET", "/api/doors/" + room + "/picture", null).andExpect(status().isNotFound());
    }

    @Test
    void whoLooksAfterTheRoomHearsEachTimeItsListIsAnotherAndNobodyElse() throws Exception {
        for (Call change : List.<Call>of(
                () -> timeOut(bia, caio, NOW.plusSeconds(3600), WHY),
                () -> on(bia, "DELETE /members/{person}/time-out", caio),
                () -> ban(ana, caio, WHY),
                () -> on(ana, "DELETE /bans/{person}", caio))) {
            clearInvocations(events);
            change.make().andExpect(status().isNoContent());

            assertThat(bansToldTo()).containsExactlyInAnyOrder(ana.getCode(), bia.getCode());
        }
        clearInvocations(events);
        on(ana, "DELETE /bans/{person}", caio);
        on(bia, "DELETE /members/{person}/time-out", davi);
        assertThat(bansToldTo()).as("nothing was there").isEmpty();
        ban(ana, davi, null);
        clearInvocations(events);
        ban(bia, davi, WHY).andExpect(status().isNoContent());
        assertThat(bansToldTo()).as("banned already").isEmpty();
    }

    interface Call {
        ResultActions make() throws Exception;
    }

    private List<String> bansToldTo() {
        return mockingDetails(events).getInvocations().stream().map(told -> told.getArgument(0))
                .filter(XoveEvent.BansUpdated.class::isInstance).map(XoveEvent.BansUpdated.class::cast)
                .map(XoveEvent.BansUpdated::person).toList();
    }

    @Test
    void onlyAnAdminOfXoveIsToldTheyMayDoMoreInARoom() throws Exception {
        User admin = admin();
        people.put(room, admin, Role.MEMBER, 0);

        calls.get(admin, "").andExpect(jsonPath("$[0].admin").value(true));
        calls.get(ana, "").andExpect(jsonPath("$[0].admin").doesNotExist());
        on(admin, "POST /members/{person}/disconnect", ana).andExpect(status().isNoContent());
        on(admin, "POST /members/{person}/disconnect", admin).andExpect(status().isForbidden());
        on(admin, "PUT /bans/{person}", caio).andExpect(status().isForbidden());
        on(admin, "PUT /members/{person}/time-out", caio).andExpect(status().isForbidden());
        // In a room they aren't in, they're as anyone: it says who is there.
        String another = calls.room(ana, "Outra");
        calls.post(admin, "/" + another + "/disconnect", "{\"codes\":[\"" + ana.getCode() + "\"]}").andExpect(status().isNotFound());
    }

    @Test
    void whatAnAdminMayNotByTheirRoleIsToldAsAnAdminsAndTheRestAsAModerators() throws Exception {
        User admin = admin();
        people.put(room, admin, Role.MODERATOR, 0);
        for (User one : new User[] {bia, caio}) {
            calls.post(one, "/" + room + "/enter", null).andExpect(status().isOk());
            calls.post(one, "/" + room + "/streams", "{\"kind\":\"screen\",\"participantSid\":\"PA\",\"trackSid\":\"TR"
                    + one.getCode() + "\"}").andExpect(status().isOk());
        }

        calls.post(admin, "/" + room + "/streams/stop", "{\"streams\":[{\"code\":\"" + bia.getCode() + "\"},{\"code\":\""
                + caio.getCode() + "\"}]}").andExpect(status().isOk());
        calls.post(admin, "/" + room + "/disconnect", "{\"codes\":[\"" + bia.getCode() + "\",\"" + caio.getCode() + "\"]}")
                .andExpect(status().isOk());

        assertThat(inside(XoveEvent.StreamEnded.class)).contains(new XoveEvent.StreamEnded(bia.getCode(), "screen", null, true),
                new XoveEvent.StreamEnded(caio.getCode(), "screen", true, null));
        assertThat(inside(XoveEvent.SeatUpdated.class)).filteredOn(seat -> seat.disconnected() != null)
                .extracting(XoveEvent.SeatUpdated::code, XoveEvent.SeatUpdated::byAdmin)
                .containsExactlyInAnyOrder(tuple(bia.getCode(), true), tuple(caio.getCode(), null));
        // And alone.
        calls.post(bia, "/" + room + "/enter", null).andExpect(status().isOk());
        on(admin, "POST /members/{person}/disconnect", bia).andExpect(status().isNoContent());
        assertThat(inside(XoveEvent.SeatUpdated.class).getLast().byAdmin()).isTrue();
    }

    private <T> List<T> inside(Class<T> kind) {
        return Mockito.mockingDetails(events).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(XoveEvent.InRoom.class::isInstance).map(event -> ((XoveEvent.InRoom) event).event())
                .filter(kind::isInstance).map(kind::cast).toList();
    }

    /** With no app open, or with one: until it says it was shown. */
    @Test
    void aBanIsToldAtEachConnectionUntilItsShownOnce() throws Exception {
        String another = calls.room(ana, "Outra");
        people.put(another, caio, Role.MEMBER, 0);
        ban(bia, caio, WHY);
        now(NOW.plusSeconds(60));
        calls.put(ana, "/" + another + "/bans/" + caio.getCode(), "{}").andExpect(status().isNoContent());

        BanNotShown first = new BanNotShown(room, new BannedException.RoomSeen("Sofá", null), WHY);
        BanNotShown second = new BanNotShown(another, new BannedException.RoomSeen("Outra", null), null);
        assertThat(toldAtConnecting(caio)).containsExactly(first, second);
        shown(davi, room).andExpect(status().isNoContent());
        assertThat(toldAtConnecting(caio)).as("someone else's word").containsExactly(first, second);

        for (String of : new String[] {room, room, "ZZZZZZZZ", "nothing"}) {
            shown(caio, of).andExpect(status().isNoContent());
        }

        assertThat(toldAtConnecting(caio)).containsExactly(second);
        calls.get(ana, "/" + room + "/bans").andExpect(jsonPath("$.bans[0].name").value("Caio"));
        shown(people.stranger("Stranger"), room).andExpect(status().isForbidden());
    }

    @Test
    void unbannedBeforeItWasShownItNeverIsAndABanAfterThatIsToldAgain() throws Exception {
        ban(ana, caio, WHY);
        on(ana, "DELETE /bans/{person}", caio).andExpect(status().isNoContent());
        assertThat(toldAtConnecting(caio)).isEmpty();

        people.put(room, caio, Role.MEMBER, 0);
        ban(ana, caio, null);
        shown(caio, room);
        on(ana, "DELETE /bans/{person}", caio);
        people.put(room, caio, Role.MEMBER, 0);
        ban(ana, caio, WHY);
        assertThat(toldAtConnecting(caio)).extracting(BanNotShown::reason).containsExactly(WHY);
    }

    private List<BanNotShown> toldAtConnecting(User person) {
        saved.flush();
        saved.clear();
        return snapshots.app(person.getCode()).orElseThrow().bans();
    }

    private ResultActions shown(User me, String of) throws Exception {
        return calls.api(me, "PUT", "/api/me/bans/" + of + "/shown", null);
    }

    @Test
    void severalAreFromOneToTwentyAndOfAKnownKind() throws Exception {
        String many = String.join(",", java.util.Collections.nCopies(21, "\"" + caio.getCode() + "\""));
        for (String wrong : List.of("{}", "{\"codes\":[]}", "{\"codes\":[null]}", "{\"codes\":[" + many + "]}")) {
            calls.post(ana, "/" + room + "/disconnect", wrong).andExpect(status().isUnprocessableContent());
        }
        for (String wrong : List.of("{}", "{\"streams\":[]}", "{\"streams\":[{\"code\":\"" + caio.getCode() + "\",\"kind\":\"voice\"}]}")) {
            calls.post(ana, "/" + room + "/streams/stop", wrong).andExpect(status().isUnprocessableContent());
        }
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

    /** Wanted so: whoever looks after the room may look again at what another one did. */
    @Test
    void aModeratorUndoesWhatTheOwnerOrAnotherModeratorDid() throws Exception {
        User edu = people.in(room, "Edu", Role.MODERATOR, 5);
        for (User by : new User[] {ana, edu}) {
            timeOut(by, caio, NOW.plusSeconds(3600), WHY).andExpect(status().isNoContent());
            ban(by, davi, WHY).andExpect(status().isNoContent());

            on(bia, "DELETE /members/{person}/time-out", caio).andExpect(status().isNoContent());
            on(bia, "DELETE /bans/{person}", davi).andExpect(status().isNoContent());

            calls.get(ana, "/" + room + "/bans").andExpect(jsonPath("$.bans", hasSize(0)))
                    .andExpect(jsonPath("$.timeOuts", hasSize(0)));
            use(davi, calls.invite(ana, room, "HOUR")).andExpect(status().isOk());
        }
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
