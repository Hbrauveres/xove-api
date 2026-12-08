package dev.hbrauveres.xove.auth;

import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Component;

/**
 * Runs right after Google confirms who the person is.
 * Saves or updates the user, marks whether "Is this you?" comes first (an account that already
 * existed), then sends them on: to {@code /signed-in} for Google's window, otherwise to the room
 * or to the request-access page.
 */
@Component
public class LoginSuccessHandler implements AuthenticationSuccessHandler {

    private final UserService userService;
    private final ConfirmMark confirmMark;

    public LoginSuccessHandler(UserService userService, ConfirmMark confirmMark) {
        this.userService = userService;
        this.confirmMark = confirmMark;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException {
        OidcUser google = (OidcUser) authentication.getPrincipal();
        boolean window = SignInReturn.take(request);

        if (!Boolean.TRUE.equals(google.getEmailVerified())) {
            new SecurityContextLogoutHandler().logout(request, response, authentication);
            response.sendRedirect(SignInReturn.after(window, null, "email-not-verified"));
            return;
        }

        boolean existed = userService.knows(google.getSubject(), google.getEmail());
        User user = userService.recordGoogleLogin(
                google.getSubject(), google.getEmail(), google.getFullName(), google.getPicture());
        confirmMark.signedIn(request.getSession(), existed);

        String to = user.getStatus() == UserStatus.MEMBER ? "/room" : "/request-access";
        response.sendRedirect(SignInReturn.after(window, to, null));
    }
}
