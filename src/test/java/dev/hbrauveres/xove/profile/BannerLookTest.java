package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

/** Saving what my banner shows, through the endpoint and the database. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class BannerLookTest {

    static final String BARS = """
            {"shows":"colours","colours":{"type":"bars","colours":[
              {"colour":"#7b3fd6","strength":70,"x":10,"y":80},
              {"colour":"#E0744A","strength":0,"x":90,"y":20}]}}""";

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    MockMvc mvc;
    User ana;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        ana = member("sub-ana", "ana@example.com", "Ana");
        member("sub-bruno", "bruno@example.com", "Bruno");
    }

    @Test
    void migrationRunsOnTheTestDatabase() {
        assertThat(jdbc.queryForList("""
                select column_name from information_schema.columns
                where table_name = 'users' and column_name in ('banner_colours', 'banner_shows', 'banner_pixels')""", String.class))
                .containsExactlyInAnyOrder("banner_colours", "banner_shows", "banner_pixels");
    }

    @Test
    void savedColoursComeBackToMeAndToOthers() throws Exception {
        save(BARS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.bannerShows").value("colours"))
                .andExpect(jsonPath("$.profile.bannerColours.type").value("bars"))
                .andExpect(jsonPath("$.profile.bannerColours.colours[1].colour").value("#E0744A"));

        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno")))
                .andExpect(jsonPath("$.bannerShows").value("colours"))
                .andExpect(jsonPath("$.bannerColours.colours.length()").value(2))
                .andExpect(jsonPath("$.bannerColours.colours[0].x").value(10.0))
                .andExpect(jsonPath("$.bannerColours.colours[0].strength").value(70));
    }

    @Test
    void aWrongValueIsRefusedAndChangesNothing() throws Exception {
        save(BARS);

        save(BARS.replace("#7b3fd6", "red")).andExpect(status().isBadRequest());
        save(BARS.replace("\"strength\":70", "\"strength\":101")).andExpect(status().isBadRequest());
        save(BARS.replace("\"bars\"", "\"waves\"")).andExpect(status().isBadRequest());
        save("{\"shows\":\"image\"}").andExpect(status().isBadRequest());

        mvc.perform(get("/api/me/profile").with(as("sub-ana")))
                .andExpect(jsonPath("$.profile.bannerShows").value("colours"))
                .andExpect(jsonPath("$.profile.bannerColours.colours[0].colour").value("#7b3fd6"));
    }

    @Test
    void savingColoursKeepsThePictureAndShowingItAgainNeedsNoUpload() throws Exception {
        upload().andExpect(jsonPath("$.profile.bannerShows").value("image"));

        save(BARS)
                .andExpect(jsonPath("$.profile.bannerShows").value("colours"))
                .andExpect(jsonPath("$.profile.banner").value("/api/people/" + ana.getCode() + "/banner?v=1"));

        save("{\"shows\":\"image\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.bannerShows").value("image"))
                .andExpect(jsonPath("$.profile.bannerColours.type").value("bars"));
    }

    @Test
    void anUploadShowsThePictureAndARemoveFallsBack() throws Exception {
        save(BARS);
        upload().andExpect(jsonPath("$.profile.bannerShows").value("image"));

        remove().andExpect(jsonPath("$.profile.bannerShows").value("colours"));
    }

    @Test
    void withNoColoursKeptARemoveShowsNothingChosen() throws Exception {
        upload().andExpect(jsonPath("$.profile.bannerShows").value("image"));

        remove().andExpect(jsonPath("$.profile.bannerShows").doesNotExist());
    }

    @Test
    void thePixelsAreOffUntilTurnedOnAndStayWhenLeftOut() throws Exception {
        save(BARS).andExpect(jsonPath("$.profile.bannerPixels").value(false));

        save(BARS.replaceFirst("\\{", "{\"pixels\":true,"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.bannerPixels").value(true));
        // As today's web app saves it, which doesn't know of them.
        save(BARS.replace("70", "50")).andExpect(jsonPath("$.profile.bannerPixels").value(true));
        upload();
        remove().andExpect(jsonPath("$.profile.bannerPixels").value(true));

        mvc.perform(get("/api/people/" + ana.getCode()).with(as("sub-bruno")))
                .andExpect(jsonPath("$.bannerPixels").value(true));
        mvc.perform(get("/api/me").with(as("sub-ana"))).andExpect(jsonPath("$.bannerPixels").value(true));
    }

    @Test
    void thePixelsAloneChangeNothingElse() throws Exception {
        save("{\"pixels\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.bannerPixels").value(true))
                .andExpect(jsonPath("$.profile.bannerShows").doesNotExist());
        save(BARS);

        save("{\"pixels\":false}")
                .andExpect(jsonPath("$.profile.bannerPixels").value(false))
                .andExpect(jsonPath("$.profile.bannerShows").value("colours"))
                .andExpect(jsonPath("$.profile.bannerColours.type").value("bars"));
        save("{}").andExpect(status().isBadRequest());
    }

    @Test
    void savingNeedsTheCsrfToken() throws Exception {
        mvc.perform(put("/api/me/banner-look").with(as("sub-ana"))
                        .contentType(MediaType.APPLICATION_JSON).content(BARS))
                .andExpect(status().isForbidden());
    }

    private ResultActions save(String body) throws Exception {
        return mvc.perform(put("/api/me/banner-look").with(as("sub-ana")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions upload() throws Exception {
        return mvc.perform(multipart(HttpMethod.PUT, "/api/me/banner")
                .file(new MockMultipartFile("file", "upload.png", "image/png", TestImages.png(1500, 500, false)))
                .with(as("sub-ana")).with(csrf()));
    }

    private ResultActions remove() throws Exception {
        return mvc.perform(delete("/api/me/banner").with(as("sub-ana")).with(csrf()));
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
