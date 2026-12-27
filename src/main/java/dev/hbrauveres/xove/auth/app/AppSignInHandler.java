package dev.hbrauveres.xove.auth.app;

import dev.hbrauveres.xove.user.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

/**
 * What happens once Google answers a sign-in the desktop app started (workspace spec 0398). It does
 * for the account what {@code LoginSuccessHandler} does for the web's, but the browser gets a page
 * that opens the app with a one-time code, or with why it didn't work, and no session.
 */
@Component
public class AppSignInHandler implements AuthenticationSuccessHandler, AuthenticationFailureHandler {

    private static final Logger log = LoggerFactory.getLogger(AppSignInHandler.class);

    private final UserService users;
    private final PendingSignIns pending;
    private final AppSignIns signIns;
    private final AppSignInPage page;

    public AppSignInHandler(UserService users, PendingSignIns pending, AppSignIns signIns, AppSignInPage page) {
        this.users = users;
        this.pending = pending;
        this.signIns = signIns;
        this.page = page;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication who)
            throws IOException {
        OidcUser google = (OidcUser) who.getPrincipal();
        if (!Boolean.TRUE.equals(google.getEmailVerified())) {
            pending.drop(request);
            page.failed(response, "email-not-verified");
            return;
        }
        boolean known = users.knows(google.getSubject(), google.getEmail());
        users.recordGoogleLogin(google.getSubject(), google.getEmail(), google.getFullName(), google.getPicture());
        page.done(response, signIns.code(pending.complete(request, who), known));
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException e) throws IOException {
        log.warn("Google login from the app failed: {}", e.getMessage());
        pending.drop(request);
        page.failed(response, "login-failed");
    }
}
