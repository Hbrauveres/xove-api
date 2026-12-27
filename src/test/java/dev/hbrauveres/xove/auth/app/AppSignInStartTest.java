package dev.hbrauveres.xove.auth.app;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** Which requests belong to the desktop app's sign-in (workspace spec 0398). */
class AppSignInStartTest {

    @Test
    void theAppsStartAndItsWayBackAreOursAndTheWebsArent() {
        assertThat(isOurs("/api/oauth2/authorization/google", "next", "app")).isTrue();
        assertThat(isOurs("/api/login/oauth2/code/google", "state", "app-1")).isTrue();
        assertThat(isOurs("/api/oauth2/authorization/google", "next", "signed-in")).isFalse();
        assertThat(isOurs("/api/login/oauth2/code/google", "state", "1")).isFalse();
    }

    /** Reading a parameter reads an upload's whole body, and a bad one would fail before its endpoint could answer. */
    @Test
    void noOtherRequestHasItsParametersRead() {
        var upload = new MockHttpServletRequest("PUT", "/api/me/picture") {
            @Override
            public String getParameter(String name) {
                throw new AssertionError("read " + name);
            }
        };

        assertThat(AppSignInStart.isOurs(upload)).isFalse();
    }

    private static boolean isOurs(String path, String name, String value) {
        var request = new MockHttpServletRequest("GET", path);
        request.setParameter(name, value);
        return AppSignInStart.isOurs(request);
    }
}
