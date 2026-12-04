package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

/**
 * One profile screen serves everyone (workspace spec 0283), so the API must never let anyone change
 * someone else's profile: every write to a profile is under /api/me, the signed-in person's own.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ProfileEditsOnlyMineTest {

    private static final String EDIT = "{\"name\":\"Bruno did this\",\"about\":\"changed\",\"accounts\":[]}";

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;

    MockMvc mvc;
    User ana;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        ana = member("sub-ana", "ana@example.com", "Ana");
        member("sub-bruno", "bruno@example.com", "Bruno");
    }

    @Test
    void noAddressOfAnotherPersonChangesTheirProfile() throws Exception {
        List<String> addresses = List.of("/api/people/" + ana.getCode(), "/api/people/" + ana.getCode() + "/profile",
                "/api/people/" + ana.getCode() + "/picture", "/api/people/" + ana.getCode() + "/banner");
        for (String address : addresses) {
            for (HttpMethod method : List.of(HttpMethod.PUT, HttpMethod.POST, HttpMethod.PATCH, HttpMethod.DELETE)) {
                int status = mvc.perform(request(method, address).with(as("sub-bruno")).with(csrf())
                                .contentType(MediaType.APPLICATION_JSON).content(EDIT))
                        .andReturn().getResponse().getStatus();
                assertThat(status).as(method + " " + address).isGreaterThanOrEqualTo(400);
            }
        }

        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno")))
                .andExpect(jsonPath("$.name").value("Ana"))
                .andExpect(jsonPath("$.about").doesNotExist());
    }

    @Test
    void savingMyProfileChangesMineAndNoOneElses() throws Exception {
        mvc.perform(put("/api/me/profile").with(as("sub-bruno")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(EDIT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.name").value("Bruno did this"));

        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno")))
                .andExpect(jsonPath("$.name").value("Ana"))
                .andExpect(jsonPath("$.about").doesNotExist());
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
