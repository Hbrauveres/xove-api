package dev.hbrauveres.xove.auth.app;

import dev.hbrauveres.xove.auth.AccountChooserResolver;
import dev.hbrauveres.xove.auth.SignInReturn;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * How a sign-in the desktop app started is told from the web's (workspace spec 0398): it starts with
 * {@code next=app} and the app's challenge, and the {@code state} Google brings back starts with
 * {@link #STATE}. Google's way back is one address for both.
 */
public class AppSignInStart extends OncePerRequestFilter {

    static final String CHALLENGE = "challenge";
    private static final String STATE = "app-";
    private static final String BACK = "/api/login/oauth2/code/";

    /** Whether this request belongs to a sign-in the app started, going to Google or coming back. */
    public static boolean isOurs(HttpServletRequest request) {
        if (isStart(request)) {
            return "app".equals(request.getParameter("next"));
        }
        if (!path(request).startsWith(BACK)) {
            // Its parameters stay unread: that would read an upload's whole body before its endpoint.
            return false;
        }
        String state = request.getParameter("state");
        return state != null && state.startsWith(STATE);
    }

    /** Without a challenge nobody could trade the code: refused before going to Google. */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (isStart(request) && !AppChallenge.isOne(request.getParameter(CHALLENGE))) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        chain.doFilter(request, response);
    }

    private static boolean isStart(HttpServletRequest request) {
        return path(request).startsWith(SignInReturn.START);
    }

    private static String path(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }

    /** The web's request to Google, with our mark in its {@code state}. */
    public static final class Resolver implements OAuth2AuthorizationRequestResolver {

        private final AccountChooserResolver web;

        public Resolver(ClientRegistrationRepository registrations, String baseUri) {
            this.web = new AccountChooserResolver(registrations, baseUri);
        }

        @Override
        public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
            return marked(web.resolve(request));
        }

        @Override
        public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String registrationId) {
            return marked(web.resolve(request, registrationId));
        }

        private static OAuth2AuthorizationRequest marked(OAuth2AuthorizationRequest google) {
            return google == null ? null
                    : OAuth2AuthorizationRequest.from(google).state(STATE + google.getState()).build();
        }
    }
}
