package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.inside.ChatController;
import dev.hbrauveres.xove.inside.InsideController;
import dev.hbrauveres.xove.inside.StillsController;
import dev.hbrauveres.xove.profile.TestImages;
import dev.hbrauveres.xove.user.User;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Every address inside a room, called by every role, by someone who isn't in it, and by someone who isn't on
 * Xovê (workspace ADR-0164). A new address fails here until it says who may use it.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class RoomsAccessTest {

    private static final String PICTURE = "PUT /{room}/picture";
    private static final String STILL = "PUT /{room}/streams/{kind}/still";

    /** An address, what's sent to it, and what the owner, a moderator and a member get. */
    record Address(String call, String body, int owner, int moderator, int member) {
    }

    static List<Address> inARoom() {
        return List.of(
                new Address("PUT /{room}", "{\"name\":\"Sala\"}", 200, 403, 403),
                new Address("DELETE /{room}", null, 204, 403, 403),
                new Address("GET /{room}/picture", null, 200, 200, 200),
                new Address(PICTURE, null, 200, 200, 403),
                new Address("DELETE /{room}/picture", null, 200, 200, 403),
                new Address("PUT /{room}/favorite", "{\"on\":true}", 200, 200, 200),
                new Address("GET /{room}/members", null, 200, 200, 200),
                new Address("PUT /{room}/members/{person}", "{\"role\":\"MODERATOR\"}", 200, 403, 403),
                new Address("DELETE /{room}/members/{person}", null, 200, 200, 403),
                new Address("POST /{room}/owner", "{\"code\":\"{person}\"}", 200, 403, 403),
                new Address("POST /{room}/leave", null, 409, 204, 204),
                // On a member (workspace #104).
                new Address("POST /{room}/members/{person}/disconnect", null, 204, 204, 403),
                new Address("PUT /{room}/members/{person}/time-out", "{\"until\":\"{soon}\"}", 204, 204, 403),
                new Address("DELETE /{room}/members/{person}/time-out", null, 204, 204, 403),
                new Address("PUT /{room}/bans/{person}", "{}", 204, 204, 403),
                new Address("DELETE /{room}/bans/{person}", null, 204, 204, 403),
                new Address("GET /{room}/bans", null, 200, 200, 403),
                // On a member who isn't in it now (workspace #381).
                new Address("POST /{room}/members/{person}/microphone/off", null, 409, 409, 403),
                new Address("POST /{room}/members/{person}/streams/screen/mute", null, 409, 409, 403),
                new Address("POST /{room}/streams/stop", "{\"streams\":[{\"code\":\"{person}\"}]}", 200, 200, 403),
                new Address("POST /{room}/disconnect", "{\"codes\":[\"{person}\"]}", 200, 200, 403),
                // Being in it (workspace spec 0448): the same for every role. Nobody went in here, but into a seat.
                new Address("POST /{room}/enter", null, 200, 200, 200),
                new Address("POST /{room}/exit", null, 204, 204, 204),
                new Address("POST /{room}/accept", null, 409, 409, 409),
                new Address("POST /{room}/video", null, 409, 409, 409),
                new Address("POST /{room}/streams", "{\"kind\":\"screen\",\"participantSid\":\"PA\",\"trackSid\":\"TR\"}", 409, 409, 409),
                new Address("POST /{room}/streams/{kind}/settings", "{\"quality\":\"720p\",\"mode\":\"smooth\"}", 409, 409, 409),
                new Address("POST /{room}/streams/{kind}/stop", null, 409, 409, 409),
                new Address("PUT /{room}/streams/{kind}/cover", "{\"cover\":\"" + "A".repeat(2304) + "\"}", 409, 409, 409),
                new Address("PUT /{room}/streams/{kind}/preview", "{\"on\":false}", 409, 409, 409),
                new Address("GET /{room}/streams/{kind}/still", null, 404, 404, 404),
                new Address(STILL, null, 409, 409, 409),
                new Address("POST /{room}/messages", "{\"text\":\"oi\"}", 409, 409, 409),
                new Address("PUT /{room}/messages/{message}/reactions", "{\"emoji\":\"👍\",\"on\":true}", 409, 409, 409),
                new Address("DELETE /{room}/messages/{message}", null, 409, 409, 409),
                new Address("PUT /{room}/typing", "{\"on\":true}", 409, 409, 409),
                new Address("GET /{room}/outside", null, 200, 200, 200),
                new Address("POST /{room}/talked", "{\"seconds\":1}", 409, 409, 409),
                new Address("PUT /{room}/watching", "{}", 409, 409, 409));
    }

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    /** By its name: Spring has more than one. */
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping addresses;
    @MockitoSpyBean EventPublisher events;

    @ParameterizedTest
    @MethodSource("inARoom")
    void eachRoleGetsWhatWasDecided(Address address) throws Exception {
        Map<Role, Integer> decided = new EnumMap<>(Map.of(
                Role.OWNER, address.owner, Role.MODERATOR, address.moderator, Role.MEMBER, address.member));
        for (Role role : Role.values()) {
            // A room each: some of these end it.
            Setting s = setting();
            assertThat(call(address, s, s.as.get(role))).as("%s as %s", address.call, role).isEqualTo(decided.get(role));
        }
    }

    @ParameterizedTest
    @MethodSource("inARoom")
    void outsideARoomItIsAsIfItDidNotExist(Address address) throws Exception {
        Setting s = setting();

        var outside = answer(address, s, people.member("Outside"));
        var none = answer(address, new Setting("ZZZZZZZZ", s.person, s.as), s.as.get(Role.OWNER));
        assertThat(outside.getStatus()).as("someone who isn't in it").isEqualTo(404);
        assertThat(none.getStatus()).as("no such room").isEqualTo(404);
        assertThat(outside.getContentAsString().replace(s.room, "")).as("the same words")
                .isEqualTo(none.getContentAsString().replace("ZZZZZZZZ", ""));
        assertThat(call(address, s, people.stranger("Stranger"))).as("someone who isn't on Xovê").isEqualTo(403);
    }

    @Test
    void aModeratorChangesAllButTheNameAndAMemberNothing() throws Exception {
        Setting s = setting();
        User moderator = s.as.get(Role.MODERATOR);

        for (String change : List.of("{\"voice\":\"nobody\"}", "{\"asking\":true}", "{\"description\":\"Outra\"}")) {
            calls.put(s.as.get(Role.MEMBER), "/" + s.room, change).andExpect(status().isForbidden());
            calls.put(people.member("Outside"), "/" + s.room, change).andExpect(status().isNotFound());
            calls.put(moderator, "/" + s.room, change).andExpect(status().isOk());
        }

        calls.get(s.as.get(Role.OWNER), "").andExpect(jsonPath("$[0].name").value("Sofá"))
                .andExpect(jsonPath("$[0].voice").value("nobody")).andExpect(jsonPath("$[0].asking").value(true))
                .andExpect(jsonPath("$[0].description").value("Outra"));
    }

    @Test
    void aModeratorWithAnOldNameSavesNothingAndNeverPutsItBack() throws Exception {
        Setting s = setting();
        User owner = s.as.get(Role.OWNER);
        User moderator = s.as.get(Role.MODERATOR);
        String all = "{\"name\":\"Sofá\",\"voice\":\"nobody\",\"asking\":true,\"description\":\"Outra\"}";
        calls.put(moderator, "/" + s.room, "{\"name\":\"Sofá\",\"description\":\"Filmes\"}").andExpect(status().isOk());
        calls.put(owner, "/" + s.room, "{\"name\":\"Sala\"}").andExpect(status().isOk());

        calls.put(moderator, "/" + s.room, all).andExpect(status().isForbidden());

        calls.get(owner, "").andExpect(jsonPath("$[0].name").value("Sala"))
                .andExpect(jsonPath("$[0].voice").value("everyone")).andExpect(jsonPath("$[0].asking").value(false))
                .andExpect(jsonPath("$[0].description").value("Filmes"));
        calls.put(moderator, "/" + s.room, all.replace("Sofá", "Sala")).andExpect(status().isOk());
        calls.get(owner, "").andExpect(jsonPath("$[0].voice").value("nobody"));
    }

    @Test
    void aModeratorTakesOutMembersOnlyAndTheOwnerAnyoneElse() throws Exception {
        Setting s = setting();
        User owner = s.as.get(Role.OWNER);
        User moderator = s.as.get(Role.MODERATOR);
        User another = people.in(s.room, "Another", Role.MODERATOR, 0);

        for (User one : List.of(owner, another)) {
            calls.delete(moderator, "/" + s.room + "/members/" + one.getCode()).andExpect(status().isForbidden());
        }
        calls.delete(moderator, "/" + s.room + "/members/" + moderator.getCode()).andExpect(status().isConflict());
        calls.get(owner, "/" + s.room + "/members").andExpect(jsonPath("$.length()").value(5));
        calls.delete(moderator, "/" + s.room + "/members/" + s.person.getCode()).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4));
        calls.delete(owner, "/" + s.room + "/members/" + another.getCode()).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void onlyItsMembersReadWhatARoomIsFor() throws Exception {
        Setting s = setting();
        calls.put(s.as.get(Role.OWNER), "/" + s.room, "{\"description\":\"Filmes de sexta\"}").andExpect(status().isOk());

        User outside = people.member("Outside");

        calls.get(s.as.get(Role.MEMBER), "").andExpect(jsonPath("$[0].description").value("Filmes de sexta"));
        calls.get(outside, "").andExpect(jsonPath("$").isEmpty());
        // Its link, open to whoever has it while people can ask, doesn't say it either.
        calls.put(s.as.get(Role.OWNER), "/" + s.room, "{\"asking\":true}").andExpect(status().isOk());
        assertThat(calls.api(outside, "GET", "/api/doors/" + s.room, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).doesNotContain("Filmes");
    }

    @Test
    void someoneNotOnXoveHasNoRoomsAndMakesNone() throws Exception {
        User stranger = people.stranger("Stranger");

        calls.get(stranger, "").andExpect(status().isForbidden());
        calls.post(stranger, "", "{\"name\":\"Sala\"}").andExpect(status().isForbidden());
    }

    @Test
    void everyAddressIsHere() {
        TreeSet<String> inCode = addresses.getHandlerMethods().entrySet().stream()
                .filter(e -> Set.of(RoomsController.class, InsideController.class, StillsController.class, ChatController.class,
                        ModerationController.class).contains(e.getValue().getBeanType()))
                .flatMap(e -> e.getKey().getPatternValues().stream()
                        .map(path -> e.getKey().getMethodsCondition().getMethods().iterator().next() + " "
                                + path.substring("/api/rooms".length())))
                .filter(call -> call.contains("{room}"))
                .collect(Collectors.toCollection(TreeSet::new));

        TreeSet<String> here = inARoom().stream().map(Address::call).collect(Collectors.toCollection(TreeSet::new));
        assertThat(here).isEqualTo(inCode);
    }

    /** A room with a picture, someone of each role, and one more member to act on. */
    record Setting(String room, User person, Map<Role, User> as) {
    }

    private Setting setting() throws Exception {
        User owner = people.member("Owner");
        String room = calls.room(owner, "Sofá");
        calls.picture(owner, room, TestImages.png(64, 64, false), 0, 0, 64, 64);
        return new Setting(room, people.in(room, "Person", Role.MEMBER, 0), Map.of(Role.OWNER, owner,
                Role.MODERATOR, people.in(room, "Moderator", Role.MODERATOR, 0),
                Role.MEMBER, people.in(room, "Member", Role.MEMBER, 0)));
    }

    private int call(Address address, Setting s, User me) throws Exception {
        return answer(address, s, me).getStatus();
    }

    private MockHttpServletResponse answer(Address address, Setting s, User me) throws Exception {
        if (STILL.equals(address.call)) {
            return calls.still(me, s.room, "screen", TestImages.jpeg(64, 36)).andReturn().getResponse();
        }
        var answer = PICTURE.equals(address.call)
                ? calls.picture(me, s.room, TestImages.png(64, 64, false), 0, 0, 64, 64)
                : calls.send(me, address.call.split(" ")[0], filled(address.call.split(" ")[1], s), filled(address.body, s));
        return answer.andReturn().getResponse();
    }

    private static String filled(String text, Setting s) {
        return text == null ? null : text.replace("{room}", s.room).replace("{person}", s.person.getCode()).replace("{kind}", "screen")
                .replace("{soon}", Instant.now().plusSeconds(3600).toString())
                .replace("{message}", "N0MSG001");
    }
}
