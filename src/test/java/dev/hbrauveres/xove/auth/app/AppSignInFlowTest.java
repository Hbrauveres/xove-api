package dev.hbrauveres.xove.auth.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.auth.app.PretendGoogle.Account;
import dev.hbrauveres.xove.events.EventHub;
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
    @Autowired EventHub hub;
    @Autowired FindByIndexNameSessionRepository<? extends Session> sessions;

    final String secret = "secret-" + UUID.randomUUID() + UUID.randomUUID();
    final String address = "2001:db8::" + UUID.randomUUID().toString().substring(9, 18).replace('-', ':');

    // The whole way, and what the app gets

    @Test
    void theAppGetsItsOwnSessionAndTheBrowserNone() {
        Account ana = someone();
        Browser browser = new Browser(port);
        Browser app = new Browser(port);

        HttpResponse<String> answer = signIn(browser, ana);

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("You&#39;re signed in to the app", ">Continue to Xovê<", "data-look=\"done\"");
        assertThat(trade(app, codeOn(answer)).statusCode()).isEqualTo(204);
        assertThat(app.get("/api/me").body()).contains(ana.email());
        assertThat(browser.cookies()).isEmpty();
        assertThat(browser.get("/api/me").statusCode()).isEqualTo(401);
    }

    @Test
    void aPersonMayTakeTheirTimeAtGoogle() {
        Account ana = someone();
        Browser browser = new Browser(port);
        String toGoogle = start(browser, "");
        startedAgo(sessions, browser.cookies().get(PendingSignIns.COOKIE), Duration.ofMinutes(9));

        HttpResponse<String> answer = back(browser, toGoogle, "code=" + GOOGLE.yes(ana, toGoogle));

        assertThat(trade(new Browser(port), codeOn(answer)).statusCode()).isEqualTo(204);
    }

    private static <S extends Session> void startedAgo(FindByIndexNameSessionRepository<S> all, String id, Duration ago) {
        S session = all.findById(id);
        session.setLastAccessedTime(Instant.now().minus(ago));
        all.save(session);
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
    void anAppThatClosedIsNoLongerThere() throws Exception {
        Browser app = signedInApp(someone());
        try (var stream = app.open("/api/events")) {
            assertThat(stream.read()).isNotNegative();
        }

        // The API hears that a stream ended when it next writes to it.
        await().untilAsserted(() -> {
            hub.resync();
            lastVisit(sessions, app, Duration.ofDays(4));
            visits.renew();
            assertThat(lastVisitOf(app)).isBefore(Instant.now().minus(Duration.ofDays(3)));
        });
        assertThat(app.get("/api/me").body()).contains("\"confirm\":true");
    }

    private Instant lastVisitOf(Browser client) {
        return sessions.findById(idOf(client.cookies().get("XOVE_SESSION"))).getAttribute("xove.lastVisitAt");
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
    void onlyTheBrowsersOwnStepsAreTaken() {
        Browser browser = new Browser(port);
        String start = "/api/oauth2/authorization/google?next=app&challenge=" + AppChallenge.of(secret);

        assertThat(browser.post(start, "{}", Map.of()).statusCode()).isEqualTo(403);
        assertThat(browser.cookies()).doesNotContainKey(PendingSignIns.COOKIE);
    }

    @Test
    void canceledAtGoogleComesBackToTheAppWithItsReason() {
        Browser browser = new Browser(port);

        String toGoogle = start(browser, "");
        String pending = browser.cookies().get(PendingSignIns.COOKIE);

        HttpResponse<String> answer = refuse(browser, toGoogle);

        assertThat(sessionIdExists(pending)).isFalse();
        assertThat(answer.body()).contains("Sign-in was not completed", ">Go back to Xovê<", "data-look=\"failed\"")
                .doesNotContain("code=");
        assertThat(linkOn(answer)).isEqualTo("xove-test://signed-in?error=login-failed");
        assertThat(browser.cookies()).isEmpty();
    }

    @Test
    void anEmailGoogleHasntVerifiedIsTurnedAway() {
        Account ana = someone();
        Browser browser = new Browser(port);
        String toGoogle = start(browser, "");
        String pending = browser.cookies().get(PendingSignIns.COOKIE);

        HttpResponse<String> answer = back(browser, toGoogle,
                "code=" + GOOGLE.yes(new Account(ana.subject(), ana.email(), "Ana", false), toGoogle));

        assertThat(sessionIdExists(pending)).isFalse();

        assertThat(linkOn(answer)).isEqualTo("xove-test://signed-in?error=email-not-verified");
        assertThat(users.findByGoogleSubject(ana.subject())).isEmpty();
    }

    @Test
    void anotherBrowserCantFinishIt() {
        String toGoogle = start(new Browser(port), "");

        HttpResponse<String> answer = back(new Browser(port), toGoogle, "code=" + GOOGLE.yes(someone(), toGoogle));

        assertThat(linkOn(answer)).endsWith("error=login-failed");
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
                trade(app, stolen), app.post("/api/auth/app/session", "{}", from()),
                app.post("/api/auth/app/session", "not json", from()));

        assertThat(answers).allMatch(a -> a.statusCode() == 400);
        assertThat(answers.stream().map(HttpResponse::body).distinct()).hasSize(1);
        assertThat(app.cookies()).doesNotContainKey("XOVE_SESSION");
    }

    /** What another site could send from a person's browser without asking first: it never signs them in as someone else. */
    @Test
    void onlyJsonIsTaken() {
        Account bruno = someone();
        Browser browser = signedInWeb(bruno);
        String code = codeOn(signIn(new Browser(port), someone()));

        for (String type : List.of("text/plain", "application/x-www-form-urlencoded")) {
            var answer = browser.post("/api/auth/app/session", body(code), Map.of("Content-Type", type));
            assertThat(answer.statusCode()).as(type).isEqualTo(415);
        }

        assertThat(browser.get("/api/me").body()).contains(bruno.email());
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
        assertThat(app.post("/api/auth/app/session", body(code), Map.of("CF-Connecting-IP", address + ":1")).statusCode())
                .isEqualTo(204);
    }

    @Test
    void thePageIsNeverKeptAndLoadsNothingFromElsewhere() {
        var page = signIn(new Browser(port), someone());

        assertThat(page.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(page.headers().firstValue("Referrer-Policy")).contains("no-referrer");
        Matcher script = Pattern.compile("<script nonce=\"([^\"]+)\">").matcher(page.body());
        assertThat(script.find()).isTrue();
        assertThat(page.headers().firstValue("Content-Security-Policy").orElseThrow())
                .contains("default-src 'none'", "frame-ancestors 'none'", "script-src 'nonce-" + script.group(1) + "'");
        assertThat(page.body()).doesNotContain("{{");
        // A reload never gives Google's answer again.
        assertThat(page.body()).contains("data-does=\"OPENS_ONCE\"");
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

    private static String linkOn(HttpResponse<String> answer) {
        Matcher link = LINK.matcher(answer.body());
        assertThat(link.find()).as(answer.body()).isTrue();
        return link.group(1);
    }

    private static String codeOn(HttpResponse<String> answer) {
        assertThat(linkOn(answer)).startsWith("xove-test://signed-in?code=");
        return linkOn(answer).substring("xove-test://signed-in?code=".length());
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
