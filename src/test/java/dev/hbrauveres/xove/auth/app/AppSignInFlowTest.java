package dev.hbrauveres.xove.auth.app;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.auth.app.PretendGoogle.Account;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserStatus;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Signing in to the desktop app through the browser (workspace spec 0398), whole, on a running server
 * and with a pretend Google. Each test has its own people, clients and address.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = {"xove.admin-emails=admin@example.com", "xove.app-link=xove-test"})
class AppSignInFlowTest {

    static final PretendGoogle GOOGLE = new PretendGoogle();
    static final Pattern LINK = Pattern.compile("href=\"(xove-test://signed-in\\?[^\"]*)\"");
    static final Account ADMIN = new Account("sub-admin", "admin@example.com", "Admin", true);

    @DynamicPropertySource
    static void google(DynamicPropertyRegistry registry) {
        GOOGLE.settings(registry);
    }

    @Value("${local.server.port}")
    int port;

    @Autowired UserRepository users;
    @Autowired JdbcClient db;
    @Autowired AppVisits visits;
    @Autowired FindByIndexNameSessionRepository<? extends Session> sessions;

    final String secret = "secret-" + UUID.randomUUID() + UUID.randomUUID();
    final String address = UUID.randomUUID().toString();

    // The whole way, and what the app gets

    @Test
    void theAppGetsItsOwnSessionAndTheBrowserNone() {
        Account ana = someone();
        Browser browser = new Browser(port);
        Browser app = new Browser(port);

        HttpResponse<String> page = signIn(browser, ana);

        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("You're signed in to the app");
        assertThat(trade(app, codeOn(page)).statusCode()).isEqualTo(204);
        assertThat(app.get("/api/me").body()).contains(ana.email());
        assertThat(browser.cookies()).isEmpty();
        assertThat(browser.get("/api/me").statusCode()).isEqualTo(401);
    }

    @Test
    void anAdminIsAnAdminInTheApp() {
        Browser app = signedInApp(ADMIN);

        assertThat(app.get("/api/me").body()).contains("\"admin\":true");
        assertThat(app.get("/api/admin/members").statusCode()).isEqualTo(200);
        assertThat(signedInApp(someone()).get("/api/admin/members").statusCode()).isEqualTo(403);
    }

    @Test
    void anAccountThatExistedIsAskedIsThisYouAndANewOneIsnt() {
        Account ana = someone();

        assertThat(signedInApp(ana).get("/api/me").body()).contains("\"confirm\":false");
        assertThat(signedInApp(ana).get("/api/me").body()).contains("\"confirm\":true");
    }

    @Test
    void useAnotherAccountAsksGoogleForItsAccountChooser() {
        String toGoogle = start(new Browser(port), "&choose=1");

        assertThat(toGoogle).contains("prompt=select_account").contains("code_challenge=");
    }

    @Test
    void theAppsNewSessionEndsTheOneItHad() {
        Browser app = signedInApp(someone());
        String old = app.cookies().get("XOVE_SESSION");
        Account other = someone();

        trade(app, codeOn(signIn(new Browser(port), other)));

        assertThat(app.get("/api/me").body()).contains(other.email());
        assertThat(sessionExists(old)).isFalse();
    }

    // The web isn't affected

    @Test
    void whoeverIsSignedInToTheWebStays() {
        Account bruno = someone();
        Browser browser = signedInWeb(bruno);
        Map<String, String> before = browser.cookies();

        signIn(browser, someone());

        assertThat(browser.cookies()).isEqualTo(before);
        assertThat(browser.get("/api/me").body()).contains(bruno.email()).contains("\"confirm\":false");
        // The tab that was open goes on: its next change is taken.
        assertThat(browser.change("POST", "/api/me/confirm").statusCode()).isEqualTo(204);
    }

    @Test
    void aFailedSignInLeavesTheWebAsItWas() {
        Account bruno = someone();
        Browser browser = signedInWeb(bruno);
        Map<String, String> before = browser.cookies();

        refuse(browser, start(browser, ""));

        assertThat(browser.cookies()).isEqualTo(before);
        assertThat(browser.get("/api/me").body()).contains(bruno.email());
    }

    /** The id of a sign-in under way, put in place of a session's: even with someone in it, it opens nothing. */
    @Test
    void aSignInUnderWayIsNobodysSession() {
        Browser browser = new Browser(port);
        String toGoogle = start(browser, "");
        String pending = browser.cookies().get(PendingSignIns.COOKIE);
        back(browser, toGoogle, "code=" + GOOGLE.yes(someone(), toGoogle));
        assertThat(sessionIdExists(pending)).isTrue();

        String asSession = Base64.getEncoder().encodeToString(pending.getBytes(StandardCharsets.UTF_8));
        var answer = new Browser(port).get("/api/me", Map.of("Cookie", "XOVE_SESSION=" + asSession));

        assertThat(answer.statusCode()).isEqualTo(401);
    }

    @Test
    void signingOutOfTheAppLeavesTheBrowserIn() {
        Account ana = someone();
        Browser browser = signedInWeb(ana);
        Browser app = signedInApp(ana);
        app.get("/api/me");

        assertThat(app.change("POST", "/api/auth/logout").statusCode()).isEqualTo(204);

        assertThat(app.get("/api/me").statusCode()).isEqualTo(401);
        assertThat(browser.get("/api/me").statusCode()).isEqualTo(200);
    }

    @Test
    void removingAMemberEndsTheirAppTheirBrowserAndACodeUnderWay() {
        Account ana = someone();
        Browser browser = signedInWeb(ana);
        Browser app = signedInApp(ana);
        String code = codeOn(signIn(new Browser(port), ana));
        var user = users.findByGoogleSubject(ana.subject()).orElseThrow();
        user.changeStatus(UserStatus.MEMBER);
        users.saveAndFlush(user);
        Browser admin = signedInWeb(ADMIN);

        assertThat(admin.change("DELETE", "/api/admin/members/" + user.getCode()).statusCode()).isEqualTo(204);

        assertThat(app.get("/api/me").statusCode()).isEqualTo(401);
        assertThat(browser.get("/api/me").statusCode()).isEqualTo(401);
        assertThat(trade(new Browser(port), code).statusCode()).isEqualTo(400);
    }

    // Days away

    @Test
    void anAppLeftOpenIsNeverBackAfterDaysAwayAndABrowserIs() throws Exception {
        Account ana = someone();
        Browser app = signedInApp(ana);
        Browser web = signedInWeb(ana);

        try (var appStream = app.open("/api/events"); var webStream = web.open("/api/events")) {
            assertThat(appStream.read()).isNotNegative();
            assertThat(webStream.read()).isNotNegative();
            lastVisit(sessions, app, Duration.ofDays(4));
            lastVisit(sessions, web, Duration.ofDays(4));
            visits.renew();
        }

        assertThat(app.get("/api/me").body()).contains("\"confirm\":false");
        assertThat(web.get("/api/me").body()).contains("\"confirm\":true");
    }

    @Test
    void anAppClosedFor3DaysIsAskedAlsoWhenItsStreamOpensFirst() throws Exception {
        Browser app = signedInApp(someone());
        lastVisit(sessions, app, Duration.ofDays(3));

        try (var stream = app.open("/api/events")) {
            assertThat(stream.read()).isNotNegative();
        }

        assertThat(app.get("/api/me").body()).contains("\"confirm\":true");
    }

    private static <S extends Session> void lastVisit(FindByIndexNameSessionRepository<S> all, Browser client, Duration ago) {
        S session = all.findById(idOf(client.cookies().get("XOVE_SESSION")));
        session.setAttribute("xove.lastVisitAt", Instant.now().minus(ago));
        all.save(session);
    }

    // What doesn't work

    @Test
    void withoutAChallengeItNeverGoesToGoogle() {
        for (String wrong : new String[] {"", "&challenge=", "&challenge=short", "&challenge=" + "a".repeat(44)}) {
            var answer = new Browser(port).get("/api/oauth2/authorization/google?next=app" + wrong);
            assertThat(answer.statusCode()).as(wrong).isEqualTo(400);
        }
    }

    @Test
    void canceledAtGoogleComesBackToTheAppWithItsReason() {
        Browser browser = new Browser(port);

        HttpResponse<String> page = refuse(browser, start(browser, ""));

        assertThat(page.body()).contains("Sign-in was not completed").doesNotContain("code=");
        assertThat(linkOn(page)).isEqualTo("xove-test://signed-in?error=login-failed");
        assertThat(browser.cookies()).isEmpty();
    }

    @Test
    void anEmailGoogleHasntVerifiedIsTurnedAway() {
        Account ana = someone();
        HttpResponse<String> page = signIn(new Browser(port), new Account(ana.subject(), ana.email(), "Ana", false));

        assertThat(linkOn(page)).isEqualTo("xove-test://signed-in?error=email-not-verified");
        assertThat(users.findByGoogleSubject(ana.subject())).isEmpty();
    }

    @Test
    void anotherBrowserCantFinishIt() {
        String toGoogle = start(new Browser(port), "");

        HttpResponse<String> page = back(new Browser(port), toGoogle, "code=" + GOOGLE.yes(someone(), toGoogle));

        assertThat(linkOn(page)).endsWith("error=login-failed");
    }

    @Test
    void everyCodeThatDoesntWorkGetsTheSameAnswer() {
        String used = codeOn(signIn(new Browser(port), someone()));
        trade(new Browser(port), used);
        String stolen = codeOn(signIn(new Browser(port), someone()));
        Browser app = new Browser(port);

        var answers = List.of(
                trade(app, used), trade(app, "unknown"),
                app.post("/api/auth/app/session", "{\"code\":\"" + stolen + "\",\"secret\":\"theirs\"}", from()),
                // A wrong secret ended it: the right one comes too late.
                trade(app, stolen), app.post("/api/auth/app/session", "{}", from()));

        assertThat(answers).allMatch(a -> a.statusCode() == 400);
        assertThat(answers.stream().map(HttpResponse::body).distinct()).hasSize(1);
        assertThat(app.cookies()).doesNotContainKey("XOVE_SESSION");
    }

    @Test
    void after10FailedTriesTheAddressWaits() {
        Browser app = new Browser(port);
        for (int i = 0; i < 10; i++) {
            assertThat(trade(app, "wrong-" + i).statusCode()).isEqualTo(400);
        }
        String code = codeOn(signIn(new Browser(port), someone()));

        var refused = trade(app, code);

        assertThat(refused.statusCode()).isEqualTo(429);
        assertThat(Integer.parseInt(refused.headers().firstValue("Retry-After").orElseThrow())).isBetween(1, 60);
        // Nobody else waits, and the code wasn't spent.
        assertThat(app.post("/api/auth/app/session", body(code), Map.of("CF-Connecting-IP", "other-" + address)).statusCode())
                .isEqualTo(204);
    }

    @Test
    void thePageIsNeverKeptAndLoadsNothingFromElsewhere() {
        var headers = signIn(new Browser(port), someone()).headers();

        assertThat(headers.firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(headers.firstValue("Referrer-Policy")).contains("no-referrer");
        assertThat(headers.firstValue("Content-Security-Policy").orElseThrow())
                .contains("default-src 'none'", "frame-ancestors 'none'");
    }

    // The steps

    private static Account someone() {
        String id = UUID.randomUUID().toString();
        return new Account("sub-" + id, id + "@example.com", "Ana", true);
    }

    /** Leaves for Google; gives Google's address. */
    private String start(Browser browser, String more) {
        var answer = browser.get("/api/oauth2/authorization/google?next=app&challenge=" + AppChallenge.of(secret) + more);
        assertThat(answer.statusCode()).isEqualTo(302);
        return answer.headers().firstValue("Location").orElseThrow();
    }

    private HttpResponse<String> signIn(Browser browser, Account account) {
        String toGoogle = start(browser, "");
        return back(browser, toGoogle, "code=" + GOOGLE.yes(account, toGoogle));
    }

    private static HttpResponse<String> refuse(Browser browser, String toGoogle) {
        return back(browser, toGoogle, "error=access_denied");
    }

    private static HttpResponse<String> back(Browser browser, String toGoogle, String answer) {
        String state = PretendGoogle.query(toGoogle.substring(toGoogle.indexOf('?') + 1)).get("state");
        return browser.get("/api/login/oauth2/code/google?" + answer + "&state="
                + URLEncoder.encode(state, StandardCharsets.UTF_8));
    }

    private static String linkOn(HttpResponse<String> page) {
        Matcher link = LINK.matcher(page.body());
        assertThat(link.find()).as(page.body()).isTrue();
        return link.group(1);
    }

    private static String codeOn(HttpResponse<String> page) {
        assertThat(linkOn(page)).startsWith("xove-test://signed-in?code=");
        return linkOn(page).substring("xove-test://signed-in?code=".length());
    }

    private HttpResponse<String> trade(Browser app, String code) {
        return app.post("/api/auth/app/session", body(code), from());
    }

    private String body(String code) {
        return "{\"code\":\"" + code + "\",\"secret\":\"" + secret + "\"}";
    }

    private Map<String, String> from() {
        return Map.of("CF-Connecting-IP", address);
    }

    private Browser signedInApp(Account account) {
        Browser app = new Browser(port);
        assertThat(trade(app, codeOn(signIn(new Browser(port), account))).statusCode()).isEqualTo(204);
        return app;
    }

    /** Signed in to the web, past "Is this you?", as with an open tab. */
    private Browser signedInWeb(Account account) {
        Browser browser = new Browser(port);
        String toGoogle = browser.get("/api/oauth2/authorization/google?next=signed-in").headers()
                .firstValue("Location").orElseThrow();
        back(browser, toGoogle, "code=" + GOOGLE.yes(account, toGoogle));
        assertThat(browser.get("/api/me").statusCode()).isEqualTo(200);
        browser.change("POST", "/api/me/confirm");
        browser.get("/api/me");
        return browser;
    }

    private boolean sessionExists(String cookie) {
        return sessionIdExists(idOf(cookie));
    }

    private static String idOf(String cookie) {
        return new String(Base64.getDecoder().decode(cookie), StandardCharsets.UTF_8);
    }

    private boolean sessionIdExists(String id) {
        return db.sql("select count(*) from spring_session where session_id = ?").param(id).query(Integer.class).single() > 0;
    }
}
