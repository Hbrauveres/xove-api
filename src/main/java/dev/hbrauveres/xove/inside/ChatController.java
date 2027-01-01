package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.user.NameRules;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The chat of a room people create. Its messages arrive as events, and are kept nowhere. */
@RestController
public class ChatController {

    private static final Pattern MARK = Pattern.compile("[A-Za-z0-9_-]{8,43}");

    private final Chat chat;
    private final CurrentUser currentUser;

    ChatController(Chat chat, CurrentUser currentUser) {
        this.chat = chat;
        this.currentUser = currentUser;
    }

    record NewMessage(
            @Schema(description = "1 to 500 characters, in up to 10 lines")
            String text,
            @Schema(description = "Optional: my app's own random word for this message, 8 to 43 letters, digits, - or _. "
                    + "My apps get it back with the message; sent again within a minute, it's the same message")
            String mark) {
    }

    @Operation(summary = "Write to everyone in a room",
            description = "With a seat in it. Whoever has a seat there now, me too, gets it as message.sent "
                    + "(GET /api/events?for=app). It's kept nowhere. 5 in 5 seconds for each person.")
    @ApiResponse(responseCode = "200", description = "Sent: the message's own code, and when")
    @ApiResponse(responseCode = "400", description = "A mark that isn't written as it should be")
    @ApiResponse(responseCode = "403", description = "I'm timed out in it: until says when it ends, and reason why")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "No seat in it")
    @ApiResponse(responseCode = "422", description = "A rule broken; the detail says which")
    @ApiResponse(responseCode = "429", description = "Too many at once: Retry-After and retryAt say when again")
    @PostMapping("/api/rooms/{room}/messages")
    public Chat.Receipt say(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                            @RequestBody NewMessage message) {
        var me = currentUser.member(google);
        if (message.mark() != null && !MARK.matcher(message.mark()).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The mark isn't written as it should be.");
        }
        return chat.say(me, room, message.text(), message.mark());
    }

    @ExceptionHandler(NameRules.RuleBroken.class)
    ProblemDetail ruleBroken(NameRules.RuleBroken ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, ex.getMessage());
    }

    @ExceptionHandler(TooFastException.class)
    ResponseEntity<ProblemDetail> tooFast(TooFastException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
        problem.setProperty("retryAt", ex.retryAt());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(ex.seconds())).body(problem);
    }
}
