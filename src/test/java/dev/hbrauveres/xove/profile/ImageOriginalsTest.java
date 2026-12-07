package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

/** Each image's original, its crop and the recent ones (workspace spec 0312), through the API. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ImageOriginalsTest {

    @Autowired WebApplicationContext context;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired ProfileImageRepository images;

    MockMvc mvc;
    User ana;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        ana = member("sub-ana", "ana@example.com", "Ana");
        member("sub-bruno", "bruno@example.com", "Bruno");
    }

    @Test
    void anUploadWithACropKeepsTheOriginalAndCutsIt() throws Exception {
        byte[] photo = TestImages.jpegWithLocation(3000, 2000);

        upload("picture", photo, "500", "0", "2000", "2000")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.picture").value("/api/people/" + ana.getCode() + "/picture?v=1"));

        BufferedImage cut = read(served("/api/people/" + ana.getCode() + "/picture", "sub-bruno"));
        assertThat(cut.getWidth()).isEqualTo(512);
        assertThat(cut.getHeight()).isEqualTo(512);

        String list = recent("picture");
        assertThat((List<?>) JsonPath.read(list, "$")).hasSize(1);
        assertThat((Integer) JsonPath.read(list, "$[0].width")).isEqualTo(3000);
        assertThat((Integer) JsonPath.read(list, "$[0].crop.x")).isEqualTo(500);
        assertThat((Boolean) JsonPath.read(list, "$[0].inUse")).isTrue();
        byte[] original = mvc.perform(get((String) JsonPath.read(list, "$[0].original")).with(as("sub-ana")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "max-age=31536000, private, immutable"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(read(original).getWidth()).isEqualTo(3000);
        assertThat(read(original).getHeight()).isEqualTo(2000);
        assertThat(TestImages.holdsSecret(original)).isFalse();
        assertThat(read(served(JsonPath.read(list, "$[0].cut"), "sub-ana")).getWidth()).isEqualTo(512);
    }

    @Test
    void aNewCropCutsAgainFromTheOriginal() throws Exception {
        // left half red, right half black
        upload("picture", TestImages.png(1200, 400, false), "0", "0", "400", "400");
        String id = JsonPath.read(recent("picture"), "$[0].code");

        crop("picture", id, 700, 0, 400, 400)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.picture").value("/api/people/" + ana.getCode() + "/picture?v=2"));

        BufferedImage cut = read(served("/api/people/" + ana.getCode() + "/picture", "sub-bruno"));
        assertThat((cut.getRGB(256, 256) >> 16) & 0xFF).isLessThan(40);
        String list = recent("picture");
        assertThat((Integer) JsonPath.read(list, "$[0].crop.x")).isEqualTo(700);
        assertThat((String) JsonPath.read(list, "$[0].cut")).endsWith("/cut?v=2");
    }

    @Test
    void aBadCropIsRefusedAndChangesNothing() throws Exception {
        upload("picture", TestImages.png(1200, 400, false), "0", "0", "400", "400");
        String id = JsonPath.read(recent("picture"), "$[0].code");

        crop("picture", id, 900, 0, 400, 400).andExpect(status().isBadRequest());
        crop("picture", id, 0, 0, 400, 300).andExpect(status().isBadRequest());
        crop("picture", id, 0, 0, 63, 63).andExpect(status().isBadRequest());
        upload("picture", TestImages.png(1200, 400, false), "0", "0", "400").andExpect(status().isBadRequest());
        upload("banner", TestImages.png(1200, 400, false), "0", "0", "400", "400").andExpect(status().isBadRequest());

        assertThat((Integer) JsonPath.read(recent("picture"), "$[0].crop.w")).isEqualTo(400);
        mvc.perform(get("/api/me/profile").with(as("sub-ana")))
                .andExpect(jsonPath("$.profile.picture").value("/api/people/" + ana.getCode() + "/picture?v=1"));
    }

    @Test
    void aRecentOneIsUsedAgainAndAnotherForgotten() throws Exception {
        for (int i = 0; i < 3; i++) {
            upload("banner", TestImages.png(1500 + i * 100, 500, false), "0", "0", "1500", "500");
        }
        String before = recent("banner");
        String third = JsonPath.read(before, "$[2].code");
        String second = JsonPath.read(before, "$[1].code");

        crop("banner", third, 0, 0, 1500, 500).andExpect(status().isOk());
        mvc.perform(delete("/api/me/banner/originals/" + second).with(as("sub-ana")).with(csrf()))
                .andExpect(status().isNoContent());

        String after = recent("banner");
        assertThat((List<?>) JsonPath.read(after, "$")).hasSize(2);
        assertThat((String) JsonPath.read(after, "$[0].code")).isEqualTo(third);
        assertThat((Boolean) JsonPath.read(after, "$[0].inUse")).isTrue();
        assertThat((Boolean) JsonPath.read(after, "$[1].inUse")).isFalse();
        mvc.perform(get("/api/me/banner/originals/" + second).with(as("sub-ana"))).andExpect(status().isNotFound());
    }

    @Test
    void theOneInUseCantBeForgotten() throws Exception {
        upload("picture", TestImages.png(512, 512, false));
        String id = JsonPath.read(recent("picture"), "$[0].code");

        mvc.perform(delete("/api/me/picture/originals/" + id).with(as("sub-ana")).with(csrf()))
                .andExpect(status().isConflict());

        // once removed, it stays in the list and can be forgotten
        mvc.perform(delete("/api/me/picture").with(as("sub-ana")).with(csrf())).andExpect(status().isOk());
        assertThat((Boolean) JsonPath.read(recent("picture"), "$[0].inUse")).isFalse();
        mvc.perform(delete("/api/me/picture/originals/" + id).with(as("sub-ana")).with(csrf()))
                .andExpect(status().isNoContent());
    }

    @Test
    void someoneElsesOriginalsAreNotFound() throws Exception {
        upload("picture", TestImages.png(800, 800, false), "0", "0", "800", "800");
        String id = JsonPath.read(recent("picture"), "$[0].code");

        mvc.perform(get("/api/me/picture/originals/" + id).with(as("sub-bruno"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/me/picture/originals/" + id + "/cut").with(as("sub-bruno"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/me/banner/originals/" + id).with(as("sub-ana"))).andExpect(status().isNotFound());
        crop("picture", id, 0, 0, 800, 800, "sub-bruno").andExpect(status().isNotFound());
        mvc.perform(delete("/api/me/picture/originals/" + id).with(as("sub-bruno")).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(recent("picture", "sub-bruno")).isEqualTo("[]");
        mvc.perform(get("/api/me/picture/recent")).andExpect(status().isUnauthorized());
    }

    @Test
    void theSeventhPushesOutTheOldest() throws Exception {
        upload("picture", TestImages.png(600, 600, false), "0", "0", "600", "600");
        String first = JsonPath.read(recent("picture"), "$[0].code");
        for (int i = 1; i < 7; i++) {
            upload("picture", TestImages.png(600 + i, 600 + i, false), "0", "0", "600", "600");
        }

        String list = recent("picture");
        assertThat((List<?>) JsonPath.read(list, "$")).hasSize(6);
        assertThat(list).doesNotContain(first);
        mvc.perform(get("/api/me/picture/originals/" + first).with(as("sub-ana"))).andExpect(status().isNotFound());
    }

    @Test
    void todaysUploadIsItsOwnOriginalCroppedWhole() throws Exception {
        upload("banner", TestImages.png(1500, 500, false)).andExpect(status().isOk());

        String list = recent("banner");
        assertThat((Integer) JsonPath.read(list, "$[0].width")).isEqualTo(1500);
        assertThat((Integer) JsonPath.read(list, "$[0].crop.w")).isEqualTo(1500);
        assertThat((Integer) JsonPath.read(list, "$[0].crop.h")).isEqualTo(500);
        assertThat((Boolean) JsonPath.read(list, "$[0].inUse")).isTrue();
    }

    @Test
    void aLinkFromAnOlderVersionIsIgnored() throws Exception {
        upload("picture", TestImages.png(512, 512, false));
        // an older API (after a rollback) saved a new image: the version moved on, the link didn't
        User me = users.findById(ana.getId()).orElseThrow();
        me.pictureVersion(me.getPictureVersion() + 1);
        users.saveAndFlush(me);

        assertThat((Boolean) JsonPath.read(recent("picture"), "$[0].inUse")).isFalse();
    }

    private ResultActions upload(String kind, byte[] bytes, String... crop) throws Exception {
        var request = multipart(HttpMethod.PUT, "/api/me/" + kind)
                .file(new MockMultipartFile("file", "upload.png", "image/png", bytes));
        String[] names = {"x", "y", "w", "h"};
        for (int i = 0; i < crop.length; i++) {
            request.param(names[i], crop[i]);
        }
        return mvc.perform(request.with(as("sub-ana")).with(csrf()));
    }

    private ResultActions crop(String kind, String id, int x, int y, int w, int h) throws Exception {
        return crop(kind, id, x, y, w, h, "sub-ana");
    }

    private ResultActions crop(String kind, String id, int x, int y, int w, int h, String who) throws Exception {
        return mvc.perform(put("/api/me/" + kind + "/crop").with(as(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"original\":\"%s\",\"x\":%d,\"y\":%d,\"w\":%d,\"h\":%d}".formatted(id, x, y, w, h)));
    }

    private String recent(String kind) throws Exception {
        return recent(kind, "sub-ana");
    }

    private String recent(String kind, String who) throws Exception {
        return mvc.perform(get("/api/me/" + kind + "/recent").with(as(who)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private byte[] served(String address, String who) throws Exception {
        return mvc.perform(get(address).with(as(who))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }

    private static BufferedImage read(byte[] bytes) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(bytes));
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
