package dev.hbrauveres.xove.auth.app;

import dev.hbrauveres.xove.auth.ConfirmMark;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The desktop app's half of a sign-in made in the browser (workspace spec 0398, ADR-0158). */
@RestController
public class AppSignInController {

    private final AppSignIns signIns;
    private final AppTradeLimit limit;
    private final ConfirmMark confirmMark;
    private final Clock clock;
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    AppSignInController(AppSignIns signIns, AppTradeLimit limit, ConfirmMark confirmMark, Clock clock) {
        this.signIns = signIns;
        this.limit = limit;
        this.confirmMark = confirmMark;
        this.clock = clock;
    }

    /** @param code from the link the browser opened; @param secret what the challenge was made from */
    public record AppSignIn(String code, String secret) {
    }

    /**
     * Called signed out and without a CSRF token: only the app has the secret. The session is the kind
     * a Google sign-in gives, with the same person and rights inside, so nothing else tells them apart
     * but "Is this you?" ({@link ConfirmMark}). One the app already had ends.
     */
    @Operation(summary = "Trade the code from the browser and the app's secret for the app's own session",
            description = "Anyone. The code works once, for a minute.")
    @ApiResponse(responseCode = "204", description = "Signed in: the XOVE_SESSION cookie")
    @ApiResponse(responseCode = "400", description = "Used, too old, unknown, or not this app's: start again")
    @ApiResponse(responseCode = "429", description = "10 failed tries in a minute; Retry-After says when")
    @PostMapping("/api/auth/app/session")
    public ResponseEntity<ProblemDetail> trade(@RequestBody AppSignIn body, HttpServletRequest request,
                                               HttpServletResponse response) {
        String address = addressOf(request);
        Optional<Instant> next = limit.next(address);
        if (next.isPresent()) {
            long seconds = Math.max(1, Duration.between(clock.instant(), next.get()).toSeconds());
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
                    .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                            "Too many tries. Try again in a moment."));
        }
        Optional<AppSignIns.Trade> trade = signIns.trade(body.code(), body.secret());
        if (trade.isEmpty()) {
            limit.take(address);
            return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                    "This sign-in is no longer valid. Start again."));
        }
        signIn(trade.get(), request, response);
        return ResponseEntity.noContent().build();
    }

    private void signIn(AppSignIns.Trade trade, HttpServletRequest request, HttpServletResponse response) {
        HttpSession before = request.getSession(false);
        if (before != null) {
            before.invalidate();
        }
        HttpSession session = request.getSession();
        confirmMark.appSignedIn(session, trade.known());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(trade.who());
        contexts.saveContext(context, request, response);
    }

    /**
     * The visitor's address. Cloudflare is in front of the servers and sends it along; the request's own
     * would be Cloudflare's, shared by many people. Someone going around it can lie, and only avoids the limit.
     */
    private static String addressOf(HttpServletRequest request) {
        String visitor = request.getHeader("CF-Connecting-IP");
        return visitor == null ? request.getRemoteAddr() : visitor;
    }
}
