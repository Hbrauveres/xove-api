package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** The rooms I share with someone, for their profile's page. */
@RestController
public class SharedRoomsController {

    private final RoomService rooms;
    private final CurrentUser currentUser;

    SharedRoomsController(RoomService rooms, CurrentUser currentUser) {
        this.rooms = rooms;
        this.currentUser = currentUser;
    }

    @Operation(summary = "The rooms I share with someone, with their role in each",
            description = "Members. Only rooms I'm in too, in the order of my own; with my own code, all of mine. Nothing "
                    + "says whether they have others.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "No one has this code")
    @GetMapping("/api/people/{code}/rooms")
    public List<SharedRoom> shared(@AuthenticationPrincipal OidcUser google, @PathVariable String code) {
        return rooms.sharedWith(currentUser.member(google), code);
    }
}
