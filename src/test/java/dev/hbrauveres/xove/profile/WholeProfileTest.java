package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * A profile saved all at once, or not at all (workspace #436). Nothing is rolled back by the test: what a refused
 * save leaves behind is what's being looked at. Each test has a person of its own.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class WholeProfileTest {

    static final Instant NOW = Instant.parse("2027-01-02T20:00:00Z");
    static final String CROP = "\"crop\":{\"x\":0,\"y\":0,\"w\":400,\"h\":400}";
    static final String WIDE = "\"crop\":{\"x\":0,\"y\":0,\"w\":1200,\"h\":400}";
    static final String COLOURS = "{\"shows\":\"colours\",\"colours\":{\"type\":\"bars\",\"colours\":"
            + "[{\"colour\":\"#112233\",\"strength\":50,\"x\":10,\"y\":20}]}}";

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @MockitoSpyBean EventPublisher events;

    MockMvc mvc;
    User ana;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        ana = person(UserStatus.MEMBER);
        save("{\"about\":\"Before\",\"accounts\":[{\"network\":\"X\",\"handle\":\"ana\"}]}").andExpect(status().isOk());
        clearInvocations(events);
    }

    @Test
    void everythingIsSavedAtOnceAndToldOnce() throws Exception {
        save("""
                {"name":" Ana  Lima ","about":"Games","accounts":[{"network":"TWITCH","handle":"analima"},
                 {"network":"DISCORD","handle":"ana#1"}],"picture":{%s},"banner":{%s},
                 "bannerLook":{"shows":"image","pixels":true}}""".formatted(CROP, WIDE), photo("picture"), photo("banner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.name").value("Ana Lima"))
                .andExpect(jsonPath("$.profile.previousNames", contains("Ana")))
                .andExpect(jsonPath("$.profile.about").value("Games"))
                .andExpect(jsonPath("$.profile.accounts[*].network", contains("TWITCH", "DISCORD")))
                .andExpect(jsonPath("$.profile.picture").value(address("picture", 1)))
                .andExpect(jsonPath("$.profile.banner").value(address("banner", 1)))
                .andExpect(jsonPath("$.profile.bannerShows").value("image"))
                .andExpect(jsonPath("$.profile.bannerPixels").value(true))
                .andExpect(jsonPath("$.nameChangesLeft").value(2));

        mine().andExpect(jsonPath("$.profile.name").value("Ana Lima"))
                .andExpect(jsonPath("$.profile.accounts", hasSize(2)));
        recent("picture").andExpect(jsonPath("$[0].inUse").value(true)).andExpect(jsonPath("$[0].width").value(1200));
        mvc.perform(get(address("banner", 1)).with(me())).andExpect(status().isOk());
        assertThat(mockingDetails(events).getInvocations().stream().map(told -> told.getArgument(0))
                .filter(XoveEvent.PersonChanged.class::isInstance)).as("once").hasSize(1);
        assertThat(mockingDetails(events).getInvocations().stream().map(told -> told.getArgument(0))
                .filter(XoveEvent.ProfileChanged.class::isInstance)).as("to members, and to admins").hasSize(2);
    }

    @Test
    void whatIsLeftOutStays() throws Exception {
        save("{\"picture\":{" + CROP + "}}", photo("picture")).andExpect(status().isOk());

        save("{\"name\":\"Ana Lima\",\"about\":null}")
                .andExpect(jsonPath("$.profile.about").value("Before"))
                .andExpect(jsonPath("$.profile.accounts", hasSize(1)))
                .andExpect(jsonPath("$.profile.picture").value(address("picture", 1)));
        save("{\"about\":\"\",\"accounts\":[]}")
                .andExpect(jsonPath("$.profile.name").value("Ana Lima"))
                .andExpect(jsonPath("$.profile.about").isEmpty())
                .andExpect(jsonPath("$.profile.accounts", empty()));
        save("{}").andExpect(status().isOk()).andExpect(jsonPath("$.nameChangesLeft").value(2));
    }

    @Test
    void oneOfMyPhotosIsCutAgainAndAnImageGoes() throws Exception {
        save("{\"picture\":{" + CROP + "},\"banner\":{" + WIDE + "}}", photo("picture"), photo("banner"));
        String code = JsonPath.read(recent("picture").andReturn().getResponse().getContentAsString(), "$[0].code");

        save("{\"picture\":{\"original\":\"" + code + "\",\"crop\":{\"x\":700,\"y\":0,\"w\":400,\"h\":400}},\"banner\":{\"remove\":true}}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.picture").value(address("picture", 2)))
                .andExpect(jsonPath("$.profile.banner").isEmpty())
                .andExpect(jsonPath("$.profile.bannerShows").isEmpty());

        recent("picture").andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].crop.x").value(700));
    }

    @Test
    void aNewBannerShowsByItselfUnlessTheLookSaysColours() throws Exception {
        save("{\"bannerLook\":" + COLOURS + "}").andExpect(jsonPath("$.profile.bannerShows").value("colours"));
        save("{\"banner\":{" + WIDE + "}}", photo("banner")).andExpect(jsonPath("$.profile.bannerShows").value("image"));

        save("{\"banner\":{" + WIDE + "},\"bannerLook\":" + COLOURS + "}", photo("banner"))
                .andExpect(jsonPath("$.profile.bannerShows").value("colours"))
                .andExpect(jsonPath("$.profile.banner").value(address("banner", 2)));
    }

    /** Each comes with a good name, about, accounts and files, and none of it stays. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "name       | 422 | `\"name\":\"A\"`",
            "about      | 422 | `\"about\":\"<b>\"`",
            "accounts   | 422 | `\"accounts\":[{\"network\":\"X\",\"handle\":\"a\",\"url\":\"http://x.com\"}]`",
            "picture    | 400 | `\"picture\":{\"crop\":{\"x\":900,\"y\":0,\"w\":400,\"h\":400}}`",
            "picture    | 400 | `\"picture\":{}`",
            "picture    | 400 | `\"picture\":{\"remove\":true}`",
            "picture    | 400 | `\"picture\":{\"original\":\"ZZZZZZZZ\",\"crop\":{\"x\":0,\"y\":0,\"w\":400,\"h\":400}}`",
            "picture    | 400 | `\"picture\":null`",
            "banner     | 400 | `\"banner\":{\"crop\":{\"x\":0,\"y\":0,\"w\":400,\"h\":400}}`",
            "bannerLook | 400 | `\"bannerLook\":{\"shows\":\"both\"}`"
    })
    void refusedNothingIsSavedAndItSaysWhere(String field, int status, String wrong) throws Exception {
        save(with(wrong), photo("picture"), photo("banner"))
                .andExpect(status().is(status)).andExpect(jsonPath("$.field").value(field))
                .andExpect(jsonPath("$.detail").isNotEmpty());

        asBefore();
    }

    @Test
    void aFileThatIsntAnImageOrAPhotoThatIsntMineIsRefusedWhole() throws Exception {
        save(with(""), photo("picture"), file("banner", "not an image".getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.field").value("banner"));
        save(with(""), photo("picture"), file("banner", new byte[ImageCheck.MAX_BYTES + 1]))
                .andExpect(status().isContentTooLarge()).andExpect(jsonPath("$.field").value("banner"));

        User ana = this.ana;
        this.ana = person(UserStatus.MEMBER);
        save("{\"picture\":{" + CROP + "}}", photo("picture"));
        String theirs = JsonPath.read(recent("picture").andReturn().getResponse().getContentAsString(), "$[0].code");
        this.ana = ana;
        clearInvocations(events);
        save("{\"name\":\"Ana Lima\",\"picture\":{\"original\":\"" + theirs + "\"," + CROP + "}}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.field").value("picture"));

        asBefore();
    }

    /** Only known once everything else is ready to be saved. */
    @Test
    void theFourthNewNameTakesNothingElseWithIt() throws Exception {
        for (String name : new String[] {"Ana 1", "Ana 2", "Ana"}) {
            save("{\"name\":\"" + name + "\"}").andExpect(status().isOk());
        }
        clearInvocations(events);

        save(with(""), photo("picture"), photo("banner")).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.field").value("name")).andExpect(jsonPath("$.retryAt").value("2027-01-02T20:30:00Z"));

        asBefore();
    }

    @ParameterizedTest
    @ValueSource(strings = {"image", "colours"})
    void aLookNeedsWhatItShowsAfterTheBannerChanged(String shows) throws Exception {
        save("{\"banner\":{" + WIDE + "}}", photo("banner"));

        save("{\"banner\":{\"remove\":true},\"bannerLook\":{\"shows\":\"" + shows + "\"}}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("bannerLook"));

        mine().andExpect(jsonPath("$.profile.banner").value(address("banner", 1)));
    }

    @Test
    void onlyAMemberAndOnlyWithTheToken() throws Exception {
        mvc.perform(request("{}").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(request("{}").with(me())).andExpect(status().isForbidden());
        ana = person(UserStatus.NONE);
        save("{\"name\":\"Someone\"}").andExpect(status().isForbidden());
    }

    private void asBefore() throws Exception {
        mine().andExpect(jsonPath("$.profile.name").value("Ana")).andExpect(jsonPath("$.profile.about").value("Before"))
                .andExpect(jsonPath("$.profile.accounts[*].network", contains("X")))
                .andExpect(jsonPath("$.profile.picture").isEmpty()).andExpect(jsonPath("$.profile.banner").isEmpty())
                .andExpect(jsonPath("$.profile.bannerShows").isEmpty());
        recent("picture").andExpect(jsonPath("$", empty()));
        recent("banner").andExpect(jsonPath("$", empty()));
        verify(events, never()).publish(any(XoveEvent.ProfileChanged.class));
    }

    /** A whole good save, with this in the place of its own. */
    private static String with(String wrong) {
        StringBuilder json = new StringBuilder("{");
        String field = wrong.isEmpty() ? "" : wrong.substring(0, wrong.indexOf(':'));
        for (String good : new String[] {"\"name\":\"Ana Lima\"", "\"about\":\"After\"", "\"accounts\":[]",
                "\"picture\":{" + CROP + "}", "\"banner\":{" + WIDE + "}", "\"bannerLook\":{\"shows\":\"image\"}"}) {
            json.append(json.length() > 1 ? "," : "").append(good.startsWith(field + ":") ? wrong : good);
        }
        return json.append("}").toString();
    }

    private ResultActions save(String json, MockMultipartFile... files) throws Exception {
        return mvc.perform(request(json, files).with(me()).with(csrf()));
    }

    private static MockMultipartHttpServletRequestBuilder request(
            String json, MockMultipartFile... files) {
        var request = multipart(HttpMethod.PATCH, "/api/me/profile");
        request.file(new MockMultipartFile("profile", "", "application/json", json.getBytes(StandardCharsets.UTF_8)));
        for (MockMultipartFile file : files) {
            request.file(file);
        }
        return request;
    }

    private static MockMultipartFile photo(String part) {
        return file(part, TestImages.png(1200, 400, false));
    }

    private static MockMultipartFile file(String part, byte[] bytes) {
        return new MockMultipartFile(part, "photo.png", "image/png", bytes);
    }

    private ResultActions mine() throws Exception {
        return mvc.perform(get("/api/me/profile").with(me())).andExpect(status().isOk());
    }

    private ResultActions recent(String kind) throws Exception {
        return mvc.perform(get("/api/me/" + kind + "/recent").with(me())).andExpect(status().isOk());
    }

    private String address(String kind, int version) {
        return "/api/people/" + ana.getCode() + "/" + kind + "?v=" + version;
    }

    private RequestPostProcessor me() {
        String subject = ana.getGoogleSubject();
        return oidcLogin().idToken(t -> t.subject(subject));
    }

    private User person(UserStatus status) {
        String s = UUID.randomUUID().toString();
        User user = userService.recordGoogleLogin("sub-" + s, s + "@example.com", "Ana", null);
        user.changeStatus(status);
        return users.saveAndFlush(user);
    }
}
