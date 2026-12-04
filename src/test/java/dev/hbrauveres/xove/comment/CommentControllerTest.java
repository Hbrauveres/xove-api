package dev.hbrauveres.xove.comment;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class CommentControllerTest {

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @MockitoSpyBean EventPublisher events;

    MockMvc mvc;
    User ana;
    User bruno;
    User caio;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        member("sub-admin", "admin@example.com", "Admin");
        ana = member("sub-ana", "ana@example.com", "Ana");
        bruno = member("sub-bruno", "bruno@example.com", "Bruno");
        caio = member("sub-caio", "caio@example.com", "Caio");
        clearInvocations(events);
    }

    // ---- writing and reading ----

    @Test
    void aMemberCommentsOnAnothersProfileAndEveryoneReadsIt() throws Exception {
        leave("sub-bruno", ana, "Friday's stream was the best one yet.", null);

        mvc.perform(get(comments(ana)).with(as("sub-caio")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.on").value(true))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.comments[0].author").value(bruno.getCode()))
                .andExpect(jsonPath("$.comments[0].name").value("Bruno"))
                .andExpect(jsonPath("$.comments[0].text").value("Friday's stream was the best one yet."))
                .andExpect(jsonPath("$.comments[0].canDelete").value(false));
    }

    @Test
    void aReplyGoesUnderItsCommentAndAReplyToAReplyStaysOneLevelDeep() throws Exception {
        String first = leave("sub-bruno", ana, "Same time next week?", null);
        String reply = leave("sub-ana", ana, "Same time, same game.", first);
        leave("sub-caio", ana, "Count me in.", reply);

        mvc.perform(get(comments(ana)).with(as("sub-bruno")))
                .andExpect(jsonPath("$.count").value(3))
                .andExpect(jsonPath("$.comments", hasSize(1)))
                .andExpect(jsonPath("$.comments[0].replies", hasSize(2)))
                .andExpect(jsonPath("$.comments[0].replies[1].text").value("Count me in."))
                .andExpect(jsonPath("$.comments[0].replies[1].replies", hasSize(0)));
    }

    @Test
    void aCommentNeedsTextAndHoldsUpTo500Characters() throws Exception {
        post("sub-bruno", ana, "{\"text\":\"   \"}").andExpect(status().isUnprocessableContent());
        post("sub-bruno", ana, "{\"text\":\"" + "a".repeat(501) + "\"}").andExpect(status().isUnprocessableContent());
        post("sub-bruno", ana, "{\"text\":\"" + "👩‍💻".repeat(500) + "\"}").andExpect(status().isOk());
    }

    @Test
    void aReplyMustAnswerACommentOfThatProfile() throws Exception {
        String onBruno = leave("sub-ana", bruno, "Hi Bruno", null);

        post("sub-caio", ana, "{\"text\":\"hi\",\"replyTo\":\"" + onBruno + "\"}").andExpect(status().isUnprocessableContent());
        post("sub-caio", ana, "{\"text\":\"hi\",\"replyTo\":\"not-a-code\"}").andExpect(status().isUnprocessableContent());
    }

    @Test
    void anUnknownCodeHasNoComments() throws Exception {
        mvc.perform(get("/api/people/ZZZZZZZZ/comments").with(as("sub-bruno"))).andExpect(status().isNotFound());
    }

    @Test
    void onlyMembersReadOrWriteComments() throws Exception {
        userService.recordGoogleLogin("sub-guest", "guest@example.com", "Guest", null);

        mvc.perform(get(comments(ana)).with(as("sub-guest"))).andExpect(status().isForbidden());
        post("sub-guest", ana, "{\"text\":\"hi\"}").andExpect(status().isForbidden());
    }

    // ---- deleting ----

    @Test
    void theAuthorTheOwnerAndAnAdminDeleteAndNoOneElse() throws Exception {
        String byBruno = leave("sub-bruno", ana, "one", null);
        String byCaio = leave("sub-caio", ana, "two", null);
        String another = leave("sub-caio", ana, "three", null);

        mvc.perform(delete("/api/comments/" + byBruno).with(as("sub-caio")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get(comments(ana)).with(as("sub-bruno")))
                .andExpect(jsonPath("$.comments[0].canDelete").value(true))
                .andExpect(jsonPath("$.comments[1].canDelete").value(false));

        mvc.perform(delete("/api/comments/" + byBruno).with(as("sub-bruno")).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/comments/" + byCaio).with(as("sub-ana")).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/comments/" + another).with(as("sub-admin")).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(comments(ana)).with(as("sub-bruno"))).andExpect(jsonPath("$.count").value(0));
    }

    @Test
    void deletingACommentTakesItsReplies() throws Exception {
        String first = leave("sub-bruno", ana, "first", null);
        leave("sub-caio", ana, "a reply", first);

        mvc.perform(delete("/api/comments/" + first).with(as("sub-ana")).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(comments(ana)).with(as("sub-bruno"))).andExpect(jsonPath("$.count").value(0));
    }

    @Test
    void anUnknownCommentIsNotFound() throws Exception {
        mvc.perform(delete("/api/comments/ZZZZZZZZ").with(as("sub-admin")).with(csrf()))
                .andExpect(status().isNotFound());
    }

    // ---- off and on ----

    @Test
    void offHidesTheCommentsAndRefusesNewOnesAndOnBringsThemBack() throws Exception {
        leave("sub-bruno", ana, "kept", null);

        turn("sub-ana", false).andExpect(jsonPath("$.on").value(false));
        mvc.perform(get(comments(ana)).with(as("sub-bruno")))
                .andExpect(jsonPath("$.on").value(false))
                .andExpect(jsonPath("$.comments", hasSize(0)));
        post("sub-caio", ana, "{\"text\":\"hi\"}").andExpect(status().isConflict());

        turn("sub-ana", true);
        mvc.perform(get(comments(ana)).with(as("sub-bruno")))
                .andExpect(jsonPath("$.on").value(true))
                .andExpect(jsonPath("$.comments[0].text").value("kept"));
    }

    @Test
    void myOwnSwitchTurnsOnlyMyProfile() throws Exception {
        turn("sub-bruno", false);

        mvc.perform(get(comments(ana)).with(as("sub-bruno"))).andExpect(jsonPath("$.on").value(true));
        mvc.perform(get(comments(bruno)).with(as("sub-ana"))).andExpect(jsonPath("$.on").value(false));
    }

    // ---- events ----

    @Test
    void theOwnerAloneHearsOfANewCommentAndEveryoneThatTheCommentsChanged() throws Exception {
        leave("sub-bruno", ana, "hello", null);

        verify(events).publish(argThat(e -> e instanceof XoveEvent.CommentsChanged c && c.code().equals(ana.getCode())));
        verify(events).publish(argThat(e -> e instanceof XoveEvent.CommentAdded a
                && a.code().equals(ana.getCode()) && a.by().equals(bruno.getCode()) && !a.reply()
                && a.audience().code().equals(ana.getCode())));
    }

    @Test
    void myOwnCommentOnMyProfileRingsNoBell() throws Exception {
        leave("sub-ana", ana, "welcome", null);

        verify(events, never()).publish(argThat(e -> e instanceof XoveEvent.CommentAdded));
        verify(events).publish(any(XoveEvent.CommentsChanged.class));
    }

    // ---- helpers ----

    private static String comments(User owner) {
        return "/api/people/" + owner.getCode() + "/comments";
    }

    private org.springframework.test.web.servlet.ResultActions post(String subject, User owner, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(comments(owner))
                .with(as(subject)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private org.springframework.test.web.servlet.ResultActions turn(String subject, boolean on) throws Exception {
        return mvc.perform(put("/api/me/comments").with(as(subject)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"on\":" + on + "}"));
    }

    /** Leaves a comment and gives its code: the one the list didn't have before. */
    private String leave(String subject, User owner, String text, String replyTo) throws Exception {
        java.util.List<String> before = ids(mvc.perform(get(comments(owner)).with(as(subject)))
                .andReturn().getResponse().getContentAsString());
        String body = "{\"text\":\"" + text + "\"" + (replyTo == null ? "" : ",\"replyTo\":\"" + replyTo + "\"") + "}";
        java.util.List<String> after = ids(post(subject, owner, body).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        after.removeAll(before);
        return after.getFirst();
    }

    private static java.util.List<String> ids(String json) {
        return new java.util.ArrayList<>(JsonPath.<java.util.List<String>>read(json, "$..code"));
    }

    private static RequestPostProcessor as(String subject) {
        return oidcLogin().idToken(t -> t.subject(subject));
    }

    private User member(String subject, String email, String name) {
        User user = userService.recordGoogleLogin(subject, email, name, null);
        user.changeStatus(UserStatus.MEMBER);
        return users.saveAndFlush(user);
    }
}
