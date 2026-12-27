package dev.hbrauveres.xove.auth.app;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

/**
 * A sign-in the desktop app started, from the moment the browser leaves for Google until the app
 * trades its code (workspace spec 0398, ADR-0158). It lives where the sessions do, but it isn't the
 * browser's: who is signed in there never changes. The browser holds its id in a cookie of its own, for
 * the way back from Google. It signs nobody in: who signed in is under {@link #WHO}, which nothing
 * else reads. It's indexed by Google's id, so removing a member ends it with their sessions.
 */
@Component
public class PendingSignIns implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    static final String COOKIE = "XOVE_APP_SIGN_IN";
    private static final String PATH = "/api/login/oauth2/code";
    /** How long a person may take at Google. */
    static final Duration AT_GOOGLE = Duration.ofMinutes(10);
    /** After Google: longer than a code lives, so the code is what runs out. */
    private static final Duration AFTER_GOOGLE = AppSignIns.LIFE.multipliedBy(2);

    private static final String REQUEST = "xove.app.request";
    private static final String CHALLENGE = "xove.app.challenge";
    private static final String WHO = "xove.app.who";
    /** On the request coming back from Google: the pending sign-in it's for. */
    private static final String CURRENT = PendingSignIns.class.getName();

    private final Sessions<?> sessions;

    public PendingSignIns(FindByIndexNameSessionRepository<? extends Session> sessions) {
        this.sessions = new Sessions<>(sessions);
    }

    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest google, HttpServletRequest request,
                                         HttpServletResponse response) {
        if (google == null) {
            return;
        }
        setCookie(response, sessions.start(google, request.getParameter(AppSignInStart.CHALLENGE)), AT_GOOGLE);
    }

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        return cookie(request)
                .flatMap(sessions::find)
                .map(s -> s.<OAuth2AuthorizationRequest>getAttribute(REQUEST))
                .filter(google -> google.getState().equals(request.getParameter("state")))
                .orElse(null);
    }

    /** Back from Google: the pending sign-in is used once, and this request is the one that has it. */
    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
                                                                 HttpServletResponse response) {
        OAuth2AuthorizationRequest google = loadAuthorizationRequest(request);
        if (google != null) {
            String id = cookie(request).orElseThrow();
            sessions.answered(id);
            request.setAttribute(CURRENT, id);
            setCookie(response, "", Duration.ZERO);
        }
        return google;
    }

    /** Google said who it is. Gives the sign-in's id and its challenge, for a code to be made. */
    Pending complete(HttpServletRequest request, Authentication who) {
        String id = (String) request.getAttribute(CURRENT);
        if (who instanceof AbstractAuthenticationToken token) {
            // They hold the id of the browser's own session, which the app's must not carry.
            token.setDetails(null);
        }
        return new Pending(id, sessions.complete(id, who));
    }

    /** It ended without anyone signing in. */
    void drop(HttpServletRequest request) {
        if (request.getAttribute(CURRENT) instanceof String id) {
            sessions.delete(id);
        }
    }

    /** Who signed in, once: it's gone after. Empty when it ran out, or the member was removed. */
    Optional<Authentication> take(String id) {
        Optional<Authentication> who = sessions.find(id).map(s -> s.getAttribute(WHO));
        sessions.delete(id);
        return who;
    }

    record Pending(String id, String challenge) {
    }

    private static Optional<String> cookie(HttpServletRequest request) {
        return Optional.ofNullable(WebUtils.getCookie(request, COOKIE)).map(Cookie::getValue);
    }

    private static void setCookie(HttpServletResponse response, String value, Duration life) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, value)
                .path(PATH).maxAge(life).httpOnly(true).secure(true).sameSite("Lax").build().toString());
    }

    /** Spring Session's repository, whose sessions have a type only it knows. */
    private record Sessions<S extends Session>(FindByIndexNameSessionRepository<S> all) {

        String start(OAuth2AuthorizationRequest google, String challenge) {
            S session = all.createSession();
            session.setMaxInactiveInterval(AT_GOOGLE);
            session.setAttribute(REQUEST, google);
            session.setAttribute(CHALLENGE, challenge);
            all.save(session);
            return session.getId();
        }

        /** Only a pending sign-in: the id of any other session finds nothing. */
        Optional<S> find(String id) {
            return Optional.ofNullable(all.findById(id)).filter(s -> s.getAttribute(CHALLENGE) != null);
        }

        void answered(String id) {
            find(id).ifPresent(session -> {
                session.removeAttribute(REQUEST);
                all.save(session);
            });
        }

        String complete(String id, Authentication who) {
            S session = find(id).orElseThrow(() -> new IllegalStateException("the pending sign-in ran out"));
            // Counted from now: until here it held when the person left for Google.
            session.setLastAccessedTime(Instant.now());
            session.setMaxInactiveInterval(AFTER_GOOGLE);
            session.setAttribute(WHO, who);
            session.setAttribute(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, who.getName());
            all.save(session);
            return session.getAttribute(CHALLENGE);
        }

        void delete(String id) {
            all.deleteById(id);
        }
    }
}
