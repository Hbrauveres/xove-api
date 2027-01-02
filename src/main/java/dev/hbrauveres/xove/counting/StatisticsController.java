package dev.hbrauveres.xove.counting;

import dev.hbrauveres.xove.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** What someone did in the rooms people create, for their profile's page. */
@RestController
public class StatisticsController {

    private final Statistics statistics;
    private final CurrentUser currentUser;

    StatisticsController(Statistics statistics, CurrentUser currentUser) {
        this.statistics = statistics;
        this.currentUser = currentUser;
    }

    @Operation(summary = "What someone did in the rooms: hours, streams, messages and achievements",
            description = "Members: my own, or of someone I share a room with now. Only totals, up to a minute late; "
                    + "whatever is time is in seconds. Every achievement is there, earned or not.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "204", description = "Nothing to show me; it doesn't say why")
    @ApiResponse(responseCode = "404", description = "No one has this code")
    @GetMapping("/api/people/{code}/statistics")
    public ResponseEntity<StatisticsView> statistics(@AuthenticationPrincipal OidcUser google, @PathVariable String code) {
        return statistics.of(currentUser.member(google), code).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
