package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.user.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Coming into a room with a code: an invite, or the room's fixed link (workspace spec 0449). Each says how
 * the room looks before going in. Codes that don't exist are counted ({@link CodeTries}).
 */
@RestController
@RequestMapping("/api")
public class ComingInController {

    private final RoomInvites invites;
    private final RoomAsks asks;
    private final CodeTries tries;
    private final CurrentUser currentUser;

    ComingInController(RoomInvites invites, RoomAsks asks, CodeTries tries, CurrentUser currentUser) {
        this.invites = invites;
        this.asks = asks;
        this.tries = tries;
        this.currentUser = currentUser;
    }

    public record Ask(@Schema(maxLength = RoomAsks.LONGEST_MESSAGE, description = "Optional") String message) {
    }

    @Operation(summary = "What an invite opens: the room's name and picture, and who invites",
            description = "Anyone signed in, on Xovê or not yet.")
    @ApiResponse(responseCode = "200", description = "It can be used, or I'm in the room already")
    @ApiResponse(responseCode = "404", description = "It never existed")
    @ApiResponse(responseCode = "410", description = "Used, ended or revoked; the detail says which")
    @ApiResponse(responseCode = "429", description = "Too many codes that don't exist")
    @GetMapping("/invites/{invite}")
    public RoomInvites.InvitedTo invite(@AuthenticationPrincipal OidcUser google, @PathVariable String invite,
                                        HttpServletRequest request) {
        User me = currentUser.from(google);
        return tries.trying(me, request, () -> invites.see(me, invite));
    }

    @Operation(summary = "The picture of the room an invite opens", description = "Anyone signed in, while it can be used.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "It never existed, or the room has no picture")
    @ApiResponse(responseCode = "410", description = "Used, ended or revoked")
    @ApiResponse(responseCode = "429", description = "Too many codes that don't exist")
    @GetMapping("/invites/{invite}/picture")
    public ResponseEntity<byte[]> invitePicture(@AuthenticationPrincipal OidcUser google, @PathVariable String invite,
                                                HttpServletRequest request) {
        User me = currentUser.from(google);
        return RoomsController.served(tries.trying(me, request, () -> invites.picture(me, invite)));
    }

    @Operation(summary = "Come into a room with an invite: I'm a member of it", description = "Members of Xovê.")
    @ApiResponse(responseCode = "200", description = "The room, as I see it")
    @ApiResponse(responseCode = "404", description = "It never existed")
    @ApiResponse(responseCode = "409", description = "I'm in the room already; the invite is still good")
    @ApiResponse(responseCode = "410", description = "Used, ended or revoked; the detail says which")
    @ApiResponse(responseCode = "429", description = "Too many codes that don't exist")
    @ApiResponse(responseCode = "423", description = "The room isn't taking new people, or is closed: restriction says until when")
    @PostMapping("/invites/{invite}/use")
    public RoomView use(@AuthenticationPrincipal OidcUser google, @PathVariable String invite,
                        HttpServletRequest request) {
        User me = currentUser.member(google);
        return tries.trying(me, request, () -> invites.use(me, invite));
    }

    @Operation(summary = "What a room's fixed link shows, and where what I asked stands", description = "Members of Xovê.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "No such room, or nobody can ask to join it")
    @ApiResponse(responseCode = "429", description = "Too many codes that don't open a room")
    @GetMapping("/doors/{room}")
    public RoomAsks.Door door(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                              HttpServletRequest request) {
        User me = currentUser.member(google);
        return tries.trying(me, request, () -> asks.see(me, room));
    }

    @Operation(summary = "The picture of a room, by its fixed link", description = "Members of Xovê.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "None, no such room, or nobody can ask to join it")
    @ApiResponse(responseCode = "429", description = "Too many codes that don't open a room")
    @GetMapping("/doors/{room}/picture")
    public ResponseEntity<byte[]> doorPicture(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                                              HttpServletRequest request) {
        User me = currentUser.member(google);
        return RoomsController.served(tries.trying(me, request, () -> asks.picture(me, room)));
    }

    @Operation(summary = "Ask to join a room", description = "Members of Xovê. Its owner and moderators hear it.")
    @ApiResponse(responseCode = "200", description = "Asked")
    @ApiResponse(responseCode = "400", description = "A message over 500 characters")
    @ApiResponse(responseCode = "404", description = "No such room, or nobody can ask to join it")
    @ApiResponse(responseCode = "409", description = "I'm in it, I already asked, or I was turned away less than a day ago")
    @ApiResponse(responseCode = "429", description = "Too many codes that don't open a room")
    @ApiResponse(responseCode = "423", description = "The room isn't taking new people, or is closed: restriction says until when")
    @PostMapping("/doors/{room}/ask")
    public RoomAsks.Door ask(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                             @RequestBody(required = false) Ask ask, HttpServletRequest request) {
        User me = currentUser.member(google);
        return tries.trying(me, request, () -> asks.ask(me, room, ask == null ? null : ask.message()));
    }
}
