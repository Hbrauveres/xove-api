package dev.hbrauveres.xove.stream;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.PeopleDirectory;
import dev.hbrauveres.xove.user.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The live streams: who shares what, start one, change how it's sent, stop it. Members only. */
@RestController
@RequestMapping("/api/streams")
public class StreamsController {

    static final String UNKNOWN_KIND = "A stream is a screen or a camera.";

    private final Streams streams;
    private final RoomSeats seats;
    private final Watching watching;
    private final CurrentUser currentUser;
    private final PeopleDirectory people;

    public StreamsController(Streams streams, RoomSeats seats, Watching watching, CurrentUser currentUser,
                             PeopleDirectory people) {
        this.people = people;
        this.streams = streams;
        this.seats = seats;
        this.watching = watching;
        this.currentUser = currentUser;
    }

    @Operation(summary = "The live streams, the seats, who watches what and who's here",
            description = "Members. Polled every 2 seconds by every open room.")
    @GetMapping
    public StreamsView current(@AuthenticationPrincipal OidcUser google) {
        User me = currentUser.member(google);
        return view(me);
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
        User me = currentUser.member(google);
        if (request == null || !request.connection().isComplete()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Your browser didn't say which video connection is sharing. Reload the page and try again.");
        }
        StreamKind kind = request.streamKind()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, UNKNOWN_KIND));
        StreamSettings settings = request.settingsFor(kind);
        if (!settings.isValidFor(kind)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, StreamSettings.invalidFor(kind));
        }
        if (!seats.isSeated(me.getCode())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Enter the room first.");
        }
        streams.start(me.getCode(), kind, request.connection(), settings);
        return view(me);
    }

    /** Its person changes what a stream is sent with; everyone sees it on their next poll. */
    @Operation(summary = "Change my stream's quality and mode", description = "Its person.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind, quality or mode")
    @ApiResponse(responseCode = "409", description = "You don't have that stream")
    @PostMapping("/{kind}/settings")
    public StreamsView settings(@AuthenticationPrincipal OidcUser google, @PathVariable String kind,
                                @RequestBody(required = false) StreamSettings settings) {
        User me = currentUser.member(google);
        StreamKind streamKind = kindOf(kind);
        if (settings == null || !settings.isValidFor(streamKind)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, StreamSettings.invalidFor(streamKind));
        }
        streams.changeSettings(me.getCode(), streamKind, settings);
        return view(me);
    }

    @Operation(summary = "End my stream of that kind; nothing to stop is fine", description = "Members.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind")
    @PostMapping("/{kind}/stop")
    public StreamsView stop(@AuthenticationPrincipal OidcUser google, @PathVariable String kind) {
        User me = currentUser.member(google);
        streams.stop(me.getCode(), kindOf(kind));
        return view(me);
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
        User me = currentUser.member(google);
        if (request.sharerCode() == null && request.kind() == null) {
            watching.clear(me.getCode());
            return;
        }
        if (request.sharerCode() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Say whose stream you're watching.");
        }
        String sharer = Codes.read(request.sharerCode())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Say whose stream you're watching."));
        StreamKind kind = kindOf(request.kind());
        // Only a seated person's watch is kept: anyone else's would never be listed anyway.
        if (seats.isSeated(me.getCode())) {
            watching.watch(me.getCode(), sharer, kind);
        } else {
            watching.clear(me.getCode());
        }
    }

    private StreamsView view(User me) {
        boolean seated = seats.isSeated(me.getCode());
        // Who's here, and since when, only for someone in the room (spec 0158).
        return StreamsView.of(streams, me.getCode(), seated, seats.occupancy(),
                watching.current(seats::isSeated, streams), seated ? seats.arrivals() : Map.of(), people);
    }

    private static StreamKind kindOf(String kind) {
        return StreamKind.of(kind == null ? "" : kind)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, UNKNOWN_KIND));
    }

    /** {@code reason: "full"} tells a page registering its stream again to stop it, rather than retry. */
    @ExceptionHandler(StreamsFullException.class)
    ProblemDetail full(StreamsFullException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setProperty("reason", "full");
        return problem;
    }

    @ExceptionHandler(NotYourStreamException.class)
    ProblemDetail notYours(NotYourStreamException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }
}
