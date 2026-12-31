package dev.hbrauveres.xove.livekit;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Builds LiveKit access tokens: a JWT signed with the API secret that says
 * who you are and what you may do in which room. LiveKit checks the signature
 * and refuses anything it didn't expect.
 *
 * Format: https://docs.livekit.io/home/get-started/authentication/
 */
public class LiveKitTokens {

    /**
     * Screen, the screen's own sound (a tab or system audio), the camera (spec 0060), and the
     * microphone (spec 0122): the web app sends it only alongside a screen or a camera, by the
     * sharer's choice (ADR-0069).
     */
    static final List<String> PUBLISH_SOURCES = List.of("screen_share", "screen_share_audio", "camera", "microphone");

    private static final String MICROPHONE = "microphone";

    private final LiveKitProperties properties;
    private final Clock clock;

    public LiveKitTokens(LiveKitProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public boolean isConfigured() {
        return properties.isConfigured();
    }

    /**
     * @param identity unique and stable per person, e.g. "user-42"
     * @param name     what other people see
     */
    public String create(String identity, String name) {
        return create(identity, name, properties.room(), properties.tokenTtl(), true);
    }

    /** The same, for another room, and to connect within {@code ttl}; a microphone only if they {@code maySpeak}. */
    public String create(String identity, String name, String room, Duration ttl, boolean maySpeak) {

        Map<String, Object> video = Map.of(
                "room", room,
                "roomJoin", true,
                "canSubscribe", true,
                "canPublish", true,
                "canPublishSources", sources(maySpeak),
                "canPublishData", false,
                "canUpdateOwnMetadata", false);

        return signed(identity, ttl, video, name);
    }

    /**
     * What {@link #create} lets someone do, as LiveKit's API takes it for someone already connected. It
     * replaces everything they had, so it says all of it.
     */
    static Map<String, Object> permission(boolean maySpeak) {
        return Map.of(
                "canSubscribe", true,
                "canPublish", true,
                "canPublishSources", sources(maySpeak).stream().map(source -> source.toUpperCase(Locale.ROOT)).toList(),
                "canPublishData", false,
                "canUpdateMetadata", false);
    }

    private static List<String> sources(boolean maySpeak) {
        return PUBLISH_SOURCES.stream().filter(source -> maySpeak || !source.equals(MICROPHONE)).toList();
    }

    /** For the API's own calls about one room: who is in it and what they may send, or closing it. */
    String forServer(String room) {
        return signed("xove-api", Duration.ofMinutes(1),
                Map.of("room", room, "roomAdmin", true, "roomCreate", true), null);
    }

    private String signed(String subject, Duration ttl, Map<String, Object> video, String name) {
        if (!isConfigured()) {
            throw new IllegalStateException("LiveKit is not configured");
        }
        Instant now = clock.instant();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(properties.apiKey())
                .subject(subject)
                .notBeforeTime(Date.from(now))
                .expirationTime(Date.from(now.plus(ttl)))
                .claim("name", name)
                .claim("video", video)
                .build();

        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(properties.apiSecret().getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign the LiveKit token", e);
        }
    }
}
