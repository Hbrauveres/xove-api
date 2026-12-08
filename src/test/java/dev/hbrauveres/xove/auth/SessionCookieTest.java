package dev.hbrauveres.xove.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The session cookie as a browser gets it, on a real server (MockMvc leaves Spring Session's filter
 * out): it lasts as long as the session, each visit renews it, and signing out clears it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class SessionCookieTest {

    private static final String THIRTY_DAYS = "Max-Age=2592000";

    @Value("${local.server.port}")
    int port;

    @Value("${server.servlet.session.timeout}")
    Duration timeout;

    @Test
    void aNewSessionsCookieLasts30DaysAndKeepsItsProtections() throws Exception {
        var cookie = sessionCookie(startASession()).orElseThrow();

        assertThat(cookie).contains(THIRTY_DAYS, "Expires=", "HttpOnly", "Secure", "SameSite=Lax");
        // The browser forgets it when the server forgets the session.
        assertThat(cookie).contains("Max-Age=" + timeout.toSeconds());
    }

    @Test
    void eachVisitRenewsTheSameSessionFor30Days() throws Exception {
        var session = valueOf(sessionCookie(startASession()).orElseThrow());

        var renewed = sessionCookie(send("GET", "/api/health", session, null)).orElseThrow();

        assertThat(valueOf(renewed)).isEqualTo(session);
        assertThat(renewed).contains(THIRTY_DAYS, "HttpOnly", "Secure", "SameSite=Lax");
    }

    @Test
    void noSessionOrAnUnknownOneGetsNoCookie() throws Exception {
        assertThat(sessionCookie(send("GET", "/api/health", null, null))).isEmpty();
        assertThat(sessionCookie(send("GET", "/api/health", "XOVE_SESSION=bm90LWEtc2Vzc2lvbg", null))).isEmpty();
    }

    @Test
    void signingOutClearsTheCookieAndEndsTheSession() throws Exception {
        var session = valueOf(sessionCookie(startASession()).orElseThrow());
        var csrf = cookie(send("GET", "/api/me", session, null), "XSRF-TOKEN").orElseThrow();
        var token = valueOf(csrf).substring("XSRF-TOKEN=".length());

        var out = send("POST", "/api/auth/logout", session + "; " + valueOf(csrf), token);

        assertThat(out.statusCode()).isEqualTo(204);
        // Renewed on the way in, cleared on the way out: the clearing comes last, so the browser drops it.
        assertThat(sessionCookies(out)).hasSize(2);
        assertThat(sessionCookies(out).getFirst()).contains(THIRTY_DAYS);
        assertThat(sessionCookie(out).orElseThrow()).contains("Max-Age=0");
        assertThat(sessionCookie(send("GET", "/api/health", session, null))).isEmpty();
    }

    /** Starting a Google sign-in opens a session, as signing in does. */
    private HttpResponse<String> startASession() throws Exception {
        return send("GET", "/api/oauth2/authorization/google", null, null);
    }

    /** The last XOVE_SESSION the answer sets: the one a browser keeps. */
    private static Optional<String> sessionCookie(HttpResponse<String> response) {
        return cookie(response, "XOVE_SESSION");
    }

    private static List<String> sessionCookies(HttpResponse<String> response) {
        return cookies(response, "XOVE_SESSION");
    }

    private static Optional<String> cookie(HttpResponse<String> response, String name) {
        List<String> set = cookies(response, name);
        return set.isEmpty() ? Optional.empty() : Optional.of(set.getLast());
    }

    private static List<String> cookies(HttpResponse<String> response, String name) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith(name + "="))
                .toList();
    }

    private static String valueOf(String setCookie) {
        return setCookie.split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, String cookies, String csrf) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (cookies != null) request.header("Cookie", cookies);
        if (csrf != null) request.header("X-XSRF-TOKEN", csrf);
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
