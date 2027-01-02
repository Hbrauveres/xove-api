package dev.hbrauveres.xove.livekit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import dev.hbrauveres.xove.user.User;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What LiveKit is told of who may speak, from the requests and webhooks that change it, with a small server in
 * its place. Nothing is rolled back: LiveKit is told from another thread, which sees only what's saved.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = {
        "xove.livekit.url=ws://localhost:1",
        "xove.livekit.api-key=APItest",
        "xove.livekit.api-secret=0123456789abcdef0123456789abcdef0123456789abcdef", // gitleaks:allow (fake test value)
        "xove.livekit.room=test"
})
class WhoSpeaksTest {

    static final String SCREEN = "{\"kind\":\"screen\",\"participantSid\":\"PA_1\",\"trackSid\":\"TR_1\"}";
    static final HttpServer LIVEKIT = liveKit();
    static final List<JsonNode> TOLD = new CopyOnWriteArrayList<>();
    /** Closed, LiveKit doesn't answer. */
    static volatile CountDownLatch hold = new CountDownLatch(0);

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired WebApplicationContext context;

    User ana;
    User bia;
    String sofa;

    @DynamicPropertySource
    static void whereLiveKitIs(DynamicPropertyRegistry settings) {
        settings.add("xove.livekit.api-url", () -> "http://localhost:" + LIVEKIT.getAddress().getPort());
    }

    static HttpServer liveKit() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/twirp/livekit.RoomService/UpdateParticipant", exchange -> {
                try {
                    hold.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                TOLD.add(JsonMapper.shared().readTree(exchange.getRequestBody().readAllBytes()));
                exchange.sendResponseHeaders(200, -1);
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
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
        calls.post(ana, "/" + sofa + "/enter", null);
        calls.post(bia, "/" + sofa + "/enter", null);
    }

    @AfterEach
    void liveKitAnswersAgain() {
        hold.countDown();
    }

    @Test
    void theOwnersChoiceCountsAtOnceForEveryoneInside() throws Exception {
        voice("nobody");
        await().until(() -> told(ana).equals(List.of(false)) && told(bia).equals(List.of(false)));
        assertThat(passOf(bia)).doesNotContain("microphone").contains("screen_share", "screen_share_audio", "camera");

        voice("everyone");
        await().until(() -> told(ana).equals(List.of(false, true)) && told(bia).equals(List.of(false, true)));
        assertThat(passOf(bia)).contains("microphone");
    }

    @Test
    void aModeratorsChoiceCountsAtOnceToo() throws Exception {
        User caio = people.in(sofa, "Caio", Role.MODERATOR, 0);

        calls.put(caio, "/" + sofa, "{\"voice\":\"nobody\"}").andExpect(status().isOk());

        await().until(() -> told(ana).equals(List.of(false)) && told(bia).equals(List.of(false)));
        assertThat(passOf(bia)).doesNotContain("microphone").contains("screen_share", "camera");
    }

    @Test
    void whoSharesMaySpeakBeforeTheirStreamIsAnsweredAndNoMoreOnceItEnds() throws Exception {
        voice("streams");
        await().until(() -> told(ana).equals(List.of(false)) && told(bia).equals(List.of(false)));
        assertThat(passOf(bia)).doesNotContain("microphone");

        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());
        assertThat(told(bia)).as("already there as the answer comes").containsExactly(false, true);
        assertThat(passOf(bia)).contains("microphone");

        webhook("track_unpublished", bia, ",\"track\":{\"sid\":\"TR_1\",\"source\":\"SCREEN_SHARE\"}");
        await().until(() -> told(bia).equals(List.of(false, true, false)));

        calls.post(bia, "/" + sofa + "/streams", SCREEN);
        calls.post(bia, "/" + sofa + "/streams/screen/stop", null);
        await().until(() -> told(bia).equals(List.of(false, true, false, true, false)));
        assertThat(told(ana)).as("nothing of hers changed").containsExactly(false);
    }

    @Test
    void whoComesBackWithAnOlderPassGetsNoMoreThanTheyMayNow() throws Exception {
        assertThat(passOf(bia)).contains("microphone");
        voice("nobody");
        await().until(() -> told(bia).equals(List.of(false)));

        webhook("participant_joined", bia, "");

        await().until(() -> told(bia).equals(List.of(false, false)));
    }

    @Test
    void theSameVoiceAgainOrAnotherNameTellsLiveKitNothing() throws Exception {
        calls.put(ana, "/" + sofa, "{\"name\":\"Sala\",\"voice\":\"everyone\"}").andExpect(status().isOk());
        voice("nobody");

        await().until(() -> !told(bia).isEmpty() && !told(ana).isEmpty());
        assertThat(told(bia)).containsExactly(false);
    }

    @Test
    void aLiveKitThatDoesntAnswerHoldsNoSaveAndHearsHowThingsAreLater() throws Exception {
        hold = new CountDownLatch(1);

        voice("nobody");
        // Its row and the room aren't held either: another change, someone going out and coming in.
        voice("streams");
        voice("nobody");
        calls.post(bia, "/" + sofa + "/exit", null).andExpect(status().isNoContent());
        calls.post(bia, "/" + sofa + "/enter", null).andExpect(status().isOk());
        assertThat(told(ana)).isEmpty();
        hold.countDown();

        await().until(() -> !told(ana).isEmpty() && !told(bia).isEmpty());
        assertThat(told(ana).getLast()).isFalse();
        assertThat(told(bia).getLast()).isFalse();
    }

    private void voice(String voice) throws Exception {
        calls.put(ana, "/" + sofa, "{\"voice\":\"" + voice + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.voice").value(voice));
    }

    /** Each time LiveKit was told what this person may send: whether with a microphone. */
    private List<Boolean> told(User person) {
        return TOLD.stream().filter(body -> body.get("identity").asString().equals(person.getCode()))
                .map(body -> body.get("permission").get("canPublishSources").toString().contains("MICROPHONE")).toList();
    }

    private List<String> passOf(User person) throws Exception {
        String answer = calls.post(person, "/" + sofa + "/video", null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var grants = SignedJWT.parse(JsonPath.<String>read(answer, "$.token")).getJWTClaimsSet().getJSONObjectClaim("video");
        return ((List<?>) grants.get("canPublishSources")).stream().map(String::valueOf).toList();
    }

    private void webhook(String event, User person, String more) throws Exception {
        String body = """
                {"event":"%s","room":{"name":"test-%s"},"participant":{"identity":"%s","sid":"PA_1"}%s}"""
                .formatted(event, sofa, person.getCode(), more);
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        mvc.perform(MockMvcRequestBuilders.post("/api/livekit/webhook")
                        .contentType(MediaType.parseMediaType("application/webhook+json"))
                        .header("Authorization", WebhookSigner.sign(body, "APItest", "0123456789abcdef".repeat(3), Instant.now())) // gitleaks:allow (fake test value)
                        .content(body))
                .andExpect(status().isOk());
    }
}
