package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** What my app says of the bans it was told (workspace #452). */
@RestController
public class MyBansController {

    private final Sanctions sanctions;
    private final CurrentUser currentUser;

    MyBansController(Sanctions sanctions, CurrentUser currentUser) {
        this.sanctions = sanctions;
        this.currentUser = currentUser;
    }

    @Operation(summary = "My app showed me that I'm banned from a room",
            description = "Members. It isn't in the next snapshots any more. The same answer when I'm not, or there's no such room.")
    @ApiResponse(responseCode = "204", description = "OK")
    @PutMapping("/api/me/bans/{room}/shown")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void banShown(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        sanctions.banShown(currentUser.member(google).getId(), room);
    }
}
