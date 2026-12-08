package dev.hbrauveres.xove.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class SignInReturnTest {

    MockHttpServletRequest start(String next) throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/oauth2/authorization/google");
        if (next != null) request.setParameter("next", next);
        new SignInReturn().doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        return request;
    }

    @Test
    void aSignInStartedForTheWindowComesBackToSignedIn() throws Exception {
        var request = start("signed-in");
        assertThat(SignInReturn.take(request)).isTrue();
        assertThat(SignInReturn.take(request)).as("taken once").isFalse();
    }

    @Test
    void withoutItTheWayBackIsTodays() throws Exception {
        assertThat(SignInReturn.take(start(null))).isFalse();
    }

    @Test
    void anyOtherValueIsIgnored() throws Exception {
        assertThat(SignInReturn.take(start("https://elsewhere.example"))).isFalse();
    }

    @Test
    void aStartWithoutItForgetsAnEarlierOne() throws Exception {
        var request = start("signed-in");
        request.removeParameter("next");
        new SignInReturn().doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SignInReturn.take(request)).isFalse();
    }

    @Test
    void otherAddressesAreLeftAlone() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/me");
        request.setParameter("next", "signed-in");
        new SignInReturn().doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(request.getSession(false)).isNull();
    }
}
