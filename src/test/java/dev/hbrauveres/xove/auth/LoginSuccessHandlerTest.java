package dev.hbrauveres.xove.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class LoginSuccessHandlerTest {

    @Autowired LoginSuccessHandler handler;

    @Test
    void nonMembersGoToRequestAccess() throws Exception {
        assertThat(redirectAfterLogin("friend@example.com", true)).isEqualTo("/request-access");
    }

    @Test
    void membersGoToTheRoom() throws Exception {
        assertThat(redirectAfterLogin("admin@example.com", true)).isEqualTo("/room");
    }

    @Test
    void unverifiedEmailsAreTurnedAway() throws Exception {
        assertThat(redirectAfterLogin("someone@example.com", false)).isEqualTo("/?error=email-not-verified");
    }

    @Test
    void theWindowComesBackToSignedIn() throws Exception {
        assertThat(redirectAfterLogin("friend@example.com", true, windowRequest())).isEqualTo("/signed-in");
    }

    @Test
    void theWindowHearsOfAnUnverifiedEmail() throws Exception {
        assertThat(redirectAfterLogin("someone@example.com", false, windowRequest()))
                .isEqualTo("/signed-in?error=email-not-verified");
    }

    @Test
    void anAccountThatExistedIsAskedIsThisYou() throws Exception {
        redirectAfterLogin("back@example.com", true);
        var request = windowRequest();
        redirectAfterLogin("back@example.com", true, request);
        assertThat(request.getSession().getAttribute(ConfirmMark.MARK)).isEqualTo(Boolean.TRUE);
    }

    @Test
    void aNewAccountIsNotAsked() throws Exception {
        var request = windowRequest();
        redirectAfterLogin("new@example.com", true, request);
        assertThat(request.getSession().getAttribute(ConfirmMark.MARK)).isNull();
        assertThat(request.getSession().getAttribute(ConfirmMark.LAST_VISIT)).isNotNull();
    }

    private static MockHttpServletRequest windowRequest() {
        var request = new MockHttpServletRequest();
        SignInReturn.remember(request.getSession());
        return request;
    }

    private String redirectAfterLogin(String email, boolean emailVerified) throws Exception {
        return redirectAfterLogin(email, emailVerified, new MockHttpServletRequest());
    }

    private String redirectAfterLogin(String email, boolean emailVerified, MockHttpServletRequest request)
            throws Exception {
        var idToken = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(60), Map.of(
                "sub", "sub-" + email,
                "email", email,
                "email_verified", emailVerified,
                "name", "Test User"));
        var authorities = List.of(new SimpleGrantedAuthority("OIDC_USER"));
        var googleUser = new DefaultOidcUser(authorities, idToken);
        var authentication = new OAuth2AuthenticationToken(googleUser, authorities, "google");

        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(request, response, authentication);
        return response.getRedirectedUrl();
    }
}
