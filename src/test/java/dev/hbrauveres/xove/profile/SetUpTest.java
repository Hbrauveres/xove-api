package dev.hbrauveres.xove.profile;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

/** "Set up your profile" (workspace spec 0296): who has it still to do, and its one free name. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class SetUpTest {

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void aNewMemberHasTheStepToDo() throws Exception {
        member("sub-ana", "ana@example.com", "Ana Lima");

        me("sub-ana").andExpect(jsonPath("$.setUp").value(true));
    }

    @Test
    void someoneWhoDidItOrIsntAMemberYetHasNothingToDo() throws Exception {
        User done = member("sub-bia", "bia@example.com", "Bia");
        done.finishSetUp(Instant.parse("2026-12-01T10:00:00Z"));
        users.saveAndFlush(done);
        userService.recordGoogleLogin("sub-caio", "caio@example.com", "Caio", null);

        me("sub-bia").andExpect(jsonPath("$.setUp").value(false));
        me("sub-caio").andExpect(jsonPath("$.setUp").value(false));
    }

    @Test
    void theFirstNameIsFreeOnceAndTheStepIsDone() throws Exception {
        member("sub-ana", "ana@example.com", "Ana Lima");

        setUp("sub-ana", "Aninha").andExpect(status().isNoContent());

        me("sub-ana").andExpect(jsonPath("$.name").value("Aninha")).andExpect(jsonPath("$.setUp").value(false));
        mvc.perform(get("/api/me/profile").with(as("sub-ana")))
                .andExpect(jsonPath("$.profile.previousNames", empty()))
                .andExpect(jsonPath("$.nameChangesLeft").value(3));
    }

    @Test
    void itWorksOnlyOnce() throws Exception {
        member("sub-ana", "ana@example.com", "Ana");
        setUp("sub-ana", "Aninha").andExpect(status().isNoContent());

        setUp("sub-ana", "Ana Again").andExpect(status().isConflict());
        me("sub-ana").andExpect(jsonPath("$.name").value("Aninha"));
    }

    @Test
    void theNameFollowsTheProfilesRules() throws Exception {
        member("sub-ana", "ana@example.com", "Ana");

        setUp("sub-ana", "   ").andExpect(status().isUnprocessableEntity());
        me("sub-ana").andExpect(jsonPath("$.setUp").value(true));
    }

    @Test
    void onlyMembersAndOnlyWithTheToken() throws Exception {
        userService.recordGoogleLogin("sub-caio", "caio@example.com", "Caio", null);
        member("sub-ana", "ana@example.com", "Ana");

        setUp("sub-caio", "Caio").andExpect(status().isForbidden());
        mvc.perform(post("/api/me/set-up").with(as("sub-ana"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Aninha\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void theProfilesSaveStillCountsRenamesAfterIt() throws Exception {
        member("sub-ana", "ana@example.com", "Ana");
        setUp("sub-ana", "Aninha").andExpect(status().isNoContent());

        mvc.perform(put("/api/me/profile").with(as("sub-ana")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ana Lima\",\"about\":\"\",\"accounts\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.previousNames[0]").value("Aninha"));
    }

    private ResultActions me(String subject) throws Exception {
        return mvc.perform(get("/api/me").with(as(subject)));
    }

    private ResultActions setUp(String subject, String name) throws Exception {
        return mvc.perform(post("/api/me/set-up").with(as(subject)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"" + name + "\"}"));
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
