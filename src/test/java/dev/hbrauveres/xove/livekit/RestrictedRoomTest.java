package dev.hbrauveres.xove.livekit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventHub;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.Program;
import dev.hbrauveres.xove.events.TabOutput;
import dev.hbrauveres.xove.events.XoveEvent;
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
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A restricted room (workspace #452), as who is in it, their open apps and LiveKit live it, with a small server in
 * LiveKit's place. Nothing is rolled back: all are told from other threads, which see only what's saved.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "xove.admin-emails=admin@example.com",
        "xove.room.seats=2",
        "xove.livekit.url=ws://localhost:1",
        "xove.livekit.api-key=APItest",
        "xove.livekit.api-secret=0123456789abcdef0123456789abcdef0123456789abcdef", // gitleaks:allow (fake test value)
        "xove.livekit.room=test"
})
class RestrictedRoomTest {

    static final Instant NOW = Instant.parse("2027-01-02T20:00:00Z");
    static final Duration SOON = Duration.ofSeconds(20);
    static final String ON = "{}";
    static final String WHY = "a reason of its own";
    static final String SCREEN = "{\"kind\":\"screen\",\"participantSid\":\"PA_1\",\"trackSid\":\"TR_1\"}";
    static final List<String> ALL = List.of("SCREEN_SHARE", "SCREEN_SHARE_AUDIO", "CAMERA", "MICROPHONE");

    record Asked(String method, JsonNode body) {
    }

    static final List<Asked> ASKED = new CopyOnWriteArrayList<>();
    static final HttpServer LIVEKIT = liveKit();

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
    @Autowired UserService users;
    @Autowired EventHub hub;
    @Autowired LiveRooms live;
    @Autowired MutableClock clock;
    @Autowired ConfigurableApplicationContext context;
    @Autowired KafkaListenerEndpointRegistry listeners;
    @MockitoSpyBean EventPublisher events;

    User admin;
    User ana;
    User bia;
    String sofa;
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

        void waitFor(Predicate<String> line) {
            await().atMost(SOON).untilAsserted(() -> assertThat(lines).anyMatch(line));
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
        clock.set(NOW);
        admin = users.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
        bias = new Heard();
        hub.open(bia.getCode(), Program.APP, bias);
        enter(bia).andExpect(status().isOk());
    }

    @AfterEach
    void closeEveryStream() {
        hub.stop();
        hub.start();
    }

    @Test
    void withoutSharingStreamsEndAndNobodyMayStartOneUntilItsLiftedAndThenNothingStartsByItself() throws Exception {
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());

        restrict("sharing", null).andExpect(status().isNoContent());

        await().atMost(SOON).until(() -> maySend(bia).contains(List.of("MICROPHONE")));
        assertThat(live.outside(sofa).streams()).isEmpty();
        assertThat(live.isInside(sofa, bia.getCode())).isTrue();
        bias.waitFor(line -> line.startsWith("room.updated") && line.contains("\"kind\":\"sharing\"") && line.contains(WHY));
        refused(calls.post(bia, "/" + sofa + "/streams", SCREEN), "sharing");
        calls.post(bia, "/" + sofa + "/exit", null);
        enter(bia).andExpect(status().isOk());
        assertThat(passOf(bia)).as("going out and in again").isEqualTo(List.of("microphone"));

        calls.admin(admin, "DELETE", "/rooms/" + sofa + "/restriction", null).andExpect(status().isNoContent());

        await().atMost(SOON).until(() -> maySend(bia).getLast().equals(ALL));
        assertThat(live.outside(sofa).streams()).isEmpty();
        assertThat(ASKED).noneMatch(one -> one.method().equals("MutePublishedTrack"));
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("stopped"));
        calls.post(bia, "/" + sofa + "/streams", SCREEN.replace("TR_1", "TR_2")).andExpect(status().isOk());
    }

    /** Saved between the moment they were let share and the moment their stream is there. */
    @Test
    void aStreamThatCrossesTheRestrictionDoesntStay() throws Exception {
        List<Thread> others = new CopyOnWriteArrayList<>();
        Mockito.doAnswer(call -> {
            Object told = call.callRealMethod();
            if (call.getArgument(0) instanceof XoveEvent.InRoom(String room, XoveEvent event)
                    && room.equals(sofa) && event instanceof XoveEvent.StreamUpdated) {
                others.add(Thread.ofPlatform().start(() -> {
                    try {
                        restrict("sharing", null);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }));
                await().atMost(SOON).until(() -> calls.get(ana, "").andReturn().getResponse().getContentAsString().contains(WHY));
            }
            return told;
        }).when(events).publishNow(Mockito.any());

        refused(calls.post(bia, "/" + sofa + "/streams", SCREEN), "sharing");

        others.getFirst().join(SOON);
        assertThat(live.outside(sofa).streams()).isEmpty();
    }

    @Test
    void aClosedRoomIsEmptyAndNobodyGoesInAgainByAnyWay() throws Exception {
        enter(ana).andExpect(status().isOk());
        User caio = people.in(sofa, "Caio", Role.MEMBER, 0);
        enter(caio).andExpect(jsonPath("$.status").value("waiting"));

        restrict("closed", null).andExpect(status().isNoContent());

        assertThat(live.find(sofa).orElseThrow().seats().standings()).isEmpty();
        bias.waitFor(line -> line.startsWith("seat.updated") && line.contains("\"status\":\"out\"")
                && line.contains("\"disconnected\":true"));
        await().atMost(SOON).until(() -> closed() == 1);
        for (User person : List.of(ana, bia, caio)) {
            refused(enter(person), "closed");
            refused(calls.post(person, "/" + sofa + "/accept", null), "closed");
            refused(calls.post(person, "/" + sofa + "/video", null), "closed");
            refused(calls.post(person, "/" + sofa + "/streams", SCREEN), "closed");
        }

        // With a pass from before, or a connection LiveKit brings back by itself.
        int before = asked("RemoveParticipant", bia).size();
        joins(bia);
        await().atMost(SOON).until(() -> asked("RemoveParticipant", bia).size() > before);
        assertThat(maySend(bia).getLast()).isEmpty();
    }

    /** Its members still read who was live, as they still see the room, and why it's restricted isn't there. */
    @ParameterizedTest
    @ValueSource(strings = {"sharing", "closed"})
    void whoWasLiveUntilTheRestrictionIsInEarlierAndNobodyElseIs(String kind) throws Exception {
        enter(ana).andExpect(status().isOk());
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());

        restrict(kind, null).andExpect(status().isNoContent());
        refused(calls.post(ana, "/" + sofa + "/streams", SCREEN), kind);

        bias.waitFor(line -> line.startsWith("earlier.changed") && line.contains(sofa));
        String read = calls.api(ana, "GET", "/api/earlier", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[?(@.what=='live')].code", contains(bia.getCode())))
                .andReturn().getResponse().getContentAsString();
        assertThat(read).doesNotContain(WHY);
    }

    /** Both at once: refused, or put out with everyone. */
    @RepeatedTest(5)
    void whoGoesInAsTheRoomClosesIsntInside() throws Exception {
        CyclicBarrier together = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var going = threads.submit(() -> {
                together.await();
                return enter(ana);
            });
            var closing = threads.submit(() -> {
                together.await();
                return restrict("closed", null);
            });
            going.get();
            closing.get().andExpect(status().isNoContent());
        }

        assertThat(live.find(sofa).orElseThrow().seats().standings()).isEmpty();
    }

    @Test
    void aClosedRoomStaysClosedAcrossARestartAndOpensAtItsTime() throws Exception {
        restrict("closed", NOW.plusSeconds(3600));
        await().atMost(SOON).until(() -> closed() == 1);

        started();
        await().atMost(SOON).until(() -> closed() == 2);
        refused(enter(bia), "closed");

        clock.advance(Duration.ofHours(1));
        enter(bia).andExpect(status().isOk());
        bias.lines.clear();
        started();
        bias.waitFor(line -> line.startsWith("room.updated") && line.contains(sofa) && !line.contains("restriction"));
        assertThat(live.isInside(sofa, bia.getCode())).as("its own end puts nobody out").isTrue();
        assertThat(closed()).isEqualTo(2);
    }

    @Test
    void stoppingAndDisconnectingEveryoneLeavesTheAdminAndTheyMayComeBack() throws Exception {
        people.put(sofa, admin, Role.MEMBER, 0);
        enter(admin).andExpect(status().isOk());
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());

        calls.admin(admin, "POST", "/rooms/" + sofa + "/streams/stop", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1));
        bias.waitFor(line -> line.startsWith("stream.ended") && line.contains("\"byAdmin\":true"));
        calls.admin(admin, "POST", "/rooms/" + sofa + "/disconnect", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1));

        bias.waitFor(line -> line.startsWith("seat.updated") && line.contains("\"disconnected\":true") && line.contains("\"byAdmin\":true"));
        assertThat(bias.lines).noneMatch(line -> line.contains("byModerator"));
        assertThat(live.isInside(sofa, admin.getCode())).isTrue();
        assertThat(live.isInside(sofa, bia.getCode())).isFalse();
        enter(bia).andExpect(status().isOk());
        calls.post(admin, "/" + sofa + "/exit", null);
    }

    @Test
    void handedOverAndThenDeletedByAnAdminEveryoneHearsThatAnAdminDidItAndNotWho() throws Exception {
        calls.admin(admin, "POST", "/rooms/" + sofa + "/transfer", "{\"to\":\"" + bia.getCode() + "\"}").andExpect(status().isNoContent());
        bias.waitFor(line -> line.startsWith("room.updated") && line.contains("\"role\":\"OWNER\"") && line.endsWith(",\"byAdmin\":true}"));
        assertThat(live.isInside(sofa, bia.getCode())).as("nobody is put out by it").isTrue();

        calls.admin(admin, "DELETE", "/rooms/" + sofa, null).andExpect(status().isNoContent());

        bias.waitFor(line -> line.equals("room.gone {\"code\":\"" + sofa + "\",\"byAdmin\":true}"));
        assertThat(live.find(sofa)).isEmpty();
        await().atMost(SOON).until(() -> closed() == 1);
        assertThat(bias.lines).noneMatch(line -> line.contains(admin.getCode()));
    }

    @Test
    void withoutSharingWhoWasLiveHearsThatAnAdminStoppedIt() throws Exception {
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());

        restrict("sharing", null).andExpect(status().isNoContent());

        bias.waitFor(line -> line.startsWith("stream.ended") && line.contains("\"byAdmin\":true"));
    }

    @Test
    void theReasonIsNeverLoggedNorSentThroughKafka(CapturedOutput log) throws Exception {
        restrict("closed", null);
        bias.waitFor(line -> line.startsWith("room.updated") && line.contains(WHY));
        refused(enter(bia), "closed");

        assertThat(Mockito.mockingDetails(events).getInvocations()).noneMatch(told -> told.toString().contains(WHY));
        assertThat(log.getAll()).doesNotContain(WHY);
    }

    private void refused(ResultActions answer, String kind) throws Exception {
        answer.andExpect(status().isLocked()).andExpect(jsonPath("$.restriction.kind").value(kind))
                .andExpect(jsonPath("$.restriction.reason").value(WHY));
    }

    private ResultActions enter(User person) throws Exception {
        return calls.post(person, "/" + sofa + "/enter", null);
    }

    private ResultActions restrict(String kind, Instant until) throws Exception {
        return calls.admin(admin, "PUT", "/rooms/" + sofa + "/restriction", "{\"kind\":\"" + kind + "\",\"until\":"
                + (until == null ? "null" : "\"" + until + "\"") + ",\"reason\":\"" + WHY + "\"}");
    }

    /** As when the API starts: nobody asks for anything, and it's found in the database. */
    private void started() {
        context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], context, Duration.ZERO));
    }

    /** LiveKit says that they came into the room's video. */
    private void joins(User person) throws Exception {
        String body = """
                {"event":"participant_joined","room":{"name":"test-%s"},"participant":{"identity":"%s","sid":"PA_1"}}"""
                .formatted(sofa, person.getCode());
        MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).build()
                .perform(MockMvcRequestBuilders.post("/api/livekit/webhook")
                        .contentType(MediaType.parseMediaType("application/webhook+json"))
                        .header("Authorization", WebhookSigner.sign(body, "APItest", "0123456789abcdef".repeat(3), Instant.now())) // gitleaks:allow (fake test value)
                        .content(body))
                .andExpect(status().isOk());
    }

    private long closed() {
        return ASKED.stream().filter(one -> one.method().equals("DeleteRoom"))
                .filter(one -> one.body().path("room").asString("").endsWith(sofa)).count();
    }

    /** Each time LiveKit was told what someone may send; none, when nothing. */
    private static List<List<String>> maySend(User person) {
        return asked("UpdateParticipant", person).stream().map(body -> body.get("permission").get("canPublishSources")
                .valueStream().map(JsonNode::asString).toList()).toList();
    }

    private List<?> passOf(User person) throws Exception {
        String answer = calls.post(person, "/" + sofa + "/video", null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return (List<?>) SignedJWT.parse(JsonPath.<String>read(answer, "$.token")).getJWTClaimsSet()
                .getJSONObjectClaim("video").get("canPublishSources");
    }

    private static List<JsonNode> asked(String method, User person) {
        return ASKED.stream().filter(one -> one.method().equals(method)).map(Asked::body)
                .filter(body -> person.getCode().equals(body.path("identity").asString(""))).toList();
    }
}
