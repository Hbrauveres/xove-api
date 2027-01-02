package dev.hbrauveres.xove.livekit;

import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.user.Codes;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The video of the rooms people create (workspace spec 0448, ADR-0165): one LiveKit room each. Tells
 * LiveKit to take someone out, what someone may send, to cut or mute what they send, or to close a room. The calls run on a thread of their own, with a few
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
    /** How long a request waits for LiveKit to have what someone may send. */
    private static final Duration AT_MOST = Duration.ofSeconds(2);
    /** Before each new try. */
    private static final List<Duration> AGAIN = List.of(Duration.ofSeconds(1), Duration.ofSeconds(5));

    private final LiveKitProperties properties;
    private final LiveKitTokens tokens;
    private final JsonMapper json;
    private final Duration onTheWay;
    private final List<Duration> again;
    private final Duration atMost;
    /** What's waiting to be told of what someone may send: once is enough, as it's read when it's told. */
    private final Map<String, CompletableFuture<Void>> permits = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(PATIENCE).build();
    private final ThreadPoolTaskScheduler calls = new ThreadPoolTaskScheduler();

    @Autowired
    public VideoRooms(LiveKitProperties properties, LiveKitTokens tokens, JsonMapper json) {
        this(properties, tokens, json, ON_THE_WAY, AGAIN, AT_MOST);
    }

    VideoRooms(LiveKitProperties properties, LiveKitTokens tokens, JsonMapper json, Duration onTheWay,
               List<Duration> again, Duration atMost) {
        this.atMost = atMost;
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
    public LiveKitAccess pass(String room, String person, String name, MaySend may) {
        String video = nameOf(room);
        return new LiveKitAccess(properties.url(), video, person, tokens.create(person, name, video, PASS, may));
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
        Map<String, Object> body = Map.of("room", nameOf(room), "identity", person);
        call(new Call("RemoveParticipant", nameOf(room), did("RemoveParticipant", nameOf(room), () -> body), back,
                () -> { }), 0, wait);
    }

    /**
     * Tells LiveKit what this person may send into the room's video; what it no longer allows is
     * cut there. {@code may} is asked right before the call. Calls go one at a time, so with one asked
     * for after every change, the last one LiveKit gets is always how things are.
     */
    public void permit(String room, String person, Supplier<MaySend> may) {
        permit(room, person, may, Duration.ZERO);
    }

    /** The same in a moment, for someone whose seat or streams may be on their way. */
    public void permitSoon(String room, String person, Supplier<MaySend> may) {
        permit(room, person, may, onTheWay);
    }

    /** The same, and returns once LiveKit has it. A slow LiveKit is waited for only so long. */
    public void permitNow(String room, String person, Supplier<MaySend> may) {
        permit(room, person, may, Duration.ZERO).copy()
                .completeOnTimeout(null, atMost.toMillis(), TimeUnit.MILLISECONDS).join();
    }

    private CompletableFuture<Void> permit(String room, String person, Supplier<MaySend> may, Duration wait) {
        if (!tokens.isConfigured()) {
            return CompletableFuture.completedFuture(null);
        }
        return permits.computeIfAbsent(room + person + wait, key -> {
            CompletableFuture<Void> settled = new CompletableFuture<>();
            BooleanSupplier starting = () -> {
                // From here on, what changes needs another.
                permits.remove(key, settled);
                return false;
            };
            call(new Call("UpdateParticipant", nameOf(room), permitted(room, person, may), starting,
                    () -> settled.complete(null)), 0, wait);
            return settled;
        });
    }

    private BooleanSupplier permitted(String room, String person, Supplier<MaySend> may) {
        return did("UpdateParticipant", nameOf(room), () -> Map.of("room", nameOf(room), "identity", person,
                "permission", LiveKitTokens.permission(may.get())));
    }

    /**
     * Cuts what this person sends of these streams, and nothing else of theirs: LiveKit ends whatever someone may
     * no longer send. Right after, they may again what they {@code may}, for when they choose to share anew.
     */
    public void cut(String room, String person, Collection<StreamKind> streams, Supplier<MaySend> may) {
        call(new Call("UpdateParticipant", nameOf(room),
                permitted(room, person, () -> may.get().withoutStreams(streams)), () -> false,
                // Only now, so that it's after any that was waiting, which would leave them without it.
                () -> permit(room, person, may)), 0, Duration.ZERO);
    }

    /** Turns off this person's microphone, which only they can turn on again. {@code muted}: told if it was on. */
    public void muteMicrophone(String room, String person, Runnable muted) {
        mute(room, person, MaySend.MICROPHONE, muted);
    }

    /** The same with the sound of the screen they share. */
    public void muteScreen(String room, String person, Runnable muted) {
        mute(room, person, MaySend.SCREEN_SOUND, muted);
    }

    private void mute(String room, String person, String source, Runnable muted) {
        String video = nameOf(room);
        call(new Call("MutePublishedTrack", video, () -> {
            HttpResponse<String> who = ask("GetParticipant", video, Map.of("room", video, "identity", person));
            if (who.statusCode() != 200) {
                return settles(who);
            }
            boolean all = true;
            boolean any = false;
            for (JsonNode track : json.readTree(who.body()).path("tracks")) {
                if (source.equalsIgnoreCase(track.path("source").asString("")) && !track.path("muted").asBoolean(false)) {
                    // Always true: nobody is ever unmuted from here.
                    HttpResponse<String> answer = ask("MutePublishedTrack", video, Map.of("room", video,
                            "identity", person, "track_sid", track.path("sid").asString(""), "muted", true));
                    any |= answer.statusCode() == 200;
                    all &= settles(answer);
                }
            }
            if (any) {
                muted.run();
            }
            return all;
        }, () -> false, () -> { }), 0, Duration.ZERO);
    }

    /** Ends the room's video for everyone. */
    public void close(String room) {
        close(room, () -> false);
    }

    /** The same, unless by then {@code open} says that people may be there. */
    public void close(String room, BooleanSupplier open) {
        call(new Call("DeleteRoom", nameOf(room), did("DeleteRoom", nameOf(room), () -> Map.of("room", nameOf(room))),
                open, () -> { }), 0, Duration.ZERO);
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

    /**
     * @param work    done at each try: whether it's done for good
     * @param settled told once it's done, or given up
     */
    private record Call(String method, String video, BooleanSupplier work, BooleanSupplier notNeeded,
                        Runnable settled) {
    }

    private void call(Call call, int tries, Duration wait) {
        if (!tokens.isConfigured()) {
            return;
        }
        Runnable work = () -> {
            if (call.notNeeded().getAsBoolean() || answered(call)) {
                call.settled().run();
                return;
            }
            if (tries < again.size()) {
                call(call, tries + 1, again.get(tries));
            } else {
                log.warn("LiveKit didn't do {} for {} after {} tries", call.method(), call.video(), tries + 1);
                call.settled().run();
            }
        };
        calls.schedule(work, Instant.now().plus(wait));
    }

    private boolean answered(Call call) {
        try {
            return call.work().getAsBoolean();
        } catch (RuntimeException e) {
            log.debug("LiveKit {} for {} failed", call.method(), call.video(), e);
            // Interrupted, the API is stopping: nothing is tried again.
            return Thread.currentThread().isInterrupted();
        }
    }

    /** One request; its body is read at each try. */
    private BooleanSupplier did(String method, String video, Supplier<Map<String, Object>> body) {
        return () -> settles(ask(method, video, body.get()));
    }

    /** LiveKit did it, or says there was nothing to do: they, or the room, weren't there. */
    private static boolean settles(HttpResponse<?> answer) {
        return answer.statusCode() == 200 || answer.statusCode() == 404;
    }

    private HttpResponse<String> ask(String method, String video, Map<String, Object> body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(properties.apiUrl() + "/twirp/livekit.RoomService/" + method))
                    .timeout(PATIENCE)
                    .header("Authorization", "Bearer " + tokens.forServer(video))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            HttpResponse<String> answer = http.send(request, HttpResponse.BodyHandlers.ofString());
            log.debug("LiveKit {} for {}: {}", method, video, answer.statusCode());
            return answer;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("stopped", e);
        }
    }

    @PreDestroy
    void stop() {
        calls.shutdown();
        http.shutdownNow();
    }
}
