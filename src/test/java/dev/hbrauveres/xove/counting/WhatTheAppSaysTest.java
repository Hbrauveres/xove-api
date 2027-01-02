package dev.hbrauveres.xove.counting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpServer;
import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What only the app knows, as it's said and as it's kept (workspace #476): above all, that nobody says they talked
 * for longer than they could. With a small server in LiveKit's place. Nothing is rolled back: LiveKit is told from
 * another thread, which sees only what's saved. Each test has people and a room of its own.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = {
        "xove.livekit.url=ws://localhost:1",
        "xove.livekit.api-key=APItest",
        "xove.livekit.api-secret=0123456789abcdef0123456789abcdef0123456789abcdef", // gitleaks:allow (fake test value)
        "xove.livekit.room=test"
})
class WhatTheAppSaysTest {

    static final Instant NOW = Instant.parse("2027-01-02T20:00:00Z");
    static final Duration SOON = Duration.ofSeconds(20);
    static final List<JsonNode> TOLD = new CopyOnWriteArrayList<>();
    static final HttpServer LIVEKIT = liveKit();

    @TestConfiguration(proxyBeanMethods = false)
    static class TimeInTheTestsHands {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }

    @Autowired MutableClock clock;
    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired LiveRooms live;
    @Autowired Counts counts;
    @Autowired JdbcClient client;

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
            server.createContext("/twirp/livekit.RoomService/UpdateParticipant", exchange -> {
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
        clock.set(NOW);
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
        for (User person : List.of(ana, bia)) {
            live.connected(person.getCode());
            enter(person);
        }
    }

    @Test
    void talkingCountsUpToTheTimeThereWasForIt() throws Exception {
        talked(bia, 60).andExpect(status().isNoContent());
        assertThat(counted(bia, "TALKED")).as("just came in").isZero();

        clock.advance(Duration.ofSeconds(50));
        talked(bia, 41).andExpect(status().isNoContent());
        talked(bia, 41).andExpect(status().isNoContent());
        assertThat(counted(bia, "TALKED")).as("and the second is the same one again").isEqualTo(41_000);

        clock.advance(Duration.ofMinutes(10));
        talked(bia, 100_000).andExpect(status().isNoContent());
        assertThat(counted(bia, "TALKED")).isEqualTo(161_000);
        assertThat(counted(ana, "TALKED")).isZero();
    }

    @Test
    void saidByManyAtOnceTheTimeCountsOnce() throws Exception {
        clock.advance(Duration.ofMinutes(1));
        CountDownLatch together = new CountDownLatch(1);
        List<Integer> answers = new CopyOnWriteArrayList<>();
        List<Thread> apps = java.util.stream.IntStream.range(0, 8).mapToObj(i -> Thread.ofPlatform().start(() -> {
            try {
                together.await();
                answers.add(talked(bia, 60).andReturn().getResponse().getStatus());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        })).toList();
        together.countDown();
        for (Thread app : apps) {
            app.join(SOON);
        }

        assertThat(answers).hasSize(8).containsOnly(204);
        assertThat(counted(bia, "TALKED")).isEqualTo(60_000);
    }

    @Test
    void goingOutAndInAgainGivesNoTimeBack() throws Exception {
        clock.advance(Duration.ofMinutes(1));
        calls.post(bia, "/" + sofa + "/exit", null).andExpect(status().isNoContent());
        talked(bia, 60).andExpect(status().isConflict());
        clock.advance(Duration.ofMinutes(1));
        enter(bia);
        clock.advance(Duration.ofSeconds(5));
        talked(bia, 60).andExpect(status().isNoContent());

        assertThat(counted(bia, "TALKED")).isEqualTo(5_000);
    }

    /** Also when it ended between two times they said it, and nobody asked meanwhile. */
    @Test
    void timedOutNothingCountsNorTheTimeItLasted() throws Exception {
        clock.advance(Duration.ofSeconds(30));
        String timeOut = "/" + sofa + "/members/" + bia.getCode() + "/time-out";
        calls.put(ana, timeOut, "{\"until\":\"" + clock.instant().plusSeconds(3600) + "\"}").andExpect(status().isNoContent());
        liveKitLets(bia, false);
        clock.advance(Duration.ofSeconds(60));
        talked(bia, 60).andExpect(status().isNoContent());
        assertThat(counted(bia, "TALKED")).isZero();

        clock.advance(Duration.ofSeconds(50));
        calls.delete(ana, timeOut).andExpect(status().isNoContent());
        liveKitLets(bia, true);
        clock.advance(Duration.ofSeconds(7));
        talked(bia, 60).andExpect(status().isNoContent());
        assertThat(counted(bia, "TALKED")).isEqualTo(7_000);
    }

    @Test
    void whereNobodySpeaksNothingCountsUntilTheyMay() throws Exception {
        voice("nobody");
        liveKitLets(bia, false);
        clock.advance(Duration.ofMinutes(1));
        talked(bia, 60).andExpect(status().isNoContent());
        clock.advance(Duration.ofMinutes(1));
        voice("everyone");
        liveKitLets(bia, true);
        clock.advance(Duration.ofSeconds(9));
        talked(bia, 60).andExpect(status().isNoContent());

        assertThat(counted(bia, "TALKED")).isEqualTo(9_000);
    }

    @Test
    void whereWhoSharesSpeaksOnlyTheTimeTheyShareCounts() throws Exception {
        voice("streams");
        liveKitLets(bia, false);
        clock.advance(Duration.ofMinutes(1));
        share(bia, "screen");
        clock.advance(Duration.ofSeconds(20));
        talked(bia, 60).andExpect(status().isNoContent());
        assertThat(counted(bia, "TALKED")).isEqualTo(20_000);

        calls.post(bia, "/" + sofa + "/streams/screen/stop", null).andExpect(status().isOk());
        clock.advance(Duration.ofSeconds(20));
        talked(bia, 60).andExpect(status().isNoContent());
        assertThat(counted(bia, "TALKED")).isEqualTo(20_000);
    }

    /** They may turn it on again at once, and only their app knows when: it's in the time there was, and no more. */
    @Test
    void mutedByAModeratorTheyGetNoMoreThanTheTimeThereWas() throws Exception {
        clock.advance(Duration.ofSeconds(30));
        calls.post(ana, "/" + sofa + "/members/" + bia.getCode() + "/microphone/off", null).andExpect(status().isNoContent());
        clock.advance(Duration.ofSeconds(10));
        talked(bia, 30).andExpect(status().isNoContent());
        talked(bia, 30).andExpect(status().isNoContent());

        assertThat(counted(bia, "TALKED")).isEqualTo(30_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"seconds\":-1}", "{\"seconds\":\"a lot\"}"})
    void withoutATimeItIsRefused(String body) throws Exception {
        calls.post(bia, "/" + sofa + "/talked", body).andExpect(status().isBadRequest());
    }

    @Test
    void whatPlaysBesideTheStageIsWatchedAndNobodyIsTold() throws Exception {
        share(ana, "screen");
        share(ana, "camera");
        calls.put(bia, "/" + sofa + "/watching", """
                {"sharerCode":"%s","kind":"screen","also":[{"sharerCode":"%1$s","kind":"camera"},{"sharerCode":"%s","kind":"screen"}],
                 "fullScreen":true,"over":true}""".formatted(ana.getCode(), bia.getCode())).andExpect(status().isNoContent());
        clock.advance(Duration.ofMinutes(1));

        assertThat(counted(bia, "WATCHED")).isEqualTo(60_000);
        assertThat(counted(bia, "FULL_SCREEN")).isEqualTo(60_000);
        assertThat(counted(bia, "SEVERAL_AT_ONCE")).as("two that are live, and not mine").isZero();
        assertThat(client.sql("select count(*) from person_achievements where user_id = :id and what = 'SIDE_BY_SIDE'")
                .param("id", bia.getId()).query(Integer.class).single()).isEqualTo(1);
        assertThat(JsonMapper.shared().writeValueAsString(live.whereIs(ana.getCode()).orElseThrow().view().watching()))
                .contains("screen").doesNotContain("camera", "also", "fullScreen", "over");

        calls.put(bia, "/" + sofa + "/watching", "{}").andExpect(status().isNoContent());
        clock.advance(Duration.ofMinutes(1));
        assertThat(counted(bia, "FULL_SCREEN")).as("nothing on the stage").isEqualTo(60_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[null]", "[{\"sharerCode\":\"nobody\",\"kind\":\"screen\"}]", "[{\"sharerCode\":\"ANA\",\"kind\":\"window\"}]", "TOO MANY"})
    void whatCantPlayBesideTheStageIsRefused(String also) throws Exception {
        String one = "{\"sharerCode\":\"" + ana.getCode() + "\",\"kind\":\"screen\"}";
        String said = also.equals("TOO MANY") ? "[" + String.join(",", java.util.Collections.nCopies(21, one)) + "]"
                : also.replace("ANA", ana.getCode());
        calls.put(bia, "/" + sofa + "/watching", one.replace("}", ",\"also\":" + said + "}")).andExpect(status().isBadRequest());
    }

    private void enter(User person) throws Exception {
        calls.post(person, "/" + sofa + "/enter", null).andExpect(status().isOk());
        live.find(sofa).orElseThrow().seats().joined(person.getCode(), "PA_" + person.getCode());
    }

    private ResultActions talked(User person, long seconds) throws Exception {
        return calls.post(person, "/" + sofa + "/talked", "{\"seconds\":" + seconds + "}");
    }

    private void voice(String voice) throws Exception {
        calls.put(ana, "/" + sofa, "{\"voice\":\"" + voice + "\"}").andExpect(status().isOk());
    }

    private void share(User person, String kind) throws Exception {
        calls.post(person, "/" + sofa + "/streams", "{\"kind\":\"" + kind + "\",\"participantSid\":\"PA_" + person.getCode()
                + "\",\"trackSid\":\"TR_" + kind + "\"}").andExpect(status().isOk());
    }

    /** LiveKit was last told that they may speak, or that they may not. */
    private void liveKitLets(User person, boolean speak) {
        await().atMost(SOON).until(() -> {
            List<JsonNode> theirs = TOLD.stream().filter(body -> body.get("identity").asString().equals(person.getCode())).toList();
            return !theirs.isEmpty() && speak == theirs.getLast().get("permission").get("canPublishSources").valueStream()
                    .anyMatch(source -> source.asString().equals("MICROPHONE"));
        });
    }

    /** So far, as it's written. */
    private long counted(User person, String what) {
        counts.write();
        return client.sql("select amount from person_counts where user_id = :id and what = :what").param("id", person.getId())
                .param("what", what).query(Long.class).optional().orElse(0L);
    }
}
