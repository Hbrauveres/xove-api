package dev.hbrauveres.xove.livekit;

import dev.hbrauveres.xove.user.Codes;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.stream.Streams;
import dev.hbrauveres.xove.stream.Watching;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;
import dev.hbrauveres.xove.events.RoomEvents;
import dev.hbrauveres.xove.inside.LiveRooms;

/**
 * LiveKit calls this when something happens in the room. When a person's
 * connection leaves, their streams end; when a screen or camera track stops,
 * that stream ends. Nobody is left looking at a frozen picture (specs 0038, 0060).
 * Joining and leaving also tell the room's seats who is really there: for a page without an event
 * stream, a seat is kept 30 seconds after a closed tab, 60 seconds after a dropped connection (a page
 * with its stream open keeps its seat: workspace spec 0282). Every change is told to the room as events.
 *
 * Only LiveKit can call it: every request must carry LiveKit's signature
 * (see {@link LiveKitWebhookVerifier}); no login, no CSRF token.
 */
@RestController
public class LiveKitWebhookController {

    private static final Logger log = LoggerFactory.getLogger(LiveKitWebhookController.class);

    /** The LiveKit track sources that are streams: their sound goes with the screen. */
    private static final Set<String> STREAM_SOURCES = Set.of("SCREEN_SHARE", "CAMERA");

    private final LiveKitWebhookVerifier verifier;
    private final Streams streams;
    private final RoomSeats seats;
    private final Watching watching;
    private final JsonMapper json;
    private final LiveKitProperties properties;
    private final RoomEvents events;
    private final VideoRooms video;
    private final LiveRooms rooms;

    public LiveKitWebhookController(LiveKitWebhookVerifier verifier, Streams streams, RoomSeats seats,
                                    Watching watching, JsonMapper json, LiveKitProperties properties,
                                    RoomEvents events, VideoRooms video, LiveRooms rooms) {
        this.video = video;
        this.rooms = rooms;
        this.events = events;
        this.verifier = verifier;
        this.streams = streams;
        this.seats = seats;
        this.watching = watching;
        this.json = json;
        this.properties = properties;
    }

    @Operation(summary = "LiveKit's room events: seats confirmed, streams ended",
            description = "LiveKit only: no session; the Authorization header carries LiveKit's signature of the body.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "401", description = "A missing or wrong signature")
    @PostMapping("/api/livekit/webhook")
    public ResponseEntity<Void> receive(@RequestHeader(name = "Authorization", required = false) String authorization,
                                        @io.swagger.v3.oas.annotations.parameters.RequestBody(
                                                description = "LiveKit's event, as it signed it",
                                                content = @Content(mediaType = "application/webhook+json",
                                                        schema = @Schema(type = "object")))
                                        @RequestBody byte[] body) {
        if (!verifier.verify(authorization, body)) {
            log.warn("webhook refused: missing or invalid LiveKit signature");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        WebhookEvent event = json.readValue(body, WebhookEvent.class);
        log.debug("webhook accepted: {}", event.event());
        String code = event.participant() == null ? null : codeOf(event.participant().identity());
        // One of the rooms people create (workspace spec 0448).
        Optional<String> room = event.room() == null ? Optional.empty() : video.codeOf(event.room().name());
        if (room.isPresent()) {
            if (event.event() != null && code != null) {
                inOneRoom(event, room.get(), code);
            }
            return ResponseEntity.ok().build();
        }
        // Each environment has its own room (spec 0044); anything else isn't ours.
        if (event.room() == null || !properties.room().equals(event.room().name())) {
            log.debug("webhook ignored: room {} isn't {}", event.room() == null ? null : event.room().name(), properties.room());
            return ResponseEntity.ok().build();
        }
        if (event.event() != null && code != null) {
            handle(event, code, streams, seats, watching);
            events.changed();
        }
        return ResponseEntity.ok().build();
    }

    private void inOneRoom(WebhookEvent event, String room, String code) {
        rooms.find(room).ifPresent(inside -> {
            handle(event, code, inside.streams(), inside.seats(), inside.watching());
            inside.changed().run();
        });
        if (!"participant_joined".equals(event.event())) {
            return;
        }
        // LiveKit goes by the pass they came in with, and an older one can say more than they may do now.
        rooms.permit(room, code);
        // An old pass, or a program of someone's own: without a seat, nobody stays in the video.
        if (!rooms.isInside(room, code)) {
            log.info("{} came into {}'s video without a seat", code, room);
            if (rooms.isBanned(room, code) || rooms.isClosed(room)) {
                // No seat is on its way to them.
                video.takeOut(room, code, () -> rooms.isInside(room, code));
                return;
            }
            video.takeOutSoon(room, code, () -> rooms.isInside(room, code));
            // If they stay: a change of who speaks meanwhile was told only to those with a seat.
            rooms.permitSoon(room, code);
        }
    }

    private void handle(WebhookEvent event, String code, Streams streams, RoomSeats seats, Watching watching) {
        String participantSid = event.participant().sid();
        switch (event.event()) {
            case "participant_joined" -> seats.joined(code, participantSid);
            case "participant_left" -> {
                if (streams.connectionLeft(code, participantSid)) {
                    log.info("streams ended: {} left ({})", code, participantSid);
                }
                // Their seat follows their tab's event stream, not the video (workspace spec 0282).
                log.info("{} left ({}), reason {}", code, participantSid, event.participant().disconnectReason());
                // A page that's still there hears it cleared, and reports it again (spec 0104).
                watching.clear(code);
            }
            case "track_unpublished" -> {
                Track track = event.track();
                if (track != null && STREAM_SOURCES.contains(track.source())
                        && streams.trackUnpublished(code, track.sid())) {
                    log.info("stream ended: {} stopped a {} track ({})", code, track.source(), track.sid());
                }
            }
            default -> {
                // Other room events don't concern the streams.
            }
        }
    }

    /** The reverse of {@link LiveKitController#identityOf}: a person's code as it is; anything else → null. */
    static String codeOf(String identity) {
        return Codes.isCode(identity) ? identity : null;
    }

    /** The parts of LiveKit's WebhookEvent we use. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record WebhookEvent(String event, Room room, Participant participant, Track track) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Room(String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Participant(String identity, String sid, String disconnectReason) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Track(String sid, String source) {
    }
}
