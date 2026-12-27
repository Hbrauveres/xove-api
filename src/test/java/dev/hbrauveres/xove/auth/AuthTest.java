package dev.hbrauveres.xove.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class AuthTest {

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk());
    }

    @Test
    void meRequiresLogin() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void loginStartsAtGoogleWithOurCallback() throws Exception {
        var result = mvc.perform(get("/api/oauth2/authorization/google"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        String location = result.getResponse().getRedirectedUrl();
        assertThat(location).startsWith("https://accounts.google.com/o/oauth2/v2/auth");
        assertThat(location).contains("redirect_uri=http://localhost/api/login/oauth2/code/google");
    }

    @Test
    void meReturnsTheSignedInUser() throws Exception {
        userService.recordGoogleLogin("sub-1", "Friend@Example.com", "Friend", "https://pic");

        mvc.perform(get("/api/me").with(oidcLogin().idToken(t -> t.subject("sub-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("friend@example.com"))
                .andExpect(jsonPath("$.status").value("NONE"))
                .andExpect(jsonPath("$.admin").value(false));
    }

    @Test
    void useAnotherAccountAsksGoogleForItsAccountChooser() throws Exception {
        String location = mvc.perform(get("/api/oauth2/authorization/google").param("choose", "1"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();

        assertThat(location).startsWith("https://accounts.google.com/o/oauth2/v2/auth").contains("prompt=select_account");
    }

    @Test
    void anOrdinarySignInLetsGoogleSignStraightIn() throws Exception {
        String location = mvc.perform(get("/api/oauth2/authorization/google"))
                .andReturn().getResponse().getRedirectedUrl();

        assertThat(location).doesNotContain("prompt=");
    }

    @Test
    void aSignInStartedForTheWindowRemembersItsWayBack() throws Exception {
        var result = mvc.perform(get("/api/oauth2/authorization/google").param("next", "signed-in"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        assertThat(SignInReturn.take(result.getRequest())).isTrue();
    }

    @Test
    void aFailedSignInFromTheWindowComesBackToSignedInWithItsError() throws Exception {
        var session = new MockHttpSession();
        mvc.perform(get("/api/oauth2/authorization/google").param("next", "signed-in").session(session))
                .andExpect(status().is3xxRedirection());

        mvc.perform(get("/api/login/oauth2/code/google").param("error", "access_denied").param("state", "x").session(session))
                .andExpect(redirectedUrl("/signed-in?error=login-failed"));
    }

    @Test
    void aFailedSignInInTheTabComesBackHomeWithItsError() throws Exception {
        mvc.perform(get("/api/login/oauth2/code/google").param("error", "access_denied").param("state", "x"))
                .andExpect(redirectedUrl("/?error=login-failed"));
    }

    @Test
    void anAccountIsKnownByItsGoogleSubjectOrItsEmail() {
        assertThat(userService.knows("sub-k", "k@example.com")).isFalse();
        userService.recordGoogleLogin("sub-k", "K@Example.com", "K", null);

        assertThat(userService.knows("sub-k", "other@example.com")).isTrue();
        assertThat(userService.knows("sub-other", "k@EXAMPLE.com")).isTrue();
        assertThat(userService.knows("sub-other", "other@example.com")).isFalse();
    }

    @Test
    void meSaysWhenIsThisYouComesFirstAndContinueClearsIt() throws Exception {
        userService.recordGoogleLogin("sub-m", "m@example.com", "M", null);
        var session = new MockHttpSession();
        session.setAttribute(ConfirmMark.MARK, Boolean.TRUE);
        var me = oidcLogin().idToken(t -> t.subject("sub-m"));

        mvc.perform(get("/api/me").session(session).with(me)).andExpect(jsonPath("$.confirm").value(true));
        mvc.perform(post("/api/me/confirm").session(session).with(me).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/me").session(session).with(me)).andExpect(jsonPath("$.confirm").value(false));
    }

    @Test
    void meSendsTheBannerAsAProfileDoes() throws Exception {
        var user = userService.recordGoogleLogin("sub-b", "b@example.com", "B", null);
        user.bannerLook("""
                {"type":"bars","colours":[{"colour":"#7b3fd6","strength":70,"x":10,"y":80}]}""", "colours");
        users.saveAndFlush(user);

        mvc.perform(get("/api/me").with(oidcLogin().idToken(t -> t.subject("sub-b"))))
                .andExpect(jsonPath("$.banner").doesNotExist())
                .andExpect(jsonPath("$.bannerShows").value("colours"))
                .andExpect(jsonPath("$.bannerColours.type").value("bars"))
                .andExpect(jsonPath("$.bannerPixels").value(false))
                .andExpect(jsonPath("$.confirm").value(false));
    }

    @Test
    void confirmNeedsASignIn() throws Exception {
        mvc.perform(post("/api/me/confirm").with(csrf())).andExpect(status().isUnauthorized());
    }

    @Test
    void adminEmailsBecomeMembers() {
        var admin = userService.recordGoogleLogin("sub-2", "Admin@Example.com", "Admin", null);

        assertThat(admin.getStatus()).isEqualTo(UserStatus.MEMBER);
        assertThat(userService.isAdmin(admin)).isTrue();
    }

    @Test
    void signingInAgainKeepsAChosenName() {
        var first = userService.recordGoogleLogin("sub-3", "c@example.com", "Google name", null);
        first.rename("Chosen");
        users.saveAndFlush(first);

        userService.recordGoogleLogin("sub-3", "c@example.com", "Google name again", null);

        var again = users.findByGoogleSubject("sub-3").orElseThrow();
        assertThat(again.getName()).isEqualTo("Chosen");
        assertThat(again.getCode()).isEqualTo(first.getCode());
        assertThat(users.count()).isEqualTo(1);
    }

    @Test
    void aNewAccountStartsWithGooglesNameOrMember() {
        var named = userService.recordGoogleLogin("sub-4", "d@example.com", "  Ana   Lima ", null);
        var nameless = userService.recordGoogleLogin("sub-5", "e@example.com", null, null);

        assertThat(named.getName()).isEqualTo("Ana Lima");
        assertThat(nameless.getName()).isEqualTo("Member");
        assertThat(named.getCode()).matches("[0-9A-HJKMNP-TV-Z]{8}").isNotEqualTo(nameless.getCode());
    }

    @Test
    void logoutRequiresCsrfToken() throws Exception {
        mvc.perform(post("/api/auth/logout").with(oidcLogin()))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/auth/logout").with(oidcLogin()).with(csrf()))
                .andExpect(status().isNoContent());
    }
}
