package dev.hbrauveres.xove.admin;

import dev.hbrauveres.xove.access.AccessRequestView;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.access.MemberView;
import dev.hbrauveres.xove.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.*;

/** Everything under /api/admin requires ROLE_ADMIN (see SecurityConfig). */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AccessService accessService;
    private final CurrentUser currentUser;

    public AdminController(AccessService accessService, CurrentUser currentUser) {
        this.accessService = accessService;
        this.currentUser = currentUser;
    }

    @Operation(summary = "The requests waiting for a decision", description = "Admins.")
    @GetMapping("/access-requests")
    public List<AccessRequestView> pendingRequests(@AuthenticationPrincipal OidcUser google) {
        return accessService.pendingRequests(currentUser.from(google));
    }

    @Operation(summary = "Approve the person's request (by their code): they become a member", description = "Admins.")
    @ApiResponse(responseCode = "404", description = "No such request")
    @ApiResponse(responseCode = "409", description = "The request was already decided")
    @PostMapping("/access-requests/{code}/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void approve(@PathVariable String code, @AuthenticationPrincipal OidcUser google) {
        accessService.approve(code, currentUser.from(google));
    }

    @Operation(summary = "Decline the person's request (by their code): they may ask again", description = "Admins.")
    @ApiResponse(responseCode = "404", description = "No such request")
    @ApiResponse(responseCode = "409", description = "The request was already decided")
    @PostMapping("/access-requests/{code}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decline(@PathVariable String code, @AuthenticationPrincipal OidcUser google) {
        accessService.decline(code, currentUser.from(google));
    }

    @Operation(summary = "The members", description = "Admins.")
    @GetMapping("/members")
    public List<MemberView> members(@AuthenticationPrincipal OidcUser google) {
        return accessService.members(currentUser.from(google));
    }

    @Operation(summary = "Remove a member (by their code) and end all their sessions", description = "Admins.")
    @ApiResponse(responseCode = "404", description = "No such user")
    @ApiResponse(responseCode = "409", description = "An admin can't be removed here")
    @DeleteMapping("/members/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@PathVariable String code, @AuthenticationPrincipal OidcUser google) {
        accessService.removeMember(code, currentUser.from(google));
    }
}
