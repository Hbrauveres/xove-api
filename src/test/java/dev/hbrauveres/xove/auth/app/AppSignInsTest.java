package dev.hbrauveres.xove.auth.app;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/** The one-time codes, on the real database (workspace spec 0398). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AppSignInsTest {

    @Autowired JdbcClient db;
    @Autowired PendingSignIns pending;

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-27T20:00:00Z"));
    final String who = "sub-" + UUID.randomUUID();

    AppSignIns signIns() {
        return new AppSignIns(db, pending, clock);
    }

    @Test
    void aCodeGivesWhoSignedInOnce() {
        String code = signIns().code(signedIn("secret"), true);

        var trade = signIns().trade(code, "secret").orElseThrow();

        assertThat(trade.who().getName()).isEqualTo(who);
        assertThat(trade.known()).isTrue();
        assertThat(signIns().trade(code, "secret")).isEmpty();
    }

    @Test
    void itLastsAMinute() {
        String inTime = signIns().code(signedIn("secret"), false);
        clock.advance(Duration.ofSeconds(59));
        assertThat(signIns().trade(inTime, "secret")).isPresent();

        String late = signIns().code(signedIn("secret"), false);
        clock.advance(Duration.ofSeconds(60));
        assertThat(signIns().trade(late, "secret")).isEmpty();
    }

    @Test
    void aWrongSecretEndsIt() {
        String code = signIns().code(signedIn("secret"), false);

        assertThat(signIns().trade(code, "another")).isEmpty();
        assertThat(signIns().trade(code, "secret")).isEmpty();
    }

    @Test
    void ofManyAtOnceOnlyOneGetsIt() throws Exception {
        String code = signIns().code(signedIn("secret"), false);
        AppSignIns signIns = signIns();

        try (var threads = Executors.newFixedThreadPool(8)) {
            Callable<Boolean> trade = () -> signIns.trade(code, "secret").isPresent();
            long got = 0;
            for (var each : threads.invokeAll(Stream.generate(() -> trade).limit(8).toList())) {
                got += each.get() ? 1 : 0;
            }
            assertThat(got).isEqualTo(1);
        }
    }

    @Test
    void theCodeItselfIsNeverKept() {
        String code = signIns().code(signedIn("secret"), false);

        assertThat(db.sql("select count(*) from app_sign_ins where code_hash = ? or challenge = ?")
                .params(code, "secret").query(Integer.class).single()).isZero();
        assertThat(signIns().trade(code, "secret")).isPresent();
    }

    /** A sign-in that came back from Google with this person. */
    private PendingSignIns.Pending signedIn(String secret) {
        var start = new MockHttpServletRequest();
        start.setParameter("challenge", AppChallenge.of(secret));
        var left = new MockHttpServletResponse();
        pending.saveAuthorizationRequest(OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://google.example").clientId("xove").state("app-1").build(), start, left);
        var back = new MockHttpServletRequest();
        back.setCookies(new Cookie(PendingSignIns.COOKIE, left.getCookie(PendingSignIns.COOKIE).getValue()));
        back.setParameter("state", "app-1");
        assertThat(pending.removeAuthorizationRequest(back, new MockHttpServletResponse())).isNotNull();
        return pending.complete(back, new TestingAuthenticationToken(who, null));
    }
}
