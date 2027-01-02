package dev.hbrauveres.xove.livekit;

import static dev.hbrauveres.xove.livekit.MaySend.EVERYTHING;
import static dev.hbrauveres.xove.livekit.MaySend.NOTHING;
import static dev.hbrauveres.xove.livekit.MaySend.NO_MICROPHONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import dev.hbrauveres.xove.stream.StreamKind;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the API asks of LiveKit, against a small server that answers as told (workspace spec 0448). */
class VideoRoomsTest {

    static final String ROOM = "S0FA0001";
    static final String ANA = "ANA00001";

    record Call(String path, String body, String authorization) {
    }

    final List<Call> calls = new CopyOnWriteArrayList<>();
    volatile int answer = 200;
    /** Closed, the server doesn't answer. */
    volatile CountDownLatch hold = new CountDownLatch(0);
    /** What GetParticipant answers. */
    volatile String participant = "{}";
    HttpServer server;
    VideoRooms video;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int now = answer;
            answer = 200;
            waitFor(hold);
            calls.add(new Call(exchange.getRequestURI().getPath(), body, exchange.getRequestHeaders().getFirst("Authorization")));
            if (now == 200 && exchange.getRequestURI().getPath().endsWith("GetParticipant")) {
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(participant.getBytes(StandardCharsets.UTF_8));
            } else {
                exchange.sendResponseHeaders(now, -1);
            }
            exchange.close();
        });
        server.start();
        // The web's address, never called here: the API has its own way.
        LiveKitProperties properties = new LiveKitProperties("wss://rtc.example.com", "APItest",
                "0123456789abcdef".repeat(3), "test", null, "http://localhost:" + server.getAddress().getPort()); // gitleaks:allow (fake test value)
        video = new VideoRooms(properties, new LiveKitTokens(properties, Clock.systemUTC()), JsonMapper.shared(),
                Duration.ofMillis(100), List.of(Duration.ofMillis(10), Duration.ofMillis(10)), Duration.ofMillis(50));
    }

    @AfterEach
    void tearDown() {
        hold.countDown();
        video.stop();
        server.stop(0);
    }

    @Test
    void takesSomeoneOutOfTheRoomsOwnVideoSignedForItOnly() throws Exception {
        video.takeOut(ROOM, ANA, () -> false);

        await().until(() -> calls.size() == 1);
        Call call = calls.getFirst();
        assertThat(call.path()).isEqualTo("/twirp/livekit.RoomService/RemoveParticipant");
        assertThat(JsonMapper.shared().readTree(call.body()))
                .isEqualTo(JsonMapper.shared().readTree("{\"room\":\"test-S0FA0001\",\"identity\":\"ANA00001\"}"));
        var claims = SignedJWT.parse(call.authorization().substring("Bearer ".length())).getJWTClaimsSet();
        assertThat(claims.getJSONObjectClaim("video")).containsEntry("room", "test-S0FA0001").containsEntry("roomAdmin", true);
        assertThat(Duration.between(claims.getNotBeforeTime().toInstant(), claims.getExpirationTime().toInstant()))
                .isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void whoIsBackByThenStays() {
        video.takeOut(ROOM, ANA, () -> true);
        video.close(ROOM);

        await().until(() -> !calls.isEmpty());
        assertThat(calls).extracting(Call::path).containsExactly("/twirp/livekit.RoomService/DeleteRoom");
    }

    @Test
    void whoComesInAMomentBeforeTheirSeatStays() {
        AtomicBoolean seated = new AtomicBoolean();
        AtomicBoolean asked = new AtomicBoolean();
        video.takeOutSoon(ROOM, ANA, () -> {
            asked.set(true);
            return seated.get();
        });
        seated.set(true);

        await().untilTrue(asked);
        assertThat(calls).isEmpty();
    }

    @Test
    void aFailureIsTriedAgainAndSomeoneWhoWasntThereIsnt() {
        answer = 500;
        video.takeOut(ROOM, ANA, () -> false);
        await().until(() -> calls.size() == 2);

        answer = 404;
        video.takeOut(ROOM, ANA, () -> false);
        video.close(ROOM);
        await().until(() -> calls.size() == 4);
        assertThat(calls.getLast().path()).endsWith("DeleteRoom");
    }

    @Test
    void saysWhatSomeoneMaySend() {
        video.permitNow(ROOM, ANA, () -> EVERYTHING);
        video.permitNow(ROOM, ANA, () -> NO_MICROPHONE);
        video.permitNow(ROOM, ANA, () -> NOTHING);

        assertThat(calls).extracting(Call::path).containsOnly("/twirp/livekit.RoomService/UpdateParticipant");
        assertThat(calls).extracting(call -> JsonMapper.shared().readTree(call.body())).containsExactly(
                JsonMapper.shared().readTree("""
                        {"room":"test-S0FA0001","identity":"ANA00001","permission":{"canSubscribe":true,
                         "canPublish":true,"canPublishData":false,"canUpdateMetadata":false,
                         "canPublishSources":["SCREEN_SHARE","SCREEN_SHARE_AUDIO","CAMERA","MICROPHONE"]}}"""),
                JsonMapper.shared().readTree("""
                        {"room":"test-S0FA0001","identity":"ANA00001","permission":{"canSubscribe":true,
                         "canPublish":true,"canPublishData":false,"canUpdateMetadata":false,
                         "canPublishSources":["SCREEN_SHARE","SCREEN_SHARE_AUDIO","CAMERA"]}}"""),
                JsonMapper.shared().readTree("""
                        {"room":"test-S0FA0001","identity":"ANA00001","permission":{"canSubscribe":true,
                         "canPublish":false,"canPublishData":false,"canUpdateMetadata":false,
                         "canPublishSources":[]}}"""));
    }

    /** Whatever the order of the changes, what LiveKit hears last is how things are; and not once for each. */
    @Test
    void manyChangesWhileLiveKitIsBusyAreToldOnceAsTheyAreInTheEnd() {
        AtomicReference<MaySend> may = new AtomicReference<>(EVERYTHING);
        hold = new CountDownLatch(1);
        video.close(ROOM);
        for (int i = 0; i < 20; i++) {
            may.set(i % 2 == 0 ? EVERYTHING : NO_MICROPHONE);
            video.permit(ROOM, ANA, may::get);
        }
        hold.countDown();
        video.close(ROOM);

        await().until(() -> calls.size() == 3);
        assertThat(calls.get(1).path()).endsWith("UpdateParticipant");
        assertThat(calls.get(1).body()).doesNotContain("MICROPHONE");
    }

    @Test
    void aFailureSaysAgainHowThingsAreByThen() {
        AtomicReference<MaySend> may = new AtomicReference<>(EVERYTHING);
        answer = 500;
        video.permit(ROOM, ANA, () -> may.getAndSet(NO_MICROPHONE));

        await().until(() -> calls.size() == 2);
        assertThat(calls.getFirst().body()).contains("MICROPHONE");
        assertThat(calls.getLast().body()).doesNotContain("MICROPHONE");
    }

    @Test
    void whenItCantBeKnownWhoMaySpeakItIsAskedAgain() {
        AtomicBoolean asked = new AtomicBoolean();
        video.permit(ROOM, ANA, () -> {
            if (!asked.getAndSet(true)) {
                throw new IllegalStateException("the database is away");
            }
            return NO_MICROPHONE;
        });

        await().until(() -> calls.size() == 1);
        assertThat(calls.getFirst().body()).doesNotContain("MICROPHONE");
    }

    @Test
    void aLiveKitThatDoesntAnswerIsWaitedForOnlySoLong() {
        hold = new CountDownLatch(1);

        video.permitNow(ROOM, ANA, () -> EVERYTHING);

        assertThat(calls).as("came back before LiveKit answered").isEmpty();
        hold.countDown();
        await().until(() -> !calls.isEmpty());
    }

    /** LiveKit ends what someone may no longer send; then they may again, and nothing starts by itself. */
    @Test
    void cutsOnlyTheseStreamsAndThenGivesBackTheRightToSend() {
        video.cut(ROOM, ANA, List.of(StreamKind.SCREEN), () -> EVERYTHING);

        await().until(() -> calls.size() == 2);
        assertThat(sourcesOf(calls.getFirst())).containsExactly("CAMERA", "MICROPHONE");
        assertThat(sourcesOf(calls.getLast())).containsExactly("SCREEN_SHARE", "SCREEN_SHARE_AUDIO", "CAMERA", "MICROPHONE");
    }

    @Test
    void someoneCutWhileAnotherChangeWaitsIsntLeftWithoutTheRight() {
        hold = new CountDownLatch(1);
        video.close(ROOM);
        video.permit(ROOM, ANA, () -> EVERYTHING);
        video.cut(ROOM, ANA, List.of(StreamKind.CAMERA), () -> EVERYTHING);
        hold.countDown();

        await().until(() -> calls.size() == 4);
        assertThat(sourcesOf(calls.get(2))).doesNotContain("CAMERA");
        assertThat(sourcesOf(calls.get(3))).contains("CAMERA");
    }

    @Test
    void whoMaySendNothingElseIsToldSoWhenCut() {
        video.cut(ROOM, ANA, List.of(StreamKind.SCREEN, StreamKind.CAMERA), () -> NO_MICROPHONE);

        await().until(() -> calls.size() == 2);
        // LiveKit takes an empty list for everything.
        assertThat(JsonMapper.shared().readTree(calls.getFirst().body()).get("permission").get("canPublish").asBoolean()).isFalse();
    }

    @Test
    void turnsOffOnlyAMicrophoneThatIsOnAndNeverTurnsAnythingOn() {
        participant = """
                {"tracks":[{"sid":"TR_1","source":"SCREEN_SHARE_AUDIO","muted":false},{"sid":"TR_2","source":"MICROPHONE","muted":true},
                 {"sid":"TR_3","source":"MICROPHONE","muted":false}]}""";
        AtomicInteger told = new AtomicInteger();

        video.muteMicrophone(ROOM, ANA, told::incrementAndGet);

        await().until(() -> told.get() == 1);
        assertThat(calls).extracting(Call::path).containsExactly("/twirp/livekit.RoomService/GetParticipant",
                "/twirp/livekit.RoomService/MutePublishedTrack");
        assertThat(JsonMapper.shared().readTree(calls.getLast().body())).isEqualTo(JsonMapper.shared().readTree("""
                {"room":"test-S0FA0001","identity":"ANA00001","track_sid":"TR_3","muted":true}"""));
    }

    @Test
    void turnsOffTheSoundOfAScreenAndNothingElse() {
        participant = """
                {"tracks":[{"sid":"TR_1","source":"SCREEN_SHARE_AUDIO"},{"sid":"TR_2","source":"MICROPHONE"},
                 {"sid":"TR_3","source":"SCREEN_SHARE"}]}""";
        AtomicInteger told = new AtomicInteger();

        video.muteScreen(ROOM, ANA, told::incrementAndGet);

        await().until(() -> told.get() == 1);
        assertThat(calls).hasSize(2);
        assertThat(calls.getLast().body()).contains("TR_1");
    }

    @Test
    void whoHasNothingOnIsAskedForNothingAndHearsNothing() {
        participant = "{\"tracks\":[{\"sid\":\"TR_2\",\"source\":\"MICROPHONE\",\"muted\":true}]}";
        AtomicInteger told = new AtomicInteger();

        video.muteMicrophone(ROOM, ANA, told::incrementAndGet);
        answer = 200;
        video.close(ROOM);
        await().until(() -> calls.size() == 2);
        // Not in the video at all.
        answer = 404;
        video.muteMicrophone(ROOM, ANA, told::incrementAndGet);
        video.close(ROOM);

        await().until(() -> calls.size() == 4);
        assertThat(calls).extracting(Call::path).noneMatch(path -> path.endsWith("MutePublishedTrack"));
        assertThat(told).hasValue(0);
    }

    @Test
    void aMicrophoneLiveKitDidntTurnOffIsTriedAgain() {
        participant = "{\"tracks\":[{\"sid\":\"TR_3\",\"source\":\"MICROPHONE\"}]}";
        answer = 500;
        AtomicInteger told = new AtomicInteger();

        video.muteMicrophone(ROOM, ANA, told::incrementAndGet);

        await().until(() -> told.get() == 1);
        assertThat(calls).hasSize(3);
    }

    private static List<String> sourcesOf(Call call) {
        return JsonMapper.shared().readTree(call.body()).get("permission").get("canPublishSources").valueStream()
                .map(JsonNode::asString).toList();
    }

    @Test
    void withNoVideoSetUpNothingIsAsked() {
        AtomicBoolean asked = new AtomicBoolean();
        LiveKitProperties none = new LiveKitProperties(null, null, null, null, null, null);
        VideoRooms off = new VideoRooms(none, new LiveKitTokens(none, Clock.systemUTC()), JsonMapper.shared());

        off.takeOut(ROOM, ANA, () -> asked.getAndSet(true));
        off.permitNow(ROOM, ANA, () -> asked.getAndSet(true) ? EVERYTHING : NOTHING);
        off.stop();

        assertThat(asked).isFalse();
    }

    @Test
    void aRoomsNameHoldsItsCodeAndTodaysRoomIsNoneOfThem() {
        assertThat(video.codeOf(video.nameOf(ROOM))).contains(ROOM);
        assertThat(video.codeOf("test")).isEmpty();
        assertThat(video.codeOf("other-S0FA0001")).isEmpty();
        assertThat(video.codeOf("test-stage")).isEmpty();
        assertThat(video.codeOf(null)).isEmpty();
    }

    @Test
    void withoutItsOwnAddressTheApiUsesTheWebsOne() {
        assertThat(new LiveKitProperties("wss://rtc.example.com", null, null, null, null, "").apiUrl()).isEqualTo("https://rtc.example.com");
        assertThat(new LiveKitProperties("ws://localhost:7880", null, null, null, null, null).apiUrl()).isEqualTo("http://localhost:7880");
    }

    private static void waitFor(CountDownLatch latch) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
