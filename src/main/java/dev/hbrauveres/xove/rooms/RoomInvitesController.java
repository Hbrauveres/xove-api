package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Who comes into a room, for its owner and its moderators: its invites, and who asks to join (workspace spec 0449). */
@RestController
@RequestMapping("/api/rooms/{room}")
public class RoomInvitesController {

    private final RoomInvites invites;
    private final RoomAsks asks;
    private final CurrentUser currentUser;

    RoomInvitesController(RoomInvites invites, RoomAsks asks, CurrentUser currentUser) {
        this.invites = invites;
        this.asks = asks;
        this.currentUser = currentUser;
    }

    /** {@code HOUR}, {@code DAY} or {@code WEEK}. */
    public record NewInvite(RoomInvites.Lasts lasts) {
    }

    @Operation(summary = "A room's invites, the newest first",
            description = "Its owner and moderators. Each one's code is only for whoever made it. Those that ended or "
                    + "were revoked over 30 days ago go when the next one is made.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @GetMapping("/invites")
    public List<RoomInvites.InviteView> invites(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return invites.of(currentUser.member(google), room);
    }

    @Operation(summary = "Make an invite, for one person", description = "Its owner and moderators.")
    @ApiResponse(responseCode = "201", description = "Made")
    @ApiResponse(responseCode = "400", description = "Not one of the times it can last")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "423", description = "The room isn't taking new people, or is closed: restriction says until when, and why")
    @PostMapping("/invites")
    @ResponseStatus(HttpStatus.CREATED)
    public RoomInvites.InviteView invite(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                                         @RequestBody NewInvite invite) {
        return invites.make(currentUser.member(google), room, invite.lasts());
    }

    @Operation(summary = "Revoke an invite nobody used", description = "Its owner and moderators.")
    @ApiResponse(responseCode = "204", description = "Nobody can use it")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or no such invite in it")
    @ApiResponse(responseCode = "409", description = "Someone already used it")
    @DeleteMapping("/invites/{invite}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal OidcUser google, @PathVariable String room, @PathVariable UUID invite) {
        invites.revoke(currentUser.member(google), room, invite);
    }

    @Operation(summary = "Who waits to be let in, the first to ask first", description = "Its owner and moderators.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @GetMapping("/asks")
    public List<RoomAsks.AskView> asks(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return asks.of(currentUser.member(google), room);
    }

    @Operation(summary = "Let someone in: they become a member", description = "Its owner and moderators. Answers who still waits.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "It was already answered")
    @ApiResponse(responseCode = "423", description = "The room isn't taking new people, or is closed: restriction says until when, and why")
    @PostMapping("/asks/{person}/let-in")
    public List<RoomAsks.AskView> letIn(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                                        @PathVariable String person) {
        return asks.letIn(currentUser.member(google), room, person);
    }

    @Operation(summary = "Turn someone away: they can ask again after a day",
            description = "Its owner and moderators. Answers who still waits.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "It was already answered")
    @PostMapping("/asks/{person}/turn-away")
    public List<RoomAsks.AskView> turnAway(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                                           @PathVariable String person) {
        return asks.turnAway(currentUser.member(google), room, person);
    }
}
