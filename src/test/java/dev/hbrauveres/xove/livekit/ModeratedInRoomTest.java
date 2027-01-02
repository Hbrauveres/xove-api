package dev.hbrauveres.xove.livekit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpServer;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventHub;
import dev.hbrauveres.xove.events.Program;
import dev.hbrauveres.xove.events.TabOutput;
import dev.hbrauveres.xove.inside.LiveRooms;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Muting, stopping streams and putting several people out (workspace #381), as LiveKit and each one's open app
 * hear them, with a small server in LiveKit's place where everyone's microphone and sound are on. Nothing is
 * rolled back: both are told from other threads.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = {
        "xove.admin-emails=admin@example.com",
        "xove.livekit.url=ws://localhost:1",
        "xove.livekit.api-key=APItest",
        "xove.livekit.api-secret=0123456789abcdef0123456789abcdef0123456789abcdef", // gitleaks:allow (fake test value)
        "xove.livekit.room=test"
})
class ModeratedInRoomTest {

    static final Duration SOON = Duration.ofSeconds(20);
    static final String ON = """
            {"tracks":[{"sid":"TR_MIC","source":"MICROPHONE"},{"sid":"TR_1","source":"SCREEN_SHARE"},
             {"sid":"TR_SOUND","source":"SCREEN_SHARE_AUDIO"}]}""";

    record Asked(String method, JsonNode body) {
    }

    static final List<Asked> ASKED = new CopyOnWriteArrayList<>();
    static final HttpServer LIVEKIT = liveKit();

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired UserService users;
    @Autowired EventHub hub;
    @Autowired LiveRooms live;
    @Autowired KafkaListenerEndpointRegistry listeners;

    User ana;
    User bia;
    User caio;
    String sofa;
    Heard anas;
    Heard bias;

    /** What an app was sent, as "name data". */
    static final class Heard implements TabOutput {
        final List<String> lines = new CopyOnWriteArrayList<>();

        @Override
        public void event(String name, String data) {
            lines.add(name + " " + data);
        }

        @Override
        public void comment(String text) {
        }

        @Override
        public void close() {
        }

        void waitFor(String line) {
            await().atMost(SOON).untilAsserted(() -> assertThat(lines).contains(line));
        }
    }

    @DynamicPropertySource
    static void whereLiveKitIs(DynamicPropertyRegistry settings) {
        settings.add("xove.livekit.api-url", () -> "http://localhost:" + LIVEKIT.getAddress().getPort());
    }

    static HttpServer liveKit() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/twirp/livekit.RoomService/", exchange -> {
                String method = exchange.getRequestURI().getPath().replaceAll(".*/", "");
                ASKED.add(new Asked(method, JsonMapper.shared().readTree(exchange.getRequestBody().readAllBytes())));
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(("GetParticipant".equals(method) ? ON : "{}").getBytes(StandardCharsets.UTF_8));
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void stopLiveKit() {
        LIVEKIT.stop(0);
    }

    @BeforeEach
    void setUp() throws Exception {
        ContainerTestUtils.waitForAssignment(listeners.getListenerContainer("xove-events"), 1);
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MODERATOR, 0);
        caio = people.in(sofa, "Caio", Role.MEMBER, 0);
        anas = open(ana);
        bias = open(bia);
        for (User person : List.of(ana, bia, caio)) {
            calls.post(person, "/" + sofa + "/enter", null).andExpect(status().isOk());
        }
    }

    @AfterEach
    void closeEveryStream() {
        hub.stop();
        hub.start();
    }

    @Test
    void aMicrophoneAndAStreamsSoundAreTurnedOffAndOnlyTheirPersonHearsIt() throws Exception {
        calls.post(ana, "/" + sofa + "/members/" + bia.getCode() + "/microphone/off", null).andExpect(status().isNoContent());
        calls.post(ana, "/" + sofa + "/members/" + bia.getCode() + "/streams/screen/mute", null).andExpect(status().isNoContent());

        bias.waitFor("microphone.off {\"room\":\"" + sofa + "\"}");
        bias.waitFor("stream.muted {\"room\":\"" + sofa + "\",\"kind\":\"screen\"}");
        List<JsonNode> muted = asked("MutePublishedTrack", bia);
        assertThat(muted).extracting(body -> body.get("track_sid").asString()).containsExactly("TR_MIC", "TR_SOUND");
        assertThat(muted).allMatch(body -> body.get("muted").asBoolean());
        assertThat(asked("UpdateParticipant", bia)).as("they may turn both on again").isEmpty();
        assertThat(anas.lines).noneMatch(line -> line.startsWith("microphone.off") || line.startsWith("stream.muted"));
    }

    @Test
    void mutingAsksForTheRoleAndForSomeoneWhoIsInTheRoomNow() throws Exception {
        String bias = "/" + sofa + "/members/" + bia.getCode();
        for (String what : List.of("/microphone/off", "/streams/screen/mute")) {
            calls.post(caio, bias + what, null).andExpect(status().isForbidden());
            calls.post(bia, bias + what, null).andExpect(status().isForbidden());
            calls.post(bia, "/" + sofa + "/members/" + ana.getCode() + what, null).andExpect(status().isForbidden());
            calls.post(ana, "/" + sofa + "/members/" + people.member("Outside").getCode() + what, null).andExpect(status().isNotFound());
        }
        calls.post(caio, "/" + sofa + "/exit", null);
        calls.post(bia, "/" + sofa + "/members/" + caio.getCode() + "/microphone/off", null).andExpect(status().isConflict());
        calls.post(ana, bias + "/streams/camera/mute", null).andExpect(status().isNotFound());
    }

    @Test
    void stoppedStreamsEndAndTheirPersonMayShareAgainWithAnotherTrack() throws Exception {
        share(bia, "screen", "TR_1").andExpect(status().isOk());
        share(bia, "camera", "TR_2").andExpect(status().isOk());

        calls.post(ana, "/" + sofa + "/streams/stop", streams(bia, "screen"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stopped[*].code", contains(bia.getCode())))
                .andExpect(jsonPath("$.stopped[*].kind", contains("screen"))).andExpect(jsonPath("$.refused", empty()));

        bias.waitFor("stream.ended {\"room\":\"" + sofa + "\",\"code\":\"" + bia.getCode() + "\",\"kind\":\"screen\",\"byModerator\":true}");
        anas.waitFor("stream.ended {\"room\":\"" + sofa + "\",\"code\":\"" + bia.getCode() + "\",\"kind\":\"screen\"}");
        assertThat(anas.lines).noneMatch(line -> line.contains("byModerator"));
        await().atMost(SOON).until(() -> asked("UpdateParticipant", bia).size() == 2);
        assertThat(asked("UpdateParticipant", bia)).extracting(body -> body.get("permission").get("canPublishSources").valueStream()
                .map(JsonNode::asString).toList()).containsExactly(List.of("CAMERA", "MICROPHONE"),
                List.of("SCREEN_SHARE", "SCREEN_SHARE_AUDIO", "CAMERA", "MICROPHONE"));
        assertThat(live.find(sofa).orElseThrow().streams().all()).extracting(stream -> stream.kind().id()).containsExactly("camera");

        share(bia, "screen", "TR_1").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("stopped"));
        share(bia, "screen", "TR_3").andExpect(status().isOk());
    }

    /** As when they end it themselves: who was live, and nothing of who stopped it (workspace #455). */
    @Test
    void whoWasStoppedWasLiveEarlierAndNobodyReadsThatAModeratorDidIt() throws Exception {
        share(bia, "screen", "TR_1").andExpect(status().isOk());

        calls.post(ana, "/" + sofa + "/streams/stop", streams(bia, null)).andExpect(status().isOk());

        anas.waitFor("earlier.changed {\"code\":\"" + sofa + "\"}");
        String read = calls.api(caio, "GET", "/api/earlier", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[?(@.what=='live')].code", contains(bia.getCode())))
                .andReturn().getResponse().getContentAsString();
        assertThat(read).doesNotContainIgnoringCase("moderator");
    }

    @Test
    void ofSeveralStreamsWhoMayNotBeStoppedIsRefusedAndTheRestEnd() throws Exception {
        for (User person : List.of(ana, bia, caio)) {
            share(person, "screen", "TR_" + person.getCode()).andExpect(status().isOk());
        }
        User outside = people.member("Outside");

        calls.post(bia, "/" + sofa + "/streams/stop", "{\"streams\":[" + String.join(",", one(ana), one(bia), one(caio), one(outside)) + "]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.stopped[*].code", contains(caio.getCode())))
                .andExpect(jsonPath("$.refused", contains(ana.getCode(), bia.getCode())));

        assertThat(live.outside(sofa).streams()).hasSize(2);
    }

    @Test
    void anAdminOfXoveWhoIsAMemberStopsAndDisconnectsAnyoneButThemselves() throws Exception {
        User admin = users.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
        people.put(sofa, admin, Role.MEMBER, 0);
        share(ana, "screen", "TR_1").andExpect(status().isOk());

        calls.post(admin, "/" + sofa + "/streams/stop", streams(ana, null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.stopped[*].code", contains(ana.getCode())));
        calls.post(admin, "/" + sofa + "/disconnect", "{\"codes\":[\"" + ana.getCode() + "\",\"" + admin.getCode() + "\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.disconnected", contains(ana.getCode())))
                .andExpect(jsonPath("$.refused", contains(admin.getCode())));
        calls.post(admin, "/" + sofa + "/members/" + bia.getCode() + "/microphone/off", null).andExpect(status().isForbidden());
    }

    @Test
    void severalAreDisconnectedEachHearsItAndWhoJustLeftIsInNeither() throws Exception {
        calls.post(caio, "/" + sofa + "/exit", null).andExpect(status().isNoContent());

        calls.post(ana, "/" + sofa + "/disconnect", "{\"codes\":[\"" + bia.getCode() + "\",\"" + caio.getCode() + "\",\""
                        + ana.getCode() + "\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.disconnected", contains(bia.getCode())))
                .andExpect(jsonPath("$.refused", contains(ana.getCode())));

        await().atMost(SOON).until(() -> bias.lines.stream().anyMatch(line -> line.startsWith("seat.updated")
                && line.contains("\"status\":\"out\"") && line.contains("\"disconnected\":true")));
        await().atMost(SOON).until(() -> !asked("RemoveParticipant", bia).isEmpty());
        assertThat(live.isInside(sofa, bia.getCode())).isFalse();
        assertThat(live.isInside(sofa, ana.getCode())).isTrue();
        calls.post(bia, "/" + sofa + "/enter", null).andExpect(status().isOk());
    }

    private Heard open(User person) {
        Heard heard = new Heard();
        hub.open(person.getCode(), Program.APP, heard);
        return heard;
    }

    private org.springframework.test.web.servlet.ResultActions share(User person, String kind, String track) throws Exception {
        return calls.post(person, "/" + sofa + "/streams",
                "{\"kind\":\"" + kind + "\",\"participantSid\":\"PA_1\",\"trackSid\":\"" + track + "\"}");
    }

    private static String streams(User person, String kind) {
        return "{\"streams\":[{\"code\":\"" + person.getCode() + "\"" + (kind == null ? "" : ",\"kind\":\"" + kind + "\"") + "}]}";
    }

    private static String one(User person) {
        return "{\"code\":\"" + person.getCode() + "\"}";
    }

    private static List<JsonNode> asked(String method, User person) {
        return ASKED.stream().filter(one -> one.method().equals(method)).map(Asked::body)
                .filter(body -> person.getCode().equals(body.path("identity").asString(""))).toList();
    }
}
