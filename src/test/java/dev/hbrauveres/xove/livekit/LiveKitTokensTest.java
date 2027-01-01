package dev.hbrauveres.xove.livekit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LiveKitTokensTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-09-26T20:00:00Z");

    private final LiveKitProperties properties = new LiveKitProperties(
            "wss://rtc.example.com", "APItest", SECRET, "xove", Duration.ofHours(1), null);
    private final LiveKitTokens tokens = new LiveKitTokens(properties, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void theTokenIsSignedWithTheSecret() throws Exception {
        SignedJWT jwt = SignedJWT.parse(tokens.create("K7Q4M2XP", "Ana"));

        assertThat(jwt.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.HS256);
        assertThat(jwt.verify(new MACVerifier(SECRET.getBytes(StandardCharsets.UTF_8)))).isTrue();
    }

    @Test
    void aTokenSignedWithAnotherSecretDoesNotVerify() throws Exception {
        SignedJWT jwt = SignedJWT.parse(tokens.create("K7Q4M2XP", "Ana"));
        byte[] otherSecret = "ffffffffffffffffffffffffffffffffffffffffffffffff".getBytes(StandardCharsets.UTF_8);

        assertThat(jwt.verify(new MACVerifier(otherSecret))).isFalse();
    }

    @Test
    void itSaysWhoYouAreAndWhoIssuedIt() throws Exception {
        JWTClaimsSet claims = SignedJWT.parse(tokens.create("K7Q4M2XP", "Ana")).getJWTClaimsSet();

        assertThat(claims.getIssuer()).isEqualTo("APItest");
        assertThat(claims.getSubject()).isEqualTo("K7Q4M2XP");
        assertThat(claims.getStringClaim("name")).isEqualTo("Ana");
    }

    @Test
    void itIsValidFromNowForTheConfiguredTime() throws Exception {
        JWTClaimsSet claims = SignedJWT.parse(tokens.create("K7Q4M2XP", "Ana")).getJWTClaimsSet();

        assertThat(claims.getNotBeforeTime().toInstant()).isEqualTo(NOW);
        assertThat(claims.getExpirationTime().toInstant()).isEqualTo(NOW.plus(Duration.ofHours(1)));
    }

    @Test
    void itOnlyAllowsJoiningOurRoomAndSharingAScreenACameraAndAVoice() throws Exception {
        Map<String, Object> video = SignedJWT.parse(tokens.create("K7Q4M2XP", "Ana")).getJWTClaimsSet().getJSONObjectClaim("video");

        assertThat(video)
                .containsEntry("room", "xove")
                .containsEntry("roomJoin", true)
                .containsEntry("canSubscribe", true)
                .containsEntry("canPublish", true)
                .containsEntry("canPublishData", false)
                .containsEntry("canUpdateOwnMetadata", false);
        // Spec 0060: a camera too; spec 0122: and a microphone, sent only with a screen or a camera (ADR-0069).
        assertThat(video.get("canPublishSources")).asList()
                .containsExactly("screen_share", "screen_share_audio", "camera", "microphone");
    }

    @Test
    void whoMayNotSpeakIsLetSendAllButAMicrophone() throws Exception {
        String pass = tokens.create("K7Q4M2XP", "Ana", "xove-S0FA0001", Duration.ofMinutes(2), MaySend.NO_MICROPHONE);

        assertThat(SignedJWT.parse(pass).getJWTClaimsSet().getJSONObjectClaim("video").get("canPublishSources")).asList()
                .containsExactly("screen_share", "screen_share_audio", "camera");
    }

    /** An empty list alone would be every source, to LiveKit. */
    @Test
    void whoIsTimedOutStillJoinsAndSendsNothing() throws Exception {
        String pass = tokens.create("K7Q4M2XP", "Ana", "xove-S0FA0001", Duration.ofMinutes(2), MaySend.NOTHING);

        assertThat(SignedJWT.parse(pass).getJWTClaimsSet().getJSONObjectClaim("video"))
                .containsEntry("canPublish", false).containsEntry("canPublishSources", List.of())
                .containsEntry("canSubscribe", true).containsEntry("roomJoin", true);
    }

    /** LiveKit replaces all of someone's rights with these: what they leave out would be lost, or gained. */
    @Test
    void theRightsOfSomeoneConnectedAreThoseOfTheirPass() {
        assertThat(LiveKitTokens.permission(MaySend.EVERYTHING)).isEqualTo(Map.of("canSubscribe", true, "canPublish", true,
                "canPublishSources", List.of("SCREEN_SHARE", "SCREEN_SHARE_AUDIO", "CAMERA", "MICROPHONE"),
                "canPublishData", false, "canUpdateMetadata", false));
        assertThat(LiveKitTokens.permission(MaySend.NO_MICROPHONE)).containsEntry("canPublishSources",
                List.of("SCREEN_SHARE", "SCREEN_SHARE_AUDIO", "CAMERA"));
    }

    @Test
    void aShortOrMissingSecretMeansNotConfigured() {
        var weak = new LiveKitTokens(
                new LiveKitProperties("wss://rtc.example.com", "APItest", "too-short", null, null, null), Clock.systemUTC());
        var missing = new LiveKitTokens(new LiveKitProperties(null, null, null, null, null, null), Clock.systemUTC());

        assertThat(weak.isConfigured()).isFalse();
        assertThat(missing.isConfigured()).isFalse();
        assertThatThrownBy(() -> weak.create("K7Q4M2XP", "Ana")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void roomAndLifetimeHaveDefaults() {
        var defaults = new LiveKitProperties("wss://rtc.example.com", "APItest", SECRET, null, null, null);

        assertThat(defaults.room()).isEqualTo("xove");
        assertThat(defaults.tokenTtl()).isEqualTo(Duration.ofHours(1));
    }
}
