package dev.hbrauveres.xove.comment;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Comments on members' profiles (workspace spec 0283). Members only. */
@RestController
public class CommentController {

    private final CommentService comments;
    private final CurrentUser currentUser;
    private final UserService userService;

    public CommentController(CommentService comments, CurrentUser currentUser, UserService userService) {
        this.comments = comments;
        this.currentUser = currentUser;
        this.userService = userService;
    }

    @Operation(summary = "A member's profile comments, oldest first, replies under theirs",
            description = "Members. None, with on false, when the owner turned them off.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "No one has this code")
    @GetMapping("/api/people/{code}/comments")
    public CommentsView list(@AuthenticationPrincipal OidcUser google, @PathVariable String code) {
        User me = currentUser.member(google);
        return comments.commentsOn(code, me, userService.isAdmin(me));
    }

    @Operation(summary = "Leave a comment (1 to 500 characters), or a reply to one",
            description = "Members. A reply to a reply goes under the first comment of its thread.")
    @ApiResponse(responseCode = "200", description = "OK: the comments now")
    @ApiResponse(responseCode = "404", description = "No one has this code")
    @ApiResponse(responseCode = "409", description = "Comments are off on this profile")
    @ApiResponse(responseCode = "422", description = "A rule broken; the detail says which")
    @PostMapping("/api/people/{code}/comments")
    public CommentsView add(@AuthenticationPrincipal OidcUser google, @PathVariable String code,
                            @RequestBody NewComment comment) {
        User me = currentUser.member(google);
        return comments.add(code, me, userService.isAdmin(me), comment);
    }

    @Operation(summary = "Delete a comment and its replies",
            description = "Its author, the profile's owner or an admin.")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @ApiResponse(responseCode = "403", description = "Not its author, the profile's owner or an admin")
    @ApiResponse(responseCode = "404", description = "No such comment")
    @DeleteMapping("/api/comments/{code}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal OidcUser google, @PathVariable String code) {
        User me = currentUser.member(google);
        comments.delete(code, me, userService.isAdmin(me));
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Turn my profile's comments off (hidden, kept) or on", description = "Members.")
    @PutMapping("/api/me/comments")
    public CommentsView turn(@AuthenticationPrincipal OidcUser google, @RequestBody CommentsSwitch turn) {
        return comments.turn(currentUser.member(google), turn.on());
    }

    @ExceptionHandler({CommentService.NoSuchProfile.class, CommentService.NoSuchComment.class})
    ProblemDetail notFound(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(CommentService.CommentsOff.class)
    ProblemDetail off(CommentService.CommentsOff ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(CommentService.NotYours.class)
    ProblemDetail notYours(CommentService.NotYours ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.getMessage());
    }

    @ExceptionHandler(NameRules.RuleBroken.class)
    ProblemDetail ruleBroken(NameRules.RuleBroken ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, ex.getMessage());
    }
}
