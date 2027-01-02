package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.user.NameRules;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Disconnecting, timing out and banning someone in a room (workspace #104): its owner anyone, its moderators
 * its members, nobody themselves ({@link RoomAction}). No seat is needed.
 */
@RestController
@RequestMapping("/api/rooms/{room}")
public class ModerationController {

    private final Moderation moderation;
    private final CurrentUser currentUser;

    ModerationController(Moderation moderation, CurrentUser currentUser) {
        this.moderation = moderation;
        this.currentUser = currentUser;
    }

    record NewTimeOut(
            @Schema(description = "From 1 minute to 1 year ahead") Instant until,
            @Schema(description = "Optional, up to 200 characters: shown to them") String reason) {
    }

    record NewBan(
            @Schema(description = "Optional, up to 200 characters: shown to them") String reason,
            @Schema(description = "Also delete what they wrote in the chat, as far back as the API remembers") Boolean messages) {
    }

    @Operation(summary = "Put someone out of a room now: their seat or place, and their streams",
            description = "Its owner anyone, its moderators its members. They're still a member and may come back. "
                    + "Not being in it is fine.")
    @ApiResponse(responseCode = "204", description = "Out")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it on them, or that's me")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or they aren't a member of it")
    @PostMapping("/members/{person}/disconnect")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disconnect(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                           @PathVariable String person) {
        moderation.disconnect(currentUser.member(google), room, person);
    }

    @Operation(summary = "Time someone out: they stay in the room, and can't write, speak or share until then",
            description = "Its owner anyone, its moderators its members. It counts at once, and replaces one already there.")
    @ApiResponse(responseCode = "204", description = "Timed out")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it on them, or that's me")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or they aren't a member of it")
    @ApiResponse(responseCode = "422", description = "A time or a reason that can't be; the detail says which")
    @PutMapping("/members/{person}/time-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void timeOut(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                        @PathVariable String person, @RequestBody NewTimeOut timeOut) {
        moderation.timeOut(currentUser.member(google), room, person, timeOut.until(), timeOut.reason());
    }

    @Operation(summary = "End someone's time-out now; none there is fine",
            description = "Its owner anyone's, its moderators its members'.")
    @ApiResponse(responseCode = "204", description = "Ended")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it on them, or that's me")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or they aren't a member of it")
    @DeleteMapping("/members/{person}/time-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void endTimeOut(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                           @PathVariable String person) {
        moderation.endTimeOut(currentUser.member(google), room, person);
    }

    @Operation(summary = "Ban someone: out of the room and its members, and no way back in until unbanned",
            description = "Its owner anyone, its moderators its members. Someone banned already stays as they are.")
    @ApiResponse(responseCode = "204", description = "Banned")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it on them, or that's me")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or they aren't a member of it")
    @ApiResponse(responseCode = "422", description = "A reason that can't be; the detail says why")
    @PutMapping("/bans/{person}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void ban(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                    @PathVariable String person, @RequestBody NewBan ban) {
        moderation.ban(currentUser.member(google), room, person, ban.reason(), Boolean.TRUE.equals(ban.messages()));
    }

    @Operation(summary = "Unban someone: they may come in again, as anyone; not being banned is fine",
            description = "Its owner and moderators. They aren't a member again by it.")
    @ApiResponse(responseCode = "204", description = "Not banned")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @DeleteMapping("/bans/{person}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unban(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                      @PathVariable String person) {
        moderation.unban(currentUser.member(google), room, person);
    }

    @Operation(summary = "Who is banned from a room, and which of its members are timed out, the newest first",
            description = "Its owner and moderators.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @GetMapping("/bans")
    public Moderation.SanctionsView bans(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return moderation.of(currentUser.member(google), room);
    }

    @ExceptionHandler(NameRules.RuleBroken.class)
    ProblemDetail ruleBroken(NameRules.RuleBroken ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, ex.getMessage());
    }
}
