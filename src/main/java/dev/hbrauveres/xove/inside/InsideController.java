package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.livekit.LiveKitAccess;
import dev.hbrauveres.xove.room.NoSeatOfferException;
import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.stream.OutsideView;
import dev.hbrauveres.xove.stream.StartRequest;
import dev.hbrauveres.xove.stream.StreamActions;
import dev.hbrauveres.xove.stream.StreamSettings;
import dev.hbrauveres.xove.stream.StreamsView;
import dev.hbrauveres.xove.stream.WatchRequest;
import dev.hbrauveres.xove.user.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.time.ZoneOffset;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Being in one of the rooms people create (workspace spec 0448): a seat, its video, its streams. The same
 * as today's room, in the room of the address. Its members only: to anyone else it doesn't exist (404).
 */
@RestController
@RequestMapping("/api/rooms/{room}")
public class InsideController {

    private final InsideService inside;
    private final StreamActions streams;
    private final CurrentUser currentUser;

    InsideController(InsideService inside, StreamActions streams, CurrentUser currentUser) {
        this.inside = inside;
        this.streams = streams;
        this.currentUser = currentUser;
    }

    private static final String A_MOVE = "Optional: which app asks, the number of this request, and the newest moved it "
            + "knew, as '<app> <number> <seen>'. A request older than the person's last choice is then refused.";

    record EnterRoom(
            @Schema(description = "From an app already in the room's video: confirms its seat after an API restart")
            String participantSid,
            @Schema(description = "How many minutes ahead of UTC the clock of this computer is (-180 in São Paulo), to know "
                    + "which day it is, and if it's night, where I am. Kept in memory only",
                    minimum = "-720", maximum = "840")
            Integer utcOffset) {

        /** Or null when it isn't said. */
        ZoneOffset offset() {
            if (utcOffset == null) {
                return null;
            }
            if (utcOffset < -12 * 60 || utcOffset > 14 * 60) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No place on Earth has that utcOffset.");
            }
            return ZoneOffset.ofTotalSeconds(utcOffset * 60);
        }
    }

    @Operation(summary = "Go into a room: a seat, or a place in its queue",
            description = "Its members. Once; then the place and the offer come as events (GET /api/events?for=app). "
                    + "Leaves any other room, streams included.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "X-Xove-Move isn\'t written as it should be, or utcOffset is out of range")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "412", description = "With X-Xove-Move: I chose something newer. Nothing was done")
    @ApiResponse(responseCode = "423", description = "The room is closed: restriction says until when, and why")
    @PostMapping("/enter")
    public SeatStatus enter(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                            @RequestBody(required = false) EnterRoom request,
                            @Parameter(description = A_MOVE)
                            @RequestHeader(name = Move.HEADER, required = false) String move,
                            HttpServletResponse response) {
        Move said = Move.read(move);
        LiveRooms.Entered entered = inside.enter(currentUser.member(google), room,
                request == null ? null : request.participantSid(), request == null ? null : request.offset(), said);
        answerTo(said, entered.moved(), response);
        return entered.seat();
    }

    @Operation(summary = "How a room looks without being in it",
            description = "Its members. Who is in it, who is live, each stream's cover, and how many wait. "
                    + "Ask again when room.now comes with another version. Takes no seat, and nobody is told.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @GetMapping("/outside")
    public OutsideView outside(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return inside.outside(currentUser.member(google), room);
    }

    @Operation(summary = "Take the seat offered in a room", description = "Its members.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "X-Xove-Move isn\'t written as it should be")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "No offer: it ran out")
    @ApiResponse(responseCode = "412", description = "With X-Xove-Move: I chose something newer. Nothing was done")
    @ApiResponse(responseCode = "423", description = "The room is closed: restriction says until when, and why")
    @PostMapping("/accept")
    public SeatStatus accept(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                             @Parameter(description = A_MOVE)
                             @RequestHeader(name = Move.HEADER, required = false) String move,
                             HttpServletResponse response) {
        Move said = Move.read(move);
        LiveRooms.Entered entered = inside.accept(currentUser.member(google), room, said);
        answerTo(said, entered.moved(), response);
        return entered.seat();
    }

    @Operation(summary = "Go out of a room: my seat or place in it, and my streams there",
            description = "Its members. They're still members of it. Not being in it is fine.")
    @ApiResponse(responseCode = "204", description = "Out")
    @ApiResponse(responseCode = "400", description = "X-Xove-Move isn\'t written as it should be")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "412", description = "With X-Xove-Move: I went into a room since. Nothing was done")
    @PostMapping("/exit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void exit(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                     @Parameter(description = A_MOVE)
                     @RequestHeader(name = Move.HEADER, required = false) String move,
                     HttpServletResponse response) {
        Move said = Move.read(move);
        answerTo(said, inside.exit(currentUser.member(google), room, said), response);
    }

    /** Only to who says what it knew: any other gets the answer it always got. */
    private static void answerTo(Move said, long moved, HttpServletResponse response) {
        if (said != null) {
            response.setHeader(Move.MOVED, Long.toString(moved));
        }
    }

    @Operation(summary = "A pass to a room's video, to connect within 2 minutes",
            description = "With a seat in it. It allows a microphone only if I may speak now, and nothing of mine while I'm timed out.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "No seat in it")
    @ApiResponse(responseCode = "503", description = "Video isn't set up on this server")
    @ApiResponse(responseCode = "423", description = "The room is closed: restriction says until when, and why")
    @PostMapping("/video")
    public LiveKitAccess video(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return inside.videoOf(currentUser.member(google), room);
    }

    @Operation(summary = "Start my screen or camera in a room",
            description = "With a seat in it. Where only who shares may speak, I may once this answers.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind, a missing connection or track, or settings that don't fit the kind")
    @ApiResponse(responseCode = "403", description = "I'm timed out in it: until says when it ends, and reason why")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "Every stream place is taken (reason: full), a moderator stopped this very track (reason: stopped), or no seat")
    @ApiResponse(responseCode = "423", description = "Nobody may share in the room, or it's closed: restriction says until when, and why")
    @PostMapping("/streams")
    public StreamsView start(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                             @RequestBody(required = false) StartRequest request) {
        User me = currentUser.member(google);
        StreamsView now = streams.start(inside.toShareIn(me, room), me.getCode(), request);
        inside.startedSharing(me, room);
        return now;
    }

    @Operation(summary = "Change how my stream in a room is sent", description = "Its person.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind, quality or mode")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "You don't have that stream")
    @PostMapping("/streams/{kind}/settings")
    public StreamsView settings(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                                @PathVariable String kind, @RequestBody(required = false) StreamSettings settings) {
        User me = currentUser.member(google);
        return streams.settings(inside.insideOf(me, room), me.getCode(), kind, settings);
    }

    record NewCover(
            @Schema(description = "32 x 18 colours, row by row, red, green and blue: 1,728 bytes in base64")
            String cover) {
    }

    @Operation(summary = "Give my stream in a room its cover",
            description = "Its person. It's what the room looked at from outside shows of the stream.")
    @ApiResponse(responseCode = "204", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind, or not 32 x 18 colours")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "You don't have that stream")
    @PutMapping("/streams/{kind}/cover")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cover(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                      @PathVariable String kind, @RequestBody NewCover request) {
        User me = currentUser.member(google);
        streams.cover(inside.insideOf(me, room), me.getCode(), kind, request.cover());
    }

    @Operation(summary = "End my stream of that kind in a room; nothing to stop is fine",
            description = "With a seat in it.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown kind")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "No seat in it")
    @PostMapping("/streams/{kind}/stop")
    public StreamsView stop(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                            @PathVariable String kind) {
        User me = currentUser.member(google);
        // What it answers is the room's inside.
        inside.seatedIn(me, room);
        return streams.stop(inside.insideOf(me, room), me.getCode(), kind);
    }

    @Operation(summary = "What's on my stage in a room, or {} for an empty stage",
            description = "Its members. also, fullScreen and over are only counted, for me and whoever shares: the room is told of the stage alone.")
    @ApiResponse(responseCode = "204", description = "OK")
    @ApiResponse(responseCode = "400", description = "A wrong kind, no sharer, or over 20 in also")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "No seat in it")
    @PutMapping("/watching")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void watching(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                         @RequestBody WatchRequest request) {
        User me = currentUser.member(google);
        inside.seatedIn(me, room);
        streams.watching(inside.insideOf(me, room), me.getCode(), request);
    }

    record Talked(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0",
                    description = "How long I talked since I last said so, or came in")
            Long seconds) {
    }

    @Operation(summary = "For how long I talked in a room, since I last said so",
            description = "With a seat in it. Once a minute while I talk, and before I go out. No more counts than the time "
                    + "since then, or since I may speak there, and 2 minutes at most; nothing while I may not speak. "
                    + "It doesn't say how much counted.")
    @ApiResponse(responseCode = "204", description = "OK")
    @ApiResponse(responseCode = "400", description = "No seconds, or less than 0")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "No seat in it")
    @PostMapping("/talked")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void talked(@AuthenticationPrincipal OidcUser google, @PathVariable String room, @RequestBody Talked talked) {
        if (talked.seconds() == null || talked.seconds() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Say for how many seconds: 0 or more.");
        }
        inside.talked(currentUser.member(google), room, talked.seconds());
    }

    @ExceptionHandler(OutdatedMoveException.class)
    ResponseEntity<ProblemDetail> outdated(OutdatedMoveException ex) {
        return ResponseEntity.status(HttpStatus.PRECONDITION_FAILED)
                .header(Move.MOVED, Long.toString(ex.moved()))
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.PRECONDITION_FAILED, ex.getMessage()));
    }

    @ExceptionHandler(NoSeatOfferException.class)
    ProblemDetail noOffer(NoSeatOfferException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }
}
