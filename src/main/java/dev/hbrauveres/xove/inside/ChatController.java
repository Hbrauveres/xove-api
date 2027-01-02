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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The chat of a room people create. Its messages arrive as events, and none can be read later. */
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
            String mark,
            @Schema(description = "Optional: the code of the message this one answers")
            String answers) {
    }

    record MyReaction(
            @Schema(description = "Exactly one emoji")
            String emoji,
            @Schema(description = "true adds it, false takes it away")
            Boolean on) {
    }

    record Typing(
            @Schema(description = "true while I write, again every few seconds; false when I stop without sending")
            Boolean on) {
    }

    @Operation(summary = "Write to everyone in a room",
            description = "With a seat in it. Whoever has a seat there now, me too, gets it as message.sent "
                    + "(GET /api/events?for=app). No app can read it later. 5 in 5 seconds for each person.")
    @ApiResponse(responseCode = "200", description = "Sent: the message's own code, and when")
    @ApiResponse(responseCode = "400", description = "A mark that isn't written as it should be")
    @ApiResponse(responseCode = "403", description = "I'm timed out in it: until says when it ends, and reason why")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "No seat in it")
    @ApiResponse(responseCode = "422", description = "A rule broken, or what it answers is gone; the detail says which")
    @ApiResponse(responseCode = "429", description = "Too many at once: Retry-After and retryAt say when again")
    @PostMapping("/api/rooms/{room}/messages")
    public Chat.Receipt say(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                            @RequestBody NewMessage message) {
        var me = currentUser.member(google);
        if (message.mark() != null && !MARK.matcher(message.mark()).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The mark isn't written as it should be.");
        }
        return chat.say(me, room, message.text(), message.mark(), message.answers());
    }

    @Operation(summary = "Add or take away my reaction to a message",
            description = "With a seat in its room. Everyone there gets all its reactions as message.reacted. "
                    + "Up to 20 different ones on a message. 20 times in 10 seconds for each person.")
    @ApiResponse(responseCode = "204", description = "Done, or already so")
    @ApiResponse(responseCode = "400", description = "It doesn't say whether to add it or take it away")
    @ApiResponse(responseCode = "403", description = "I'm timed out in it: until says when it ends, and reason why")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or a message that's deleted or no longer known")
    @ApiResponse(responseCode = "409", description = "No seat in it")
    @ApiResponse(responseCode = "422", description = "Not one emoji, or too many different ones; the detail says which")
    @ApiResponse(responseCode = "429", description = "Too many at once: Retry-After and retryAt say when again")
    @PutMapping("/api/rooms/{room}/messages/{message}/reactions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void react(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                      @PathVariable String message, @RequestBody MyReaction reaction) {
        var me = currentUser.member(google);
        chat.react(me, room, message, reaction.emoji(), said(reaction.on()));
    }

    @Operation(summary = "Say that I'm writing in a room, or stopped",
            description = "With a seat in it. Everyone else there is told with person.typing, each time. "
                    + "Sending a message needs no false after it. 10 times in 10 seconds for each person.")
    @ApiResponse(responseCode = "204", description = "Done")
    @ApiResponse(responseCode = "400", description = "It doesn't say which")
    @ApiResponse(responseCode = "403", description = "I'm timed out in it: until says when it ends, and reason why")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @ApiResponse(responseCode = "409", description = "No seat in it")
    @ApiResponse(responseCode = "429", description = "Too many at once: Retry-After and retryAt say when again")
    @PutMapping("/api/rooms/{room}/typing")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void typing(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                       @RequestBody Typing typing) {
        chat.typing(currentUser.member(google), room, said(typing.on()));
    }

    private static boolean said(Boolean on) {
        if (on == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Say whether it's on.");
        }
        return on;
    }

    @Operation(summary = "Delete a message",
            description = "With a seat in its room: mine; anyone's for its owner; a Member's for a Moderator. "
                    + "Everyone there is told with message.deleted.")
    @ApiResponse(responseCode = "204", description = "Deleted, or already so")
    @ApiResponse(responseCode = "403", description = "Without the CSRF token (Spring's error body), or my role doesn't allow it")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or a message no longer known")
    @ApiResponse(responseCode = "409", description = "No seat in it")
    @DeleteMapping("/api/rooms/{room}/messages/{message}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMessage(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                              @PathVariable String message) {
        chat.delete(currentUser.member(google), room, message);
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
