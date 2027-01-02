package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.stream.Still;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.user.Codes;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The small pictures of live streams on Home. They're someone's screen: no cache may keep one. */
@RestController
public class StillsController {

    private static final String STILL = "/api/rooms/{room}/streams/{kind}/still";

    private final Stills stills;
    private final CurrentUser currentUser;
    private final Clock clock;

    StillsController(Stills stills, CurrentUser currentUser, Clock clock) {
        this.stills = stills;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    @Operation(summary = "The newest small picture of a live stream in a room of mine",
            description = "Its members, in it or not. Asking keeps it coming: the sharer's app sends for 30 seconds more. "
                    + "Ask every 10 to 15 seconds, only while Home is open.")
    @ApiResponse(responseCode = "200", description = "The picture, never cached; its ETag is the same for the same picture",
            content = @Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "204", description = "It's live, and none came yet, or its person turned this off")
    @ApiResponse(responseCode = "304", description = "Still the one in If-None-Match")
    @ApiResponse(responseCode = "400", description = "An unknown kind")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or that isn't live")
    @GetMapping(STILL)
    public ResponseEntity<byte[]> still(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
            @PathVariable String kind,
            @Parameter(description = "The code of who shares it", required = true)
            @RequestParam(required = false) String of) {
        Optional<Still> newest = stills.look(currentUser.member(google), room, kindOf(kind), Codes.read(of).orElse(""));
        return newest
                .map(still -> ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).eTag("\"" + still.tag() + "\"")
                        .cacheControl(CacheControl.noStore()).body(still.jpeg()))
                .orElseGet(() -> ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build());
    }

    @Operation(summary = "Give my live stream in a room its newest small picture",
            description = "Its person, while still.wanted says someone looks. Up to 200 KB, 640 pixels on its longer side. "
                    + "10 a minute for each kind. Kept in memory, in place of the last, until the stream ends.",
            requestBody = @RequestBody(description = "The JPEG itself", required = true,
                    content = @Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary"))))
    @ApiResponse(responseCode = "204", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "Nobody looks or I turned this off (reason: unwanted), I don't have that stream, or no seat")
    @ApiResponse(responseCode = "413", description = "Over 200 KB, or over 640 pixels on a side")
    @ApiResponse(responseCode = "415", description = "Not a JPEG image")
    @ApiResponse(responseCode = "422", description = "Under 16 pixels on a side")
    @ApiResponse(responseCode = "429", description = "Over 10 in a minute: Retry-After and retryAt say when again")
    @PutMapping(path = STILL, consumes = MediaType.IMAGE_JPEG_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void send(@AuthenticationPrincipal OidcUser google, @PathVariable String room, @PathVariable String kind,
                     @Parameter(hidden = true) InputStream picture) throws IOException {
        stills.send(currentUser.member(google), room, kindOf(kind), picture);
    }

    record Preview(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Boolean on) {
    }

    @Operation(summary = "Whether the others' Home may show small pictures of my live stream",
            description = "Its person. Off, the last one is gone at once, none is asked for or taken, and only this turns it "
                    + "on again. The room's members are told (preview, in room.now).")
    @ApiResponse(responseCode = "204", description = "OK, also when it was so already")
    @ApiResponse(responseCode = "400", description = "An unknown kind, or no on")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "I don't have that stream")
    @PutMapping("/api/rooms/{room}/streams/{kind}/preview")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void preview(@AuthenticationPrincipal OidcUser google, @PathVariable String room, @PathVariable String kind,
                        @org.springframework.web.bind.annotation.RequestBody Preview preview) {
        if (preview.on() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Say on: true or false.");
        }
        stills.preview(currentUser.member(google), room, kindOf(kind), preview.on());
    }

    @Operation(summary = "My Home is closed: nobody sends small pictures for me any more",
            description = "Members. Without it, they stop 30 seconds after I last asked for one.")
    @ApiResponse(responseCode = "204", description = "OK")
    @DeleteMapping("/api/stills")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void closed(@AuthenticationPrincipal OidcUser google) {
        stills.closed(currentUser.member(google).getCode());
    }

    private static StreamKind kindOf(String kind) {
        return StreamKind.of(kind).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "A stream is a screen or a camera."));
    }

    /** {@code reason: "unwanted"} tells the app to stop sending, and not to stop the stream. */
    @ExceptionHandler(Stills.Unwanted.class)
    ProblemDetail unwanted(Stills.Unwanted ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setProperty("reason", "unwanted");
        return problem;
    }

    @ExceptionHandler(Stills.TooMany.class)
    ResponseEntity<ProblemDetail> tooMany(Stills.TooMany ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
        problem.setProperty("retryAt", ex.retryAt);
        long seconds = Math.max(1, Duration.between(clock.instant(), ex.retryAt).plusMillis(999).toSeconds());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds)).body(problem);
    }
}
