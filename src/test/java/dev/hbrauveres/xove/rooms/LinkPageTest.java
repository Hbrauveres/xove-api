package dev.hbrauveres.xove.rooms;

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.User;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

/** The pages of the links people send, for whoever isn't signed in (workspace spec 0450). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "xove.app-link=xove-test")
@Transactional
class LinkPageTest {

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired Codes codes;
    @Autowired WebApplicationContext context;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void aLinkOpensTheAppAtItsCodeAndShowsIt() throws Exception {
        var invite = open("/i/k7q2-px9m");
        var room = open("/r/K7Q2PX9M");

        assertThat(invite.getStatus()).isEqualTo(200);
        assertThat(invite.getContentAsString()).contains("href=\"xove-test://invite?code=K7Q2PX9M\"", "K7Q2-PX9M",
                "You need the Xovê app", "data-does=\"OPENS\"");
        assertThat(room.getContentAsString()).contains("href=\"xove-test://room?code=K7Q2PX9M\"");
        assertThat(invite.getHeader("Content-Security-Policy")).contains("default-src 'none'", "frame-ancestors 'none'");
        assertThat(invite.getHeader("Cache-Control")).contains("no-store");
        // Spring may add its CSRF token to any answer; whoever opens a link gets no session.
        assertThat(invite.getCookies()).extracting(Cookie::getName).isSubsetOf("XSRF-TOKEN");
    }

    @Test
    void thePageIsTheSameForACodeThatExistsAndOneThatDoesnt() throws Exception {
        User ana = people.member("Ana");
        String room = calls.room(ana, "Secret name");
        String invite = calls.invite(ana, room, "DAY");
        String nothing = codes.draw();

        for (String kind : new String[] {"/i/", "/r/"}) {
            String none = page(kind, nothing);
            assertThat(page(kind, invite)).isEqualTo(none);
            assertThat(page(kind, room)).isEqualTo(none);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"K7Q2", "K7Q2-PX9M1", "<script>", "K7Q2PX9M&error=x", "\"onload=1"})
    void whatIsntACodeIsNeverInThePageAndOpensNothing(String typed) throws Exception {
        var answer = mvc.perform(get("/i/{code}", typed)).andReturn().getResponse();

        assertThat(answer.getStatus()).isEqualTo(404);
        assertThat(answer.getContentAsString()).contains("This link is not complete", "data-does=\"WAITS\"",
                "href=\"xove-test://open\"").doesNotContain("?code=", "error=x", "onload=1", "<script>");
    }

    /** Without what changes every time, and without the code itself. */
    private String page(String kind, String code) throws Exception {
        var answer = open(kind + code);
        String headers = answer.getHeaderNames().stream().sorted()
                .map(name -> name + ": " + answer.getHeaders(name) + "\n").collect(joining());
        return (answer.getStatus() + "\n" + headers + answer.getContentAsString())
                .replaceAll("nonce(=\"|-)[^\"']+", "").replace(code, "CODE").replace(Codes.written(code), "CODE");
    }

    private MockHttpServletResponse open(String address) throws Exception {
        return mvc.perform(get(address)).andReturn().getResponse();
    }
}
