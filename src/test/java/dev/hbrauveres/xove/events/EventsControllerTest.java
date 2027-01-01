package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessRequest;
import dev.hbrauveres.xove.access.AccessRequestRepository;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

/** {@code GET /api/events} through HTTP (workspace spec 0282): who gets a stream, and what it starts with. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class EventsControllerTest {

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired AccessRequestRepository requests;
    @Autowired RoomSeats seats;
    @Autowired EventHub hub;

    MockMvc mvc;
    User ana;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        seats.clear();
        ana = member("sub-ana", "ana@example.com");
        userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
        User asking = userService.recordGoogleLogin("sub-asking", "asking@example.com", "Asking", null);
        requests.saveAndFlush(new AccessRequest(asking, "hi"));
        asking.changeStatus(UserStatus.PENDING);
        users.saveAndFlush(asking);
    }

    @AfterEach
    void closeEveryTab() {
        hub.stop();
        hub.start();
    }

    @Test
    void signedOutGets401() throws Exception {
        mvc.perform(get("/api/events").accept(MediaType.TEXT_EVENT_STREAM)).andExpect(status().isUnauthorized());
    }

    @Test
    void aMemberStartsWithTheRoomAndTheirSeat() throws Exception {
        seats.enter(ana.getCode());

        String stream = open("sub-ana").getContentAsString();

        assertThat(stream).startsWith("event:snapshot\ndata:");
        assertThat(stream).contains("\"code\":\"" + ana.getCode() + "\"")
                .contains("\"seat\":{\"status\":\"in\"}")
                .contains("\"room\":{")
                .doesNotContain("\"rooms\"")
                .contains("\"admin\":null");
    }

    @Test
    void theStreamIsEventsAndNeverStored() throws Exception {
        MockHttpServletResponse response = open("sub-ana");

        assertThat(response.getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        assertThat(response.getHeader("X-Accel-Buffering")).isEqualTo("no");
    }

    @Test
    void someoneWaitingForAccessGetsOnlyThemselves() throws Exception {
        String stream = open("sub-asking").getContentAsString();

        assertThat(stream).contains("\"status\":\"PENDING\"")
                .contains("\"seat\":null")
                .contains("\"room\":null")
                .contains("\"admin\":null")
                .doesNotContain("ana@example.com");
    }

    @Test
    void anAdminAlsoGetsTheRequestsAndTheMembers() throws Exception {
        String stream = open("sub-admin").getContentAsString();

        assertThat(stream).contains("\"requests\":[{").contains("asking@example.com")
                .contains("\"members\":[").contains("ana@example.com");
    }

    @Test
    void aReconnectGetsAFreshSnapshot() throws Exception {
        open("sub-ana");
        seats.enter(ana.getCode());

        String again = open("sub-ana").getContentAsString();

        assertThat(again).startsWith("event:snapshot").contains("\"seat\":{\"status\":\"in\"}");
    }

    @Test
    void aSixthTabGets429() throws Exception {
        for (int i = 0; i < EventHub.MAX_TABS; i++) {
            open("sub-ana");
        }

        mvc.perform(get("/api/events").accept(MediaType.TEXT_EVENT_STREAM)
                        .with(oidcLogin().idToken(t -> t.subject("sub-ana"))))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void aRunOfTheAppThatReconnectsIsNeverRefused() throws Exception {
        for (int i = 0; i < EventHub.MAX_TABS + 1; i++) {
            mvc.perform(ofTheApp("sub-ana", "k3J9-_aQ")).andExpect(request().asyncStarted());
        }

        assertThat(hub.open()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "short12", "has space", "line\nbreak1", "nãoéletra"})
    void aRunNotWrittenAsItShouldBeGets400(String run) throws Exception {
        mvc.perform(ofTheApp("sub-ana", run)).andExpect(status().isBadRequest());
        mvc.perform(ofTheApp("sub-ana", "a".repeat(44))).andExpect(status().isBadRequest());

        assertThat(hub.open()).isZero();
    }

    @Test
    void signedOutARunClosesNothing() throws Exception {
        mvc.perform(ofTheApp("sub-ana", "k3J9-_aQ")).andExpect(request().asyncStarted());

        mvc.perform(get("/api/events").param("for", "app").param("run", "k3J9-_aQ").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized());

        assertThat(hub.open()).isEqualTo(1);
    }

    private static MockHttpServletRequestBuilder ofTheApp(String subject, String run) {
        return get("/api/events").param("for", "app").param("run", run).accept(MediaType.TEXT_EVENT_STREAM)
                .with(oidcLogin().idToken(t -> t.subject(subject)));
    }

    private MockHttpServletResponse open(String subject) throws Exception {
        return mvc.perform(get("/api/events").accept(MediaType.TEXT_EVENT_STREAM)
                        .with(oidcLogin().idToken(t -> t.subject(subject))))
                .andExpect(request().asyncStarted())
                .andReturn().getResponse();
    }

    private User member(String subject, String email) {
        User user = userService.recordGoogleLogin(subject, email, email.substring(0, 3), null);
        user.changeStatus(UserStatus.MEMBER);
        return users.saveAndFlush(user);
    }
}
