package dev.hbrauveres.xove.auth.app;

import dev.hbrauveres.xove.auth.ConfirmMark;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The desktop app's half of a sign-in made in the browser (workspace spec 0398, ADR-0158). */
@RestController
public class AppSignInController {

    private static final String NOT_VALID = "This sign-in is no longer valid. Start again.";
    /** An address, in either version of IP, and nothing longer. */
    private static final Pattern ADDRESS = Pattern.compile("[0-9a-fA-F:.]{2,45}");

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
     * Called signed out and without a CSRF token. Another site can't send it from a person's browser: it
     * takes only JSON, which a browser won't send to another site unless that site allows it. The session is the kind
     * a Google sign-in gives, with the same person and rights inside, so nothing else tells them apart
     * but "Is this you?" ({@link ConfirmMark}). One the app already had ends.
     */
    @Operation(summary = "Trade the code from the browser and the app's secret for the app's own session",
            description = "Anyone. The code works once, for a minute.")
    @ApiResponse(responseCode = "204", description = "Signed in: the XOVE_SESSION cookie")
    @ApiResponse(responseCode = "400", description = "Used, too old, unknown, or not this app's: start again")
    @ApiResponse(responseCode = "429", description = "10 failed tries in a minute; Retry-After says when")
    @PostMapping(path = "/api/auth/app/session", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void trade(@RequestBody AppSignIn body, HttpServletRequest request, HttpServletResponse response) {
        String address = addressOf(request);
        limit.next(address).ifPresent(next -> {
            long seconds = Math.max(1, Duration.between(clock.instant(), next).toSeconds());
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many tries. Try again in a moment.");
        });
        AppSignIns.Trade trade = signIns.trade(body.code(), body.secret()).orElseThrow(() -> {
            limit.take(address);
            return new ResponseStatusException(HttpStatus.BAD_REQUEST, NOT_VALID);
        });
        signIn(trade, request, response);
    }

    /** What isn't even JSON hears the same as any code that doesn't work. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadable(HttpServletRequest request) {
        limit.take(addressOf(request));
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, NOT_VALID);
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
     * would be Cloudflare's, shared by many people.
     */
    private static String addressOf(HttpServletRequest request) {
        String visitor = request.getHeader("CF-Connecting-IP");
        return visitor != null && ADDRESS.matcher(visitor).matches() ? visitor : request.getRemoteAddr();
    }
}
