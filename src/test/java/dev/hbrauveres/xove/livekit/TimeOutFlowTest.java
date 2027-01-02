package dev.hbrauveres.xove.livekit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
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
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A time-out, a ban and being disconnected, as LiveKit and the person's open app hear them, with a small server
 * in LiveKit's place. Nothing is rolled back: both are told from other threads, which see only what's saved.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "xove.livekit.url=ws://localhost:1",
        "xove.livekit.api-key=APItest",
        "xove.livekit.api-secret=0123456789abcdef0123456789abcdef0123456789abcdef", // gitleaks:allow (fake test value)
        "xove.livekit.room=test"
})
class TimeOutFlowTest {

    static final Instant NOW = Instant.parse("2027-01-02T20:00:00Z");
    static final Duration SOON = Duration.ofSeconds(20);
    static final String SCREEN = "{\"kind\":\"screen\",\"participantSid\":\"PA_1\",\"trackSid\":\"TR_1\"}";
    static final String WHY = "a reason of its own";
    static final List<String> ALL = List.of("SCREEN_SHARE", "SCREEN_SHARE_AUDIO", "CAMERA", "MICROPHONE");
    static final List<JsonNode> TOLD = new CopyOnWriteArrayList<>();
    static final List<JsonNode> TAKEN_OUT = new CopyOnWriteArrayList<>();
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
    @Autowired EventHub hub;
    @Autowired LiveRooms live;
    @Autowired MutableClock clock;
    @Autowired ConfigurableApplicationContext context;
    @Autowired KafkaListenerEndpointRegistry listeners;
    @MockitoSpyBean EventPublisher events;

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
            Map.of("UpdateParticipant", TOLD, "RemoveParticipant", TAKEN_OUT).forEach((method, asked) ->
                    server.createContext("/twirp/livekit.RoomService/" + method, exchange -> {
                        asked.add(JsonMapper.shared().readTree(exchange.getRequestBody().readAllBytes()));
                        exchange.sendResponseHeaders(200, -1);
                        exchange.close();
                    }));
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
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
        bias = new Heard();
        hub.open(bia.getCode(), Program.APP, bias);
        calls.post(bia, "/" + sofa + "/enter", null).andExpect(status().isOk());
    }

    @AfterEach
    void closeEveryStream() {
        hub.stop();
        hub.start();
    }

    @Test
    void timedOutTheyStayAndSendNothingUntilItsTimeAlsoAcrossARestart() throws Exception {
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());
        String written = "/" + sofa + "/messages/" + write(bia);

        timeOut(NOW.plusSeconds(3600)).andExpect(status().isNoContent());

        await().atMost(SOON).until(() -> !told().isEmpty() && told().getLast().equals(List.of()));
        assertThat(passOf(bia)).isEmpty();
        assertThat(live.isInside(sofa, bia.getCode())).isTrue();
        assertThat(live.find(sofa).orElseThrow().streams().all()).isEmpty();
        bias.waitFor("time-out.updated {\"room\":\"" + sofa + "\",\"until\":\"2027-01-02T21:00:00Z\",\"reason\":\"" + WHY + "\"}");
        for (ResultActions sent : new ResultActions[] {
                calls.post(bia, "/" + sofa + "/messages", "{\"text\":\"oi\"}"),
                calls.put(bia, written + "/reactions", "{\"emoji\":\"👍\",\"on\":true}"),
                calls.put(bia, "/" + sofa + "/typing", "{\"on\":true}"),
                calls.post(bia, "/" + sofa + "/streams", SCREEN)}) {
            sent.andExpect(status().isForbidden()).andExpect(jsonPath("$.until").value("2027-01-02T21:00:00Z"))
                    .andExpect(jsonPath("$.reason").value(WHY));
        }
        calls.delete(bia, written).andExpect(status().isNoContent());

        calls.post(bia, "/" + sofa + "/exit", null).andExpect(status().isNoContent());
        calls.post(bia, "/" + sofa + "/enter", null).andExpect(status().isOk());
        assertThat(passOf(bia)).as("going out and in again").isEmpty();

        // As when the API starts: nobody asks for anything, and it's found in the database.
        int before = told().size();
        clock.advance(Duration.ofHours(1));
        context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], context, Duration.ZERO));

        await().atMost(SOON).until(() -> told().size() > before && told().getLast().equals(ALL));
        bias.waitFor("time-out.updated {\"room\":\"" + sofa + "\",\"until\":null,\"reason\":null}");
        // In this hour nobody joined the video, so the seat wasn't kept.
        calls.post(bia, "/" + sofa + "/enter", null).andExpect(status().isOk());
        calls.post(bia, "/" + sofa + "/messages", "{\"text\":\"oi\"}").andExpect(status().isOk());
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());
    }

    @Test
    void endedEarlyTheyGetBackWhatTheRoomsVoiceSaysAndHearIt() throws Exception {
        calls.put(ana, "/" + sofa, "{\"voice\":\"nobody\"}").andExpect(status().isOk());
        timeOut(NOW.plusSeconds(3600));
        await().atMost(SOON).until(() -> !told().isEmpty() && told().getLast().equals(List.of()));

        calls.delete(ana, "/" + sofa + "/members/" + bia.getCode() + "/time-out").andExpect(status().isNoContent());

        await().atMost(SOON).until(() -> told().getLast().equals(List.of("SCREEN_SHARE", "SCREEN_SHARE_AUDIO", "CAMERA")));
        bias.waitFor("time-out.updated {\"room\":\"" + sofa + "\",\"until\":null,\"reason\":null}");
    }

    /** Saved between the moment they were let share and the moment their stream is there. */
    @Test
    void aStreamThatCrossesATimeOutDoesntStay() throws Exception {
        List<Thread> others = new CopyOnWriteArrayList<>();
        Mockito.doAnswer(call -> {
            Object told = call.callRealMethod();
            if (call.getArgument(0) instanceof XoveEvent.InRoom(String room, XoveEvent event)
                    && room.equals(sofa) && event instanceof XoveEvent.StreamUpdated) {
                // The stream is on the list, and its request isn't answered yet.
                others.add(Thread.ofPlatform().start(() -> {
                    try {
                        calls.put(ana, "/" + sofa + "/members/" + bia.getCode() + "/time-out",
                                "{\"until\":\"" + NOW.plusSeconds(600) + "\"}");
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }));
                await().atMost(SOON).until(() -> JsonPath.<List<?>>read(
                        calls.get(ana, "/" + sofa + "/bans").andReturn().getResponse().getContentAsString(), "$.timeOuts").size() == 1);
            }
            return told;
        }).when(events).publishNow(Mockito.any());

        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isForbidden());

        assertThat(others).hasSize(1);
        others.getFirst().join(SOON);
        assertThat(live.find(sofa).orElseThrow().streams().all()).isEmpty();
    }

    @Test
    void whoIsDisconnectedHearsItAndIsOutOfTheVideoAndMayComeBack() throws Exception {
        calls.post(ana, "/" + sofa + "/members/" + bia.getCode() + "/disconnect", null).andExpect(status().isNoContent());

        await().atMost(SOON).until(() -> bias.lines.stream().anyMatch(line -> line.startsWith("seat.updated")
                && line.contains("\"status\":\"out\"") && line.contains("\"disconnected\":true") && line.contains(sofa)));
        await().atMost(SOON).until(() -> TAKEN_OUT.stream().anyMatch(this::isBia));
        assertThat(live.isInside(sofa, bia.getCode())).isFalse();
        calls.post(bia, "/" + sofa + "/enter", null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("in"));
    }

    @Test
    void whoIsBannedIsOutHearsWhyAndTheReasonGoesNowhereElse(CapturedOutput log) throws Exception {
        timeOut(NOW.plusSeconds(3600));
        bias.waitFor("time-out.updated {\"room\":\"" + sofa + "\",\"until\":\"2027-01-02T21:00:00Z\",\"reason\":\"" + WHY + "\"}");
        calls.post(bia, "/" + sofa + "/messages", "{\"text\":\"oi\"}").andExpect(status().isForbidden());

        calls.put(ana, "/" + sofa + "/bans/" + bia.getCode(), "{\"reason\":\"" + WHY + "\",\"messages\":true}")
                .andExpect(status().isNoContent());

        bias.waitFor("room.gone {\"code\":\"" + sofa + "\",\"banned\":{\"reason\":\"" + WHY + "\"}}");
        await().atMost(SOON).until(() -> TAKEN_OUT.stream().anyMatch(this::isBia));
        assertThat(live.whereIs(bia.getCode())).isEmpty();
        assertThat(Mockito.mockingDetails(events).getInvocations()).as("what goes through Kafka")
                .noneMatch(told -> told.toString().contains(WHY));
        assertThat(log.getAll()).doesNotContain(WHY);
    }

    @Test
    void aBanMayDeleteWhatTheyWroteAlsoByAModeratorWhoIsntThere() throws Exception {
        calls.post(ana, "/" + sofa + "/enter", null).andExpect(status().isOk());
        Heard anas = new Heard();
        hub.open(ana.getCode(), Program.APP, anas);
        String first = write(bia);
        String second = write(bia);
        String mine = write(ana);
        User caio = people.in(sofa, "Caio", Role.MODERATOR, 0);

        calls.put(caio, "/" + sofa + "/bans/" + bia.getCode(), "{\"messages\":true}").andExpect(status().isNoContent());

        for (String message : List.of(first, second)) {
            anas.waitFor("message.deleted {\"room\":\"" + sofa + "\",\"message\":\"" + message + "\"}");
        }
        calls.put(ana, "/" + sofa + "/messages/" + mine + "/reactions", "{\"emoji\":\"👍\",\"on\":true}")
                .andExpect(status().isNoContent());
    }

    private String write(User who) throws Exception {
        return JsonPath.read(calls.post(who, "/" + sofa + "/messages", "{\"text\":\"oi\"}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.message");
    }

    private ResultActions timeOut(Instant until) throws Exception {
        return calls.put(ana, "/" + sofa + "/members/" + bia.getCode() + "/time-out",
                "{\"until\":\"" + until + "\",\"reason\":\"" + WHY + "\"}");
    }

    private boolean isBia(JsonNode body) {
        return body.get("identity").asString().equals(bia.getCode());
    }

    /** Each time LiveKit was told what Bia may send: the sources; none, when she may send nothing. */
    private List<List<String>> told() {
        return TOLD.stream().filter(this::isBia).map(body -> body.get("permission")).map(may -> {
            List<String> sources = may.get("canPublishSources").valueStream().map(JsonNode::asString).toList();
            assertThat(may.get("canPublish").asBoolean()).isEqualTo(!sources.isEmpty());
            return sources;
        }).toList();
    }

    private List<?> passOf(User person) throws Exception {
        String answer = calls.post(person, "/" + sofa + "/video", null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return (List<?>) SignedJWT.parse(JsonPath.<String>read(answer, "$.token")).getJWTClaimsSet()
                .getJSONObjectClaim("video").get("canPublishSources");
    }
}
