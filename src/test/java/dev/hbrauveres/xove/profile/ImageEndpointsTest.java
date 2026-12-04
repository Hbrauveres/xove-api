package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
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
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ImageEndpointsTest {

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
        userService.recordGoogleLogin("sub-stranger", "s@example.com", "Stranger", null);
    }

    @Test
    void anUploadedPictureGetsAVersionedAddressAndIsServedToMembers() throws Exception {
        upload("picture", TestImages.jpegWithLocation(512, 512))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.picture").value("/api/people/" + ana.getCode() + "/picture?v=1"));

        byte[] served = mvc.perform(get("/api/people/" + ana.getCode() + "/picture").with(as("sub-bruno")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("Cache-Control", "max-age=31536000, private, immutable"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(TestImages.holdsSecret(served)).isFalse();
    }

    @Test
    void aNewImageIsANewAddress() throws Exception {
        upload("banner", TestImages.png(1500, 500, false));

        upload("banner", TestImages.png(1500, 500, true))
                .andExpect(jsonPath("$.profile.banner").value("/api/people/" + ana.getCode() + "/banner?v=2"));
    }

    @Test
    void onlyMembersGetImages() throws Exception {
        upload("picture", TestImages.png(512, 512, false));

        mvc.perform(get("/api/people/" + ana.getCode() + "/picture")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/people/" + ana.getCode() + "/picture").with(as("sub-stranger")))
                .andExpect(status().isForbidden());
    }

    @Test
    void refusesWhatIsntAnImageOrIsTooBig() throws Exception {
        upload("picture", "not an image".getBytes())
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.detail").value("That isn't a PNG or JPEG image."));
        upload("picture", new byte[5 * 1024 * 1024 + 1]).andExpect(status().isContentTooLarge());
        upload("banner", TestImages.png(512, 512, false)).andExpect(status().isUnprocessableContent());
    }

    @Test
    void removingGoesBackToTheInitial() throws Exception {
        upload("picture", TestImages.png(512, 512, false));

        mvc.perform(delete("/api/me/picture").with(as("sub-ana")).with(csrf()))
                .andExpect(jsonPath("$.profile.picture").doesNotExist());
        mvc.perform(get("/api/people/" + ana.getCode() + "/picture").with(as("sub-bruno")))
                .andExpect(status().isNotFound());
    }

    @Test
    void anUploadNeedsTheCsrfToken() throws Exception {
        mvc.perform(multipart(HttpMethod.PUT, "/api/me/picture")
                        .file(new MockMultipartFile("file", "a.png", "image/png", TestImages.png(512, 512, false)))
                        .with(as("sub-ana")))
                .andExpect(status().isForbidden());
    }

    private ResultActions upload(String kind, byte[] bytes) throws Exception {
        return mvc.perform(multipart(HttpMethod.PUT, "/api/me/" + kind)
                .file(new MockMultipartFile("file", "upload.png", "image/png", bytes))
                .with(as("sub-ana")).with(csrf()));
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
