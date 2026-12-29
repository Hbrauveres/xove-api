package dev.hbrauveres.xove.livekit;

import dev.hbrauveres.xove.user.Codes;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The video of the rooms people create (workspace spec 0448, ADR-0165): one LiveKit room each. Tells
 * LiveKit to take someone out, or to close a room. The calls run on a thread of their own, with a few
 * tries, so a slow LiveKit never holds a request or the room's events.
 */
@Component
public class VideoRooms {

    /** How long a pass can be used to connect: enough to open the video, and no more. */
    static final Duration PASS = Duration.ofMinutes(2);

    private static final Logger log = LoggerFactory.getLogger(VideoRooms.class);
    private static final Duration PATIENCE = Duration.ofSeconds(3);
    /** For an app that reaches the video before the API: it asks for its seat again right after. */
    private static final Duration ON_THE_WAY = Duration.ofSeconds(5);
    /** Before each new try. */
    private static final List<Duration> AGAIN = List.of(Duration.ofSeconds(1), Duration.ofSeconds(5));

    private final LiveKitProperties properties;
    private final LiveKitTokens tokens;
    private final JsonMapper json;
    private final Duration onTheWay;
    private final List<Duration> again;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(PATIENCE).build();
    private final ThreadPoolTaskScheduler calls = new ThreadPoolTaskScheduler();

    @Autowired
    public VideoRooms(LiveKitProperties properties, LiveKitTokens tokens, JsonMapper json) {
        this(properties, tokens, json, ON_THE_WAY, AGAIN);
    }

    VideoRooms(LiveKitProperties properties, LiveKitTokens tokens, JsonMapper json, Duration onTheWay,
               List<Duration> again) {
        this.onTheWay = onTheWay;
        this.again = again;
        this.properties = properties;
        this.tokens = tokens;
        this.json = json;
        calls.setPoolSize(1);
        calls.setThreadNamePrefix("xove-video-");
        calls.setDaemon(true);
        calls.initialize();
    }

    /** What this person needs to join a room's video. */
    public LiveKitAccess pass(String room, String person, String name) {
        String video = nameOf(room);
        return new LiveKitAccess(properties.url(), video, person, tokens.create(person, name, video, PASS));
    }

    public boolean isConfigured() {
        return tokens.isConfigured();
    }

    /** Takes this person out of the room's video, unless by then {@code back} says they may be there. */
    public void takeOut(String room, String person, BooleanSupplier back) {
        takeOut(room, person, back, Duration.ZERO);
    }

    /** The same for someone who just came into the video without a seat, and may be about to have one. */
    public void takeOutSoon(String room, String person, BooleanSupplier back) {
        takeOut(room, person, back, onTheWay);
    }

    private void takeOut(String room, String person, BooleanSupplier back, Duration wait) {
        call("RemoveParticipant", nameOf(room), Map.of("room", nameOf(room), "identity", person), back, 0, wait);
    }

    /** Ends the room's video for everyone. */
    public void close(String room) {
        call("DeleteRoom", nameOf(room), Map.of("room", nameOf(room)), () -> false, 0, Duration.ZERO);
    }

    /** A room's name in LiveKit: the environment's, and the room's code. */
    String nameOf(String room) {
        return properties.room() + "-" + room;
    }

    /** The reverse: the room's code, or empty for a name that's no room of ours. */
    Optional<String> codeOf(String name) {
        String prefix = properties.room() + "-";
        return Optional.ofNullable(name).filter(n -> n.startsWith(prefix)).map(n -> n.substring(prefix.length()))
                .filter(Codes::isCode);
    }

    private void call(String method, String video, Map<String, String> body, BooleanSupplier notNeeded, int tries,
                      Duration wait) {
        if (!tokens.isConfigured()) {
            return;
        }
        Runnable work = () -> {
            if (notNeeded.getAsBoolean() || answered(method, video, body)) {
                return;
            }
            if (tries < again.size()) {
                call(method, video, body, notNeeded, tries + 1, again.get(tries));
            } else {
                log.warn("LiveKit didn't do {} for {} after {} tries", method, video, tries + 1);
            }
        };
        calls.schedule(work, Instant.now().plus(wait));
    }

    /** True once LiveKit did it, or says there was nothing to do: they, or the room, weren't there. */
    private boolean answered(String method, String video, Map<String, String> body) {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(properties.apiUrl() + "/twirp/livekit.RoomService/" + method))
                .timeout(PATIENCE)
                .header("Authorization", "Bearer " + tokens.forServer(video))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        try {
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            log.debug("LiveKit {} for {}: {}", method, video, status);
            return status == 200 || status == 404;
        } catch (IOException e) {
            log.debug("LiveKit {} for {} failed", method, video, e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    @PreDestroy
    void stop() {
        calls.shutdown();
        http.shutdownNow();
    }
}
