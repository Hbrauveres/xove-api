package dev.hbrauveres.xove.auth;

import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MeController {

    private final CurrentUser currentUser;
    private final UserService userService;
    private final ConfirmMark confirmMark;

    public MeController(CurrentUser currentUser, UserService userService, ConfirmMark confirmMark) {
        this.currentUser = currentUser;
        this.userService = userService;
        this.confirmMark = confirmMark;
    }

    /**
     * Who is signed in. Signed-out requests never get here: security answers 401. Each call is a
     * visit: after 3 days or more away, {@code confirm} asks "Is this you?" first.
     */
    @Operation(summary = "Who is signed in; also sets the XSRF-TOKEN cookie", description = "Signed in.")
    @GetMapping("/api/me")
    public MeResponse me(@AuthenticationPrincipal OidcUser google, CsrfToken csrf, HttpSession session) {
        csrf.getToken(); // makes Spring send the XSRF-TOKEN cookie the frontend needs for POSTs

        User user = currentUser.from(google);
        return MeResponse.from(user, userService.isAdmin(user), confirmMark.visit(session));
    }

    /** "Continue as …" on "Is this you?": going in, until the next sign-in or long absence. */
    @Operation(summary = "It's me: go in without asking \"Is this you?\"", description = "Signed in.")
    @ApiResponse(responseCode = "204", description = "Done")
    @PostMapping("/api/me/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@AuthenticationPrincipal OidcUser google, HttpSession session) {
        currentUser.from(google);
        confirmMark.clear(session);
    }
}
