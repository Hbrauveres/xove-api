package dev.hbrauveres.xove.stream;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.events.RoomEvents;
import dev.hbrauveres.xove.room.RoomSeats;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The live streams: who shares what, start one, change how it's sent, stop it. Members only. */
@RestController
@RequestMapping("/api/streams")
public class StreamsController {

    private final CurrentUser currentUser;
    private final StreamActions actions;
    private final InsideRoom room;

    public StreamsController(Streams streams, RoomSeats seats, Watching watching, CurrentUser currentUser,
                             StreamActions actions, RoomEvents events) {
        this.currentUser = currentUser;
        this.actions = actions;
        this.room = new InsideRoom(seats, streams, watching, events::changed);
    }

    /**
     * The body says what the stream shows, which LiveKit connection and track it comes
     * from (both required), and optionally its quality and mode.
     */
    @Operation(summary = "Start my screen or camera", description = "Members with a seat.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind, a missing connection or track, or settings that don't fit the kind")
    @ApiResponse(responseCode = "409", description = "Every stream place is taken (reason: full), or no seat")
    @PostMapping
    public StreamsView start(@AuthenticationPrincipal OidcUser google,
                             @RequestBody(required = false) StartRequest request) {
        return actions.start(room, me(google), request);
    }

    /** Its person changes what a stream is sent with; everyone sees it at once, as an event. */
    @Operation(summary = "Change my stream's quality and mode", description = "Its person.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind, quality or mode")
    @ApiResponse(responseCode = "409", description = "You don't have that stream")
    @PostMapping("/{kind}/settings")
    public StreamsView settings(@AuthenticationPrincipal OidcUser google, @PathVariable String kind,
                                @RequestBody(required = false) StreamSettings settings) {
        return actions.settings(room, me(google), kind, settings);
    }

    @Operation(summary = "End my stream of that kind; nothing to stop is fine", description = "Members.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind")
    @PostMapping("/{kind}/stop")
    public StreamsView stop(@AuthenticationPrincipal OidcUser google, @PathVariable String kind) {
        return actions.stop(room, me(google), kind);
    }

    /**
     * What's on my stage (spec 0104): a person's screen or camera, or nothing ({@code {}}) for
     * an empty stage. Everyone sees it in the streams; only a seated person's is listed.
     */
    @Operation(summary = "What's on my stage, or {} for an empty stage", description = "Members.")
    @ApiResponse(responseCode = "400", description = "A wrong kind, or no sharer")
    @PutMapping("/watching")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void watching(@AuthenticationPrincipal OidcUser google, @RequestBody WatchRequest request) {
        actions.watching(room, me(google), request);
    }

    private String me(OidcUser google) {
        return currentUser.member(google).getCode();
    }
}
