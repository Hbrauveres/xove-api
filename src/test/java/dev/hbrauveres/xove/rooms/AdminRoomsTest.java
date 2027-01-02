package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.profile.TestImages;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import jakarta.persistence.EntityManager;
import org.mockito.Mockito;
import dev.hbrauveres.xove.events.XoveEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** What Xovê's admins see of every room and restrict it from: who may, what may be asked, and who reads what (workspace #452). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class AdminRoomsTest {

    static final Instant NOW = Instant.parse("2027-01-02T20:00:00Z");
    static final String WHY = "a reason of its own";
    static final String SHARING = "{\"kind\":\"sharing\",\"reason\":\"" + WHY + "\"}";

    /** An address, what's sent to it, and what an admin who isn't in the room gets. */
    record Address(String call, String body, int admin) {
    }

    static List<Address> ofTheAdmins() {
        return List.of(
                new Address("GET ", null, 200),
                new Address("GET /{room}/picture", null, 200),
                new Address("PUT /{room}/restriction", SHARING, 204),
                new Address("DELETE /{room}/restriction", null, 204),
                new Address("POST /{room}/transfer", "{\"to\":\"{next}\"}", 204),
                new Address("DELETE /{room}", null, 204),
                new Address("POST /{room}/streams/stop", null, 200),
                new Address("POST /{room}/disconnect", null, 200));
    }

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
    @Autowired UserService users;
    @Autowired AccessService access;
    @Autowired EntityManager saved;
    @Autowired MutableClock clock;
    @MockitoSpyBean EventPublisher events;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping addresses;

    User admin;
    User ana;
    User bia;
    User next;
    String room;

    @BeforeEach
    void setUp() throws Exception {
        clock.set(NOW);
        tries.reset();
        admin = users.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
        ana = people.member("Ana");
        room = calls.room(ana, "Sofá");
        calls.picture(ana, room, TestImages.png(64, 64, false), 0, 0, 64, 64).andExpect(status().isOk());
        bia = people.in(room, "Bia", Role.MEMBER, 30);
        next = bia;
    }

    @ParameterizedTest
    @MethodSource("ofTheAdmins")
    void onlyXovesAdminsMayAlsoOfARoomTheyArentIn(Address address) throws Exception {
        User moderator = people.in(room, "Moderator", Role.MODERATOR, 0);
        next = moderator;
        for (User other : List.of(ana, moderator, bia, people.member("Outside"), people.stranger("Stranger"))) {
            call(other, address, room).andExpect(status().isForbidden());
            // With a session from when they were an admin.
            asAdmin(other, address, room).andExpect(status().isForbidden());
        }
        asAdmin(admin, address, room).andExpect(status().is(address.admin));
        if (address.call.contains("{room}")) {
            asAdmin(admin, address, "ZZZZZZZZ").andExpect(status().isNotFound());
        }
    }

    @Test
    void everyAddressIsHere() {
        TreeSet<String> inCode = addresses.getHandlerMethods().entrySet().stream()
                .filter(e -> e.getValue().getBeanType().equals(AdminRoomsController.class))
                .flatMap(e -> e.getKey().getPatternValues().stream()
                        .map(path -> e.getKey().getMethodsCondition().getMethods().iterator().next() + " "
                                + path.substring("/api/admin/rooms".length())))
                .collect(Collectors.toCollection(TreeSet::new));

        TreeSet<String> here = ofTheAdmins().stream().map(Address::call).collect(Collectors.toCollection(TreeSet::new));
        assertThat(here).isEqualTo(inCode);
    }

    @Test
    void theListCountsAndNeverSaysWhoIsInside() throws Exception {
        User caio = people.in(room, "Caio", Role.MEMBER, 10);
        calls.post(caio, "/" + room + "/enter", null).andExpect(status().isOk());
        calls.post(caio, "/" + room + "/streams", "{\"kind\":\"screen\",\"participantSid\":\"PA\",\"trackSid\":\"TR\"}")
                .andExpect(status().isOk());
        restrict("people", NOW.plusSeconds(3600), WHY).andExpect(status().isNoContent());

        String all = text(admins("GET", "", null).andExpect(status().isOk()));

        Map<String, Object> mine = JsonPath.<List<Map<String, Object>>>read(all, "$[?(@.code=='" + room + "')]").getFirst();
        assertThat(mine.keySet()).containsExactlyInAnyOrder("code", "name", "picture", "owner", "people", "streams", "created",
                "restriction", "next");
        assertThat(mine).containsEntry("name", "Sofá").containsEntry("people", 1).containsEntry("streams", 1);
        assertThat((Map<String, Object>) mine.get("owner")).containsEntry("code", ana.getCode()).containsEntry("name", "Ana");
        assertThat((Map<String, Object>) mine.get("restriction")).containsOnlyKeys("kind", "until", "reason")
                .containsEntry("kind", "people").containsEntry("reason", WHY);
        assertThat((Map<String, Object>) mine.get("next")).containsEntry("code", bia.getCode()).containsEntry("name", "Bia");
        assertThat(all).doesNotContain(caio.getCode());
        calls.admin(admin, "GET", ((String) mine.get("picture")).substring("/api/admin".length()), null).andExpect(status().isOk());

        clock.advance(Duration.ofHours(1));
        assertThat(JsonPath.<List<Map<String, Object>>>read(text(admins("GET", "", null)), "$[?(@.code=='" + room + "')]").getFirst())
                .as("over by the clock").doesNotContainKey("restriction");
    }

    @Test
    void handedOverItGoesToTheModeratorThereTheLongestAndItsOwnerIsAMember() throws Exception {
        User newer = people.in(room, "Newer", Role.MODERATOR, 5);
        User older = people.in(room, "Older", Role.MODERATOR, 10);
        String invite = calls.invite(ana, room, "HOUR");
        calls.put(ana, "/" + room + "/members/" + older.getCode() + "/time-out", "{\"until\":\"" + NOW.plusSeconds(3600) + "\"}")
                .andExpect(status().isNoContent());
        restrict("sharing", null, WHY).andExpect(status().isNoContent());
        assertThat(nextInTheList()).isEqualTo(older.getCode());
        Mockito.clearInvocations(events);

        transfer(older.getCode()).andExpect(status().isNoContent());

        calls.get(older, "").andExpect(jsonPath("$[0].role").value("OWNER")).andExpect(jsonPath("$[0].timeOut").doesNotExist())
                .andExpect(jsonPath("$[0].restriction.kind").value("sharing"));
        calls.get(ana, "").andExpect(jsonPath("$[0].role").value("MEMBER"));
        calls.api(people.member("Outside"), "POST", "/api/invites/" + invite + "/use", null).andExpect(status().isGone());
        assertThat(nextInTheList()).isEqualTo(newer.getCode());
        assertThat(changesTold()).singleElement().satisfies(change -> {
            assertThat(change.byAdmin()).isTrue();
            assertThat(change.members()).isTrue();
            assertThat(change.people()).containsExactlyInAnyOrder(ana.getCode(), bia.getCode(), newer.getCode(), older.getCode());
        });
    }

    @Test
    void withNoModeratorItGoesToTheMemberThereTheLongest() throws Exception {
        people.in(room, "Caio", Role.MEMBER, 10);

        transfer(bia.getCode()).andExpect(status().isNoContent());

        calls.get(bia, "").andExpect(jsonPath("$[0].role").value("OWNER"));
    }

    @Test
    void whoIsntTheNextAnyMoreGetsNothingAndNothingChanges() throws Exception {
        people.in(room, "Moderator", Role.MODERATOR, 0);

        for (String to : new String[] {"\"" + bia.getCode() + "\"", "\"" + ana.getCode() + "\"", "\"ZZZZZZZZ\"", "\"?\"", "null"}) {
            admins("POST", "/" + room + "/transfer", "{\"to\":" + to + "}").andExpect(status().isConflict());
        }

        calls.get(ana, "").andExpect(jsonPath("$[0].role").value("OWNER"));
        calls.get(bia, "").andExpect(jsonPath("$[0].role").value("MEMBER"));
    }

    @Test
    void withNobodyElseInItThereIsNoNext() throws Exception {
        calls.post(bia, "/" + room + "/leave", null).andExpect(status().isNoContent());

        assertThat(nextInTheList()).isNull();
        transfer(ana.getCode()).andExpect(status().isConflict());
    }

    @Test
    void aRoomAnAdminDeletesIsGoneForEveryoneAndTheyAreToldSo() throws Exception {
        User waiting = people.member("Waiting");
        calls.put(ana, "/" + room, "{\"asking\":true}").andExpect(status().isOk());
        calls.api(waiting, "POST", "/api/doors/" + room + "/ask", null).andExpect(status().is2xxSuccessful());
        Mockito.clearInvocations(events);

        admins("DELETE", "/" + room, null).andExpect(status().isNoContent());

        calls.get(ana, "").andExpect(jsonPath("$").isEmpty());
        calls.get(bia, "").andExpect(jsonPath("$").isEmpty());
        assertThat(changesTold()).singleElement().satisfies(change -> {
            assertThat(change.byAdmin()).isTrue();
            assertThat(change.people()).containsExactlyInAnyOrder(ana.getCode(), bia.getCode());
        });
        Mockito.verify(events).publish(new XoveEvent.RoomAnswered(waiting.getCode(), room, "Sofá", false));
    }

    private ResultActions transfer(String to) throws Exception {
        return admins("POST", "/" + room + "/transfer", "{\"to\":\"" + to + "\"}");
    }

    private String nextInTheList() throws Exception {
        List<String> next = JsonPath.read(text(admins("GET", "", null)), "$[?(@.code=='" + room + "')].next.code");
        return next.isEmpty() ? null : next.getFirst();
    }

    private List<XoveEvent.RoomChanged> changesTold() {
        return Mockito.mockingDetails(events).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(XoveEvent.RoomChanged.class::isInstance).map(XoveEvent.RoomChanged.class::cast).toList();
    }

    @Test
    void itsMembersReadTheRestrictionAndWhyUntilItsOverOrLifted() throws Exception {
        restrict("sharing", NOW.plusSeconds(3600), "  " + WHY + " ").andExpect(status().isNoContent());

        calls.get(bia, "").andExpect(jsonPath("$[0].restriction.kind").value("sharing"))
                .andExpect(jsonPath("$[0].restriction.until").value("2027-01-02T21:00:00Z"))
                .andExpect(jsonPath("$[0].restriction.reason").value(WHY));
        clock.advance(Duration.ofHours(1));
        calls.get(bia, "").andExpect(jsonPath("$[0].restriction").doesNotExist());

        restrict("closed", null, "another");
        calls.get(bia, "").andExpect(jsonPath("$[0].restriction.kind").value("closed"))
                .andExpect(jsonPath("$[0].restriction.until").isEmpty()).andExpect(jsonPath("$[0].restriction.reason").value("another"));
        admins("DELETE", "/" + room + "/restriction", null).andExpect(status().isNoContent());
        admins("DELETE", "/" + room + "/restriction", null).andExpect(status().isNoContent());
        calls.get(bia, "").andExpect(jsonPath("$[0].restriction").doesNotExist());
    }

    @Test
    void itNeedsAKindAReasonAndATimeThatCanBe() throws Exception {
        for (Duration wrong : new Duration[] {Duration.ofHours(-1), Duration.ofSeconds(20), Duration.ofDays(367)}) {
            restrict("sharing", NOW.plus(wrong), WHY).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.detail").value("A restriction lasts from 1 minute to 1 year, or until it's lifted."));
        }
        restrict("sharing", null, "  ").andExpect(status().isUnprocessableContent());
        restrict("sharing", null, "x".repeat(201)).andExpect(status().isUnprocessableContent());
        admins("PUT", "/" + room + "/restriction", "{\"kind\":\"sharing\"}").andExpect(status().isUnprocessableContent());
        admins("PUT", "/" + room + "/restriction", "{\"reason\":\"x\"}").andExpect(status().isUnprocessableContent());
        admins("PUT", "/" + room + "/restriction", "{\"kind\":\"silence\",\"reason\":\"x\"}").andExpect(status().isBadRequest());
        calls.get(bia, "").andExpect(jsonPath("$[0].restriction").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(strings = {"people", "closed"})
    void nobodyNewComesInByAnyWayAndOnlyMembersReadWhy(String kind) throws Exception {
        User outside = people.member("Outside");
        User waiting = people.member("Waiting");
        String invite = calls.invite(ana, room, "HOUR");
        calls.put(ana, "/" + room, "{\"asking\":true}").andExpect(status().isOk());
        calls.api(waiting, "POST", "/api/doors/" + room + "/ask", null).andExpect(status().is2xxSuccessful());
        restrict(kind, NOW.plusSeconds(3600), WHY);

        for (ResultActions asked : new ResultActions[] {
                calls.api(outside, "POST", "/api/invites/" + invite + "/use", null),
                calls.api(outside, "POST", "/api/doors/" + room + "/ask", null),
                calls.api(people.stranger("New"), "POST", "/api/access-requests", "{\"invite\":\"" + invite + "\"}")}) {
            asked.andExpect(status().isLocked()).andExpect(jsonPath("$.restriction.kind").value(kind))
                    .andExpect(jsonPath("$.restriction.until").value("2027-01-02T21:00:00Z"))
                    .andExpect(jsonPath("$.restriction.reason").doesNotExist());
            assertThat(text(asked)).doesNotContain(WHY);
        }
        for (ResultActions asked : new ResultActions[] {
                calls.post(ana, "/" + room + "/invites", "{\"lasts\":\"HOUR\"}"),
                calls.post(ana, "/" + room + "/asks/" + waiting.getCode() + "/let-in", null)}) {
            asked.andExpect(status().isLocked()).andExpect(jsonPath("$.restriction.reason").value(WHY));
        }
        for (String seen : List.of("/api/invites/" + invite, "/api/doors/" + room)) {
            String answer = text(calls.api(outside, "GET", seen, null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.name").value("Sofá")).andExpect(jsonPath("$.restriction.kind").value(kind)));
            assertThat(answer).doesNotContain(WHY);
        }

        clock.advance(Duration.ofMinutes(61));
        saved.clear();
        calls.post(ana, "/" + room + "/asks/" + waiting.getCode() + "/let-in", null).andExpect(status().is2xxSuccessful());
    }

    /** Their invite came with their request for access, from before the restriction. */
    @Test
    void letIntoXoveWhileTheRoomTakesNobodyTheirInviteStaysTheirsForLater() throws Exception {
        User nina = people.stranger("Nina");
        String invite = calls.invite(ana, room, "HOUR");
        calls.api(nina, "POST", "/api/access-requests", "{\"invite\":\"" + invite + "\"}").andExpect(status().isCreated());
        restrict("people", null, WHY);

        access.approve(nina.getCode(), admin);

        calls.get(nina, "").andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        calls.api(nina, "POST", "/api/invites/" + invite + "/use", null).andExpect(status().isLocked());
        calls.api(people.member("Other"), "POST", "/api/invites/" + invite + "/use", null).andExpect(status().isGone());
        admins("DELETE", "/" + room + "/restriction", null);
        calls.api(nina, "POST", "/api/invites/" + invite + "/use", null).andExpect(status().isOk());
    }

    @Test
    void withNobodyNewItsMembersStillGoInAndShare() throws Exception {
        restrict("people", null, WHY);

        calls.post(bia, "/" + room + "/enter", null).andExpect(status().isOk());
        calls.post(bia, "/" + room + "/streams", "{\"kind\":\"screen\",\"participantSid\":\"PA\",\"trackSid\":\"TR\"}")
                .andExpect(status().isOk());
    }

    private ResultActions restrict(String kind, Instant until, String reason) throws Exception {
        return admins("PUT", "/" + room + "/restriction", "{\"kind\":\"" + kind + "\",\"until\":"
                + (until == null ? "null" : "\"" + until + "\"") + ",\"reason\":\"" + reason + "\"}");
    }

    private ResultActions admins(String method, String path, String body) throws Exception {
        return calls.admin(admin, method, "/rooms" + path, body);
    }

    private String bodyOf(Address address) {
        return address.body == null ? null : address.body.replace("{next}", next.getCode());
    }

    private ResultActions call(User me, Address address, String room) throws Exception {
        String[] call = address.call.split(" ", 2);
        return calls.api(me, call[0], "/api/admin/rooms" + call[1].replace("{room}", room), bodyOf(address));
    }

    private ResultActions asAdmin(User me, Address address, String room) throws Exception {
        String[] call = address.call.split(" ", 2);
        return calls.admin(me, call[0], "/rooms" + call[1].replace("{room}", room), bodyOf(address));
    }

    private static String text(ResultActions answer) throws Exception {
        return answer.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }
}
