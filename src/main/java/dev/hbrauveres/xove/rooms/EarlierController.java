package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** What happened lately in my rooms, for Home's "Earlier". */
@RestController
public class EarlierController {

    private final Earlier earlier;
    private final CurrentUser currentUser;

    EarlierController(Earlier earlier, CurrentUser currentUser) {
        this.earlier = earlier;
        this.currentUser = currentUser;
    }

    @Operation(summary = "Who was live and who joined lately in my rooms, the newest first",
            description = "Members. 30 at a time, of the last 14 days, and of each room only since I came into it. "
                    + "Ask again when earlier.changed or members.changed comes.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "before isn't written as next was")
    @GetMapping("/api/earlier")
    public EarlierView earlier(@AuthenticationPrincipal OidcUser google,
            @Parameter(description = "The next of the page before; left out, the first page")
            @RequestParam(required = false) String before) {
        var me = currentUser.member(google);
        return earlier.seenBy(me, before == null ? null : Earlier.Mark.read(before).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "before isn't written as it should be.")));
    }
}
