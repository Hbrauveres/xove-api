package dev.hbrauveres.xove.access;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.rooms.CodeTries;
import dev.hbrauveres.xove.user.User;
import jakarta.servlet.http.HttpServletRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AccessRequestController {

    public record NewAccessRequest(@Schema(maxLength = 500, description = "Optional, for the admins") String message,
                                   @Schema(description = "Optional: a room invite. Let in, they're in that room too") String invite) {}

    private final AccessService accessService;
    private final CurrentUser currentUser;
    private final CodeTries tries;

    public AccessRequestController(AccessService accessService, CurrentUser currentUser, CodeTries tries) {
        this.tries = tries;
        this.accessService = accessService;
        this.currentUser = currentUser;
    }

    @Operation(summary = "Ask for access, with an optional message", description = "Signed in, not a member yet.")
    @ApiResponse(responseCode = "400", description = "A message over 500 characters")
    @ApiResponse(responseCode = "409", description = "Already a member, or a request is already waiting")
    @ApiResponse(responseCode = "404", description = "No such invite")
    @ApiResponse(responseCode = "410", description = "The invite was used, ended or was revoked; the detail says which")
    @ApiResponse(responseCode = "429", description = "Too many invites that don't exist")
    @ApiResponse(responseCode = "423", description = "The invite's room isn't taking new people, or is closed: restriction says until when")
    @PostMapping("/api/access-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public void requestAccess(@AuthenticationPrincipal OidcUser google,
                              @RequestBody(required = false) NewAccessRequest body,
                              HttpServletRequest request) {
        User me = currentUser.from(google);
        String message = body == null ? null : body.message();
        String invite = body == null ? null : body.invite();
        if (invite == null || invite.isBlank()) {
            accessService.requestAccess(me, message, null);
            return;
        }
        tries.trying(me, request, () -> {
            accessService.requestAccess(me, message, invite);
            return null;
        });
    }
}
