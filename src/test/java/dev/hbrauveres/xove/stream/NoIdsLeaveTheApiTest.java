package dev.hbrauveres.xove.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessRequest;
import dev.hbrauveres.xove.access.AccessRequestRepository;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import dev.hbrauveres.xove.events.CapturedEvents;
import dev.hbrauveres.xove.events.Delivered;
import dev.hbrauveres.xove.events.RoomEvents;
import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

/**
 * No answer the browser gets holds a database id, a counting number for a person, or
 * someone else's email: a person is only ever their code.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, NoIdsLeaveTheApiTest.Captured.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class NoIdsLeaveTheApiTest {

    private static final Pattern UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);
    private static final Pattern ID_FIELD = Pattern.compile("\"(id|userId|sharerId)\"\\s*:");

    /** The events this copy reads back from Kafka, kept for the test. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Captured {
        @Bean
        @Primary
        CapturedEvents capturedEvents() {
            return new CapturedEvents();
        }
    }

    @Autowired CapturedEvents captured;
    @Autowired RoomEvents roomEvents;
    @Autowired KafkaListenerEndpointRegistry listeners;
    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired AccessRequestRepository requests;
    @Autowired Streams streams;
    @Autowired RoomSeats seats;
    @Autowired Watching watching;
    @Autowired dev.hbrauveres.xove.events.EventHub hub;

    MockMvc mvc;
    User ana;
    User bruno;

    @BeforeEach
    void aRoomWithAStreamAWatcherAndARequest() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        streams.clear();
        seats.clear();
        watching.reset();
        userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
        ana = member("sub-ana", "ana@example.com");
        bruno = member("sub-bruno", "bruno@example.com");
        User asking = userService.recordGoogleLogin("sub-asking", "asking@example.com", "Asking", null);
        requests.saveAndFlush(new AccessRequest(asking, "hi"));
        asking.changeStatus(UserStatus.PENDING);

        seats.enter(ana.getCode());
        seats.enter(bruno.getCode());
        streams.start(ana.getCode(), StreamKind.SCREEN, new SharingConnection("PA_ana", "TR_ana"),
                StreamSettings.defaultFor(StreamKind.SCREEN));
        watching.watch(bruno.getCode(), ana.getCode(), StreamKind.SCREEN);
    }

    @Test
    void theRoomKnowsPeopleOnlyByCode() throws Exception {
        // The room reaches a tab in its event stream's snapshot (workspace spec 0282).
        String body = body("/api/events", "sub-bruno");

        assertThat(body).contains(ana.getCode(), bruno.getCode());
        assertNoIds(body);
        assertThat(body).doesNotContain("ana@example.com");
    }

    @Test
    void myAccountHoldsMyCodeAndNoId() throws Exception {
        String body = body("/api/me", "sub-ana");

        assertThat(body).contains(ana.getCode());
        assertNoIds(body);
    }

    @Test
    void theAdminScreensUseCodes() throws Exception {
        for (String path : new String[] {"/api/admin/access-requests", "/api/admin/members"}) {
            assertNoIds(body(path, "sub-admin"));
        }
    }

    @Test
    void everyAnswerAMemberOrAnAdminGetsUsesCodes() throws Exception {
        String[] reads = {"/api/me", "/api/me/profile", "/api/people?q=an",
            "/api/people/" + ana.getCode()};
        // An admin also gets a person's hidden names.
        for (String subject : new String[] {"sub-bruno", "sub-admin"}) {
            for (String path : reads) {
                assertNoIds(body(path, subject));
            }
        }
        assertNoIds(send(put("/api/me/profile").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Bruno B\"}"), "sub-bruno"));
        // Comments (workspace spec 0283): a comment and a reply, as their writers and readers get them.
        String first = send(post("/api/people/" + ana.getCode() + "/comments").contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"hello\"}"), "sub-bruno");
        assertNoIds(first);
        String code = com.jayway.jsonpath.JsonPath.read(first, "$.comments[0].code");
        assertNoIds(send(post("/api/people/" + ana.getCode() + "/comments").contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"hi\",\"replyTo\":\"" + code + "\"}"), "sub-ana"));
        for (String subject : new String[] {"sub-bruno", "sub-admin"}) {
            assertNoIds(body("/api/people/" + ana.getCode() + "/comments", subject));
        }
        // A room someone created (workspace spec 0169): itself and who is in it.
        String room = send(post("/api/rooms").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Games\"}"), "sub-bruno");
        assertNoIds(room);
        assertNoIds(body("/api/rooms", "sub-bruno"));
        assertNoIds(body("/api/people/" + bruno.getCode() + "/rooms", "sub-bruno"));
        assertNoIds(body("/api/rooms/" + com.jayway.jsonpath.JsonPath.read(room, "$.code") + "/members", "sub-bruno"));
        assertNoIds(send(post("/api/room/enter"), "sub-bruno"));
        assertNoIds(send(post("/api/livekit/token"), "sub-ana"));
    }

    /** A tab's stream (workspace spec 0282): its snapshot, for a member and for an admin. */
    @Test
    void theEventStreamUsesCodes() throws Exception {
        for (String subject : new String[] {"sub-bruno", "sub-admin", "sub-asking"}) {
            String stream = mvc.perform(get("/api/events").accept(MediaType.TEXT_EVENT_STREAM)
                            .with(oidcLogin().idToken(t -> t.subject(subject))))
                    .andReturn().getResponse().getContentAsString();
            assertThat(stream).startsWith("event:snapshot");
            assertNoIds(stream);
        }
        assertThat(body("/api/events", "sub-bruno")).doesNotContain("ana@example.com");
    }

    /** The room's events, as they come back from Kafka to the tabs: codes, never ids. */
    @Test
    void theRoomsEventsUseCodes() {
        // The listener reads from the newest event: it must have joined the topic before the change.
        ContainerTestUtils.waitForAssignment(listeners.getListenerContainer("xove-events"), 1);
        captured.clear();
        streams.start(bruno.getCode(), StreamKind.CAMERA, new SharingConnection("PA_bruno", "TR_bruno"),
                StreamSettings.defaultFor(StreamKind.CAMERA));
        roomEvents.changed();

        await().atMost(Duration.ofSeconds(20)).until(() -> captured.ofType("stream.updated").stream()
                .anyMatch(e -> e.data().contains(bruno.getCode())));
        for (Delivered event : captured.all()) {
            assertNoIds(event.data());
        }
    }

    @org.junit.jupiter.api.AfterEach
    void closeEveryTab() {
        hub.stop();
        hub.start();
    }

    private void assertNoIds(String body) {
        assertThat(UUID.matcher(body).find()).as("a UUID in %s", body).isFalse();
        assertThat(ID_FIELD.matcher(body).find()).as("an id field in %s", body).isFalse();
    }

    private String body(String path, String subject) throws Exception {
        return mvc.perform(get(path).with(oidcLogin().idToken(t -> t.subject(subject))))
                .andReturn().getResponse().getContentAsString();
    }

    private String send(MockHttpServletRequestBuilder request, String subject) throws Exception {
        return mvc.perform(request.with(csrf()).with(oidcLogin().idToken(t -> t.subject(subject))))
                .andReturn().getResponse().getContentAsString();
    }

    private User member(String subject, String email) {
        User user = userService.recordGoogleLogin(subject, email, email.substring(0, 4), null);
        user.changeStatus(UserStatus.MEMBER);
        return users.saveAndFlush(user);
    }
}
