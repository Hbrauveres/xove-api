package dev.hbrauveres.xove.profile;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class PeopleSearchTest {

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired SearchLimit limit;

    MockMvc mvc;
    User marina;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        limit.reset();
        marina = member("sub-marina", "Marina");
        member("sub-marina2", "Marina");
        member("sub-mariana", "Mariana");
        member("sub-anamaria", "Ana Maria");
        member("sub-marilia", "Marília");
        member("sub-percent", "100% Mario");
        member("sub-me", "Me");
        userService.recordGoogleLogin("sub-stranger", "stranger@example.com", "Mari Stranger", null);
    }

    @Test
    void aWholeCodeFindsExactlyThatPersonInAnyCase() throws Exception {
        String typed = marina.getCode().substring(0, 4).toLowerCase() + "-" + marina.getCode().substring(4).toLowerCase();

        search(typed)
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].code").value(marina.getCode()))
                .andExpect(jsonPath("$[0].name").value("Marina"));
    }

    @Test
    void aNameFindsMembersByPartStartsFirstAnyCaseOrAccent() throws Exception {
        search("MARI")
                .andExpect(jsonPath("$[*].name", contains("Mariana", "Marília", "Marina", "Marina", "100% Mario", "Ana Maria")));
        search("marilia").andExpect(jsonPath("$[*].name", contains("Marília")));
    }

    @Test
    void findsNoOneFromPartOfACodeOrOneCharacter() throws Exception {
        search(marina.getCode().substring(0, 4)).andExpect(jsonPath("$", empty()));
        search("m").andExpect(jsonPath("$", empty()));
    }

    @Test
    void treatsPercentAndUnderscoreAsThemselves() throws Exception {
        search("0%").andExpect(jsonPath("$[*].name", contains("100% Mario")));
        search("__").andExpect(jsonPath("$", empty()));
    }

    @Test
    void neverFindsNonMembers() throws Exception {
        search("stranger").andExpect(jsonPath("$", empty()));
    }

    @Test
    void returns20AtMost() throws Exception {
        for (int i = 0; i < 25; i++) {
            member("sub-many-" + i, "Many " + i);
        }

        search("many").andExpect(jsonPath("$", hasSize(20)));
    }

    @Test
    void the31stSearchInAMinuteIsRefused() throws Exception {
        for (int i = 0; i < 30; i++) {
            search("ma").andExpect(status().isOk());
        }

        search("ma")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("Too many searches. Try again in ")));
    }

    @Test
    void onlyMembersSearch() throws Exception {
        mvc.perform(get("/api/people").param("q", "mari")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/people").param("q", "mari").with(oidcLogin().idToken(t -> t.subject("sub-stranger"))))
                .andExpect(status().isForbidden());
    }

    private ResultActions search(String q) throws Exception {
        return mvc.perform(get("/api/people").param("q", q).with(oidcLogin().idToken(t -> t.subject("sub-me"))));
    }

    private User member(String subject, String name) {
        User user = userService.recordGoogleLogin(subject, subject + "@example.com", name, null);
        user.changeStatus(UserStatus.MEMBER);
        return users.saveAndFlush(user);
    }
}
