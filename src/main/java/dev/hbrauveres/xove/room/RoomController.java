package dev.hbrauveres.xove.room;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.user.PeopleDirectory;
import dev.hbrauveres.xove.user.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Getting a seat in the room, or waiting for one (spec 0060). Members only.
 * The waiting screen calls "enter" every couple of seconds: it's also how the API
 * knows they're still there.
 */
@RestController
@RequestMapping("/api/room")
public class RoomController {

    private final RoomSeats seats;
    private final CurrentUser currentUser;
    private final PeopleDirectory people;

    public RoomController(RoomSeats seats, CurrentUser currentUser, PeopleDirectory people) {
        this.seats = seats;
        this.currentUser = currentUser;
        this.people = people;
    }

    /**
     * The body is optional: a page already connected to LiveKit sends its
     * {@code participantSid}, which confirms its seat after an API restart.
     */
    @Operation(summary = "Ask for a seat, or poll my place in the queue",
            description = "Members. Polled every 2 seconds while waiting.")
    @PostMapping("/enter")
    public SeatStatus enter(@AuthenticationPrincipal OidcUser google,
                            @RequestBody(required = false) EnterRequest request) {
        User me = currentUser.member(google);
        // How the others' room learns this person's name and picture, with no read of its own.
        people.remember(me.getCode(), me.getName(), me.getPictureVersion());
        return seats.enter(me.getCode(), request == null ? null : request.participantSid());
    }

    record EnterRequest(
            @Schema(description = "From a page already in the video room: confirms its seat after an API restart")
            String participantSid) {
    }

    /** "Enter room" on the popup: takes the seat held for you. */
    @Operation(summary = "Take the seat offered", description = "Members.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "409", description = "No offer: it ran out")
    @PostMapping("/accept")
    public SeatStatus accept(@AuthenticationPrincipal OidcUser google) {
        return seats.accept(currentUser.member(google).getCode());
    }

    /** "Cancel" on the popup, or leaving the queue. */
    @Operation(summary = "Leave the queue, or turn the offer down", description = "Members.")
    @PostMapping("/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@AuthenticationPrincipal OidcUser google) {
        seats.cancel(currentUser.member(google).getCode());
    }

    /** The waiting page is closing: the place is kept for 30 seconds. */
    @Operation(summary = "The waiting page is closing: keep my place 30 seconds", description = "Members.")
    @PostMapping("/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@AuthenticationPrincipal OidcUser google) {
        User me = currentUser.member(google);
        seats.leave(me.getCode());
    }

    @ExceptionHandler(NoSeatOfferException.class)
    ProblemDetail noOffer(NoSeatOfferException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }
}
