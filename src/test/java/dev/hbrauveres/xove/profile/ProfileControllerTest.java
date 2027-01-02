package dev.hbrauveres.xove.profile;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@Import({TestcontainersConfiguration.class, ProfileControllerTest.FixedClock.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class ProfileControllerTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.parse("2026-12-03T20:00:00Z"));
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired Clock clock;

    MockMvc mvc;
    User ana;
    User bruno;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        ((MutableClock) clock).set(Instant.parse("2026-12-04T20:00:00Z"));
        userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
        ana = member("sub-ana", "ana@example.com", "Ana");
        bruno = member("sub-bruno", "bruno@example.com", "Bruno");
    }

    // ---- reading ----

    @Test
    void aMemberReadsAnothersProfileByCodeInAnyCase() throws Exception {
        String typed = ana.getCode().substring(0, 4).toLowerCase() + "-" + ana.getCode().substring(4).toLowerCase();

        mvc.perform(get("/api/people/" + typed).with(as("sub-bruno")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ana.getCode()))
                .andExpect(jsonPath("$.name").value("Ana"))
                .andExpect(jsonPath("$.previousNames", empty()))
                .andExpect(jsonPath("$.picture").doesNotExist())
                .andExpect(jsonPath("$.hiddenNames").doesNotExist());
    }

    @Test
    void aProfileSaysTheDayItsAccountWasMade() throws Exception {
        String day = java.time.LocalDate.ofInstant(ana.getCreatedAt(), java.time.ZoneOffset.UTC).toString();

        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.joined").value(day));
    }

    @Test
    void aProfileSaysWhoIsAnAdminAndNothingOfAnyoneElse() throws Exception {
        String admin = users.findByEmail("admin@example.com").orElseThrow().getCode();

        String read = mvc.perform(get("/api/people/" + admin).with(as("sub-bruno"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.admin").value(true)).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(read).doesNotContain("@example.com");
        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno"))).andExpect(jsonPath("$.admin").doesNotExist());
        mvc.perform(get("/api/me/profile").with(as("sub-admin"))).andExpect(jsonPath("$.profile.admin").value(true));
    }

    @Test
    void anUnknownCodeOrANonMembersIsNoOne() throws Exception {
        User stranger = userService.recordGoogleLogin("sub-stranger", "s@example.com", "Stranger", null);

        mvc.perform(get("/api/people/ZZZZ-ZZZZ").with(as("sub-ana")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No one has this code"));
        mvc.perform(get("/api/people/" + stranger.getCode()).with(as("sub-ana")))
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyMembersReadProfiles() throws Exception {
        userService.recordGoogleLogin("sub-stranger", "s@example.com", "Stranger", null);

        mvc.perform(get("/api/people/" + ana.getCode())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/people/" + ana.getCode() + "/statistics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-stranger"))).andExpect(status().isForbidden());
    }

    // ---- the name ----

    @Test
    void savesANameAboutAndAccounts() throws Exception {
        save("sub-ana", """
                {"name":"  Ana   Lima ","about":"Games\\nand films","accounts":[
                  {"network":"TWITCH","handle":"analima","url":"https://twitch.tv/analima"},
                  {"network":"DISCORD","handle":"ana#1"}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.name").value("Ana Lima"))
                .andExpect(jsonPath("$.profile.about").value("Games\nand films"))
                .andExpect(jsonPath("$.profile.accounts[*].network", contains("TWITCH", "DISCORD")))
                .andExpect(jsonPath("$.profile.accounts[1].url").doesNotExist())
                .andExpect(jsonPath("$.nameChangesLeft").value(2));

        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno")))
                .andExpect(jsonPath("$.name").value("Ana Lima"))
                .andExpect(jsonPath("$.previousNames", contains("Ana")));
    }

    @Test
    void keepsTheLongestNameAboutAndAccountNameTheRulesAllow() throws Exception {
        // An emoji such as 👩‍💻 is one character to the eye and 3 code points to the database.
        String coder = "👩\u200D💻";
        save("sub-ana", "{\"name\":\"" + coder.repeat(32) + "\",\"about\":\"" + coder.repeat(160)
                + "\",\"accounts\":[{\"network\":\"DISCORD\",\"handle\":\"" + coder.repeat(64) + "\"}]}")
                .andExpect(status().isOk());

        // Read back through the database, which also writes what the save kept.
        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno")))
                .andExpect(jsonPath("$.name").value(coder.repeat(32)))
                .andExpect(jsonPath("$.about").value(coder.repeat(160)))
                .andExpect(jsonPath("$.accounts[0].handle").value(coder.repeat(64)));
    }

    @Test
    void refusesANameThatBreaksARule() throws Exception {
        save("sub-ana", "{\"name\":\"<b>Ana</b>\"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("A name can't have < or >."));
        save("sub-ana", "{\"name\":\"Ana\\u202E\"}")
                .andExpect(status().isUnprocessableContent());
        save("sub-ana", "{\"name\":\"A\"}")
                .andExpect(jsonPath("$.detail").value("A name needs 2 to 32 characters."));
    }

    @Test
    void theFourthRenameIn30MinutesIsRefusedSayingWhen() throws Exception {
        rename("Ana 1");
        ((MutableClock) clock).advance(Duration.ofMinutes(10));
        rename("Ana 2");
        rename("Ana 3");

        save("sub-ana", "{\"name\":\"Ana 4\"}")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", Long.toString(20 * 60)))
                .andExpect(jsonPath("$.retryAt").value("2026-12-04T20:30:00Z"))
                .andExpect(jsonPath("$.detail").value(
                        "You've changed your name 3 times in 30 minutes. You can change it again in 21 min."));

        ((MutableClock) clock).advance(Duration.ofMinutes(20));
        save("sub-ana", "{\"name\":\"Ana 4\"}").andExpect(status().isOk());
    }

    @Test
    void savingTheSameNameIsNoRename() throws Exception {
        for (int i = 0; i < 4; i++) {
            save("sub-ana", "{\"name\":\"Ana\",\"about\":\"take " + i + "\"}").andExpect(status().isOk());
        }

        mvc.perform(get("/api/me/profile").with(as("sub-ana"))).andExpect(jsonPath("$.nameChangesLeft").value(3));
    }

    // ---- previous names ----

    @Test
    void previousNamesComeNewestFirstFiveAtMost() throws Exception {
        for (int i = 1; i <= 7; i++) {
            rename("Ana " + i);
            ((MutableClock) clock).advance(Duration.ofMinutes(11));
        }

        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno")))
                .andExpect(jsonPath("$.previousNames", contains("Ana 6", "Ana 5", "Ana 4", "Ana 3", "Ana 2")));
    }

    @Test
    void aHiddenNameIsGoneForMembersAndShownToAdmins() throws Exception {
        rename("Ana Lima");
        rename("Ana L.");

        mvc.perform(post("/api/me/previous-names/hide").with(as("sub-ana")).with(csrf())
                        .contentType("application/json").content("{\"name\":\"Ana\"}"))
                .andExpect(jsonPath("$.profile.previousNames", contains("Ana Lima")));

        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno")))
                .andExpect(jsonPath("$.previousNames", contains("Ana Lima")))
                .andExpect(jsonPath("$.hiddenNames").doesNotExist());
        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-admin")))
                .andExpect(jsonPath("$.hiddenNames", contains("Ana")));
    }

    @Test
    void hidingAllLeavesNone() throws Exception {
        rename("Ana Lima");
        rename("Ana L.");

        mvc.perform(post("/api/me/previous-names/hide-all").with(as("sub-ana")).with(csrf()))
                .andExpect(jsonPath("$.profile.previousNames", empty()));
    }

    @Test
    void hidingDoesNotGiveRenamesBack() throws Exception {
        rename("Ana 1");
        rename("Ana 2");
        rename("Ana 3");
        mvc.perform(post("/api/me/previous-names/hide-all").with(as("sub-ana")).with(csrf()));

        save("sub-ana", "{\"name\":\"Ana 4\"}").andExpect(status().isTooManyRequests());
    }

    // ---- accounts ----

    @Test
    void accountsAreEightAtMostOnePerNetworkHttpsLinksOnly() throws Exception {
        save("sub-ana", "{\"name\":\"Ana\",\"accounts\":[" + "{\"network\":\"X\",\"handle\":\"a\"},".repeat(1)
                + "{\"network\":\"X\",\"handle\":\"b\"}]}")
                .andExpect(jsonPath("$.detail").value("One account per network."));
        save("sub-ana", "{\"name\":\"Ana\",\"accounts\":[{\"network\":\"X\",\"handle\":\"a\",\"url\":\"javascript:alert(1)\"}]}")
                .andExpect(status().isUnprocessableContent());
        save("sub-ana", "{\"name\":\"Ana\",\"accounts\":[{\"network\":\"X\",\"handle\":\"a\",\"url\":\"http://x.com/a\"}]}")
                .andExpect(status().isUnprocessableContent());

        String nine = String.join(",", java.util.stream.Stream.of("X", "INSTAGRAM", "TIKTOK", "YOUTUBE", "TWITCH",
                "DISCORD", "STEAM", "XBOX", "GITHUB").map(n -> "{\"network\":\"" + n + "\",\"handle\":\"a\"}").toList());
        save("sub-ana", "{\"name\":\"Ana\",\"accounts\":[" + nine + "]}")
                .andExpect(jsonPath("$.detail").value("Up to 8 accounts."));

        mvc.perform(get("/api/me/profile").with(as("sub-ana"))).andExpect(jsonPath("$.profile.accounts", hasSize(0)));
    }

    @Test
    void onlyYourOwnProfileChangesAndWithTheCsrfToken() throws Exception {
        mvc.perform(put("/api/me/profile").with(as("sub-ana"))
                        .contentType("application/json").content("{\"name\":\"Hacked\"}"))
                .andExpect(status().isForbidden());
        save("sub-bruno", "{\"name\":\"Bruno B\"}").andExpect(status().isOk());

        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno"))).andExpect(jsonPath("$.name").value("Ana"));
    }

    private void rename(String name) throws Exception {
        save("sub-ana", "{\"name\":\"" + name + "\"}").andExpect(status().isOk());
    }

    private ResultActions save(String subject, String json) throws Exception {
        return mvc.perform(put("/api/me/profile").with(as(subject)).with(csrf())
                .contentType("application/json").content(json));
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
