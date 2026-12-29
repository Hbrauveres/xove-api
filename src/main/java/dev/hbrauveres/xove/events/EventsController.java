package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.auth.app.AppVisits;
import dev.hbrauveres.xove.user.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Each tab's event stream (workspace spec 0282): a snapshot, then every change it may hear. */
@RestController
public class EventsController {

    /** No timeout: the stream lasts as long as the tab, and the heartbeat keeps it open. */
    static final long NEVER = 0L;

    private final EventHub hub;
    private final CurrentUser currentUser;
    private final AppVisits appVisits;

    public EventsController(EventHub hub, CurrentUser currentUser, AppVisits appVisits) {
        this.hub = hub;
        this.currentUser = currentUser;
        this.appVisits = appVisits;
    }

    @Operation(summary = "My tab's events: a snapshot, then every change I may see (text/event-stream)",
            description = "Signed in. The contract: docs/events.md.")
    @ApiResponse(responseCode = "200", description = "The stream")
    @ApiResponse(responseCode = "429", description = "Five tabs already open")
    @GetMapping(path = "/api/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> events(@AuthenticationPrincipal OidcUser google, HttpSession session,
            @Parameter(description = "app: the desktop app's stream, with the rooms people create")
            @RequestParam(name = "for", required = false) String program) {
        User me = currentUser.from(google);
        SseEmitter emitter = new SseEmitter(NEVER);
        try {
            Tab tab = hub.open(me.getCode(), "app".equals(program) ? Program.APP : Program.WEB, new SseTabOutput(emitter));
            Runnable left = appVisits.opened(session);
            // Always the last one called, whatever ended the stream.
            emitter.onCompletion(() -> {
                left.run();
                hub.closed(tab);
            });
            emitter.onError(e -> hub.closed(tab));
            emitter.onTimeout(() -> hub.closed(tab));
        } catch (TooManyTabsException tooMany) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(emitter);
    }
}
