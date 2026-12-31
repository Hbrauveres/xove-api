package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.profile.TestImages;
import dev.hbrauveres.xove.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
import dev.hbrauveres.xove.events.EventPublisher;

/** Creating a room, what it holds, and its picture (workspace spec 0169). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@Transactional
class RoomsControllerTest {

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @MockitoSpyBean EventPublisher events;

    User ana;

    @BeforeEach
    void setUp() {
        ana = people.member("Ana");
    }

    @Test
    void whoCreatesARoomOwnsItAndFindsItInTheirList() throws Exception {
        calls.post(ana, "", "{\"name\":\"  Games   night \",\"asking\":true}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Games night"))
                .andExpect(jsonPath("$.role").value("OWNER"))
                .andExpect(jsonPath("$.asking").value(true))
                .andExpect(jsonPath("$.favorite").value(false))
                .andExpect(jsonPath("$.picture").isEmpty());

        calls.get(ana, "").andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].name").value("Games night"));
        calls.get(people.member("Bia"), "").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void aBrokenNameIsRefusedWithTheReason() throws Exception {
        for (String body : new String[] {"{}", "{\"name\":\"a\"}", "{\"name\":\"" + "a".repeat(33) + "\"}", "{\"name\":\"<b>\"}"}) {
            calls.post(ana, "", body).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.detail").isNotEmpty());
        }
        calls.get(ana, "").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void onlyWhatIsGivenChanges() throws Exception {
        String room = calls.room(ana, "Sofá");

        calls.put(ana, "/" + room, "{\"asking\":true}")
                .andExpect(jsonPath("$.name").value("Sofá")).andExpect(jsonPath("$.asking").value(true));
        calls.put(ana, "/" + room, "{\"name\":\"Sala\"}")
                .andExpect(jsonPath("$.name").value("Sala")).andExpect(jsonPath("$.asking").value(true));
    }

    @Test
    void whoSpeaksStartsWithEveryoneAndStaysUntilTheOwnerChangesIt() throws Exception {
        String room = calls.room(ana, "Sofá");
        User bia = people.in(room, "Bia", Role.MEMBER, 0);
        calls.get(ana, "").andExpect(jsonPath("$[0].voice").value("everyone"));

        for (String voice : new String[] {"streams", "nobody", "everyone", "streams"}) {
            calls.put(ana, "/" + room, "{\"voice\":\"" + voice + "\"}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.voice").value(voice)).andExpect(jsonPath("$.name").value("Sofá"));
        }
        calls.put(ana, "/" + room, "{\"name\":\"Sala\",\"asking\":true}").andExpect(jsonPath("$.voice").value("streams"));
        calls.get(bia, "").andExpect(jsonPath("$[0].voice").value("streams"));
    }

    @Test
    void anUnknownVoiceIsRefusedAndNothingChanges() throws Exception {
        String room = calls.room(ana, "Sofá");

        for (String voice : new String[] {"\"loud\"", "\"EVERYONE\"", "\"\"", "2", "true", "[]"}) {
            calls.put(ana, "/" + room, "{\"name\":\"Sala\",\"voice\":" + voice + "}").andExpect(status().isBadRequest());
        }

        calls.get(ana, "").andExpect(jsonPath("$[0].voice").value("everyone")).andExpect(jsonPath("$[0].name").value("Sofá"));
    }

    @Test
    void aFavoriteIsMineOnly() throws Exception {
        String room = calls.room(ana, "Sofá");
        User bia = people.in(room, "Bia", Role.MEMBER, 0);

        calls.put(bia, "/" + room + "/favorite", "{\"on\":true}").andExpect(jsonPath("$.favorite").value(true));

        calls.get(bia, "").andExpect(jsonPath("$[0].favorite").value(true));
        calls.get(ana, "").andExpect(jsonPath("$[0].favorite").value(false));
    }

    @Test
    void itsMembersAreListedTheLongestFirst() throws Exception {
        String room = calls.room(ana, "Sofá");
        people.in(room, "Bia", Role.MEMBER, 10);
        people.in(room, "Caio", Role.MODERATOR, 20);

        calls.get(ana, "/" + room + "/members")
                .andExpect(jsonPath("$[*].name", contains("Caio", "Bia", "Ana")))
                .andExpect(jsonPath("$[*].role", contains("MODERATOR", "MEMBER", "OWNER")));
    }

    @Test
    void aPictureIsCutFromThePhotoAndEachOneHasANewAddress() throws Exception {
        String room = calls.room(ana, "Sofá");
        byte[] photo = TestImages.png(300, 200, false);

        String first = addressOf(calls.picture(ana, room, photo, 50, 0, 200, 200).andExpect(status().isOk()));
        assertThat(first).startsWith("/api/rooms/" + room + "/picture?v=");
        calls.get(ana, "/" + room + "/picture").andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentType()).isEqualTo("image/jpeg"))
                .andExpect(result -> {
                    var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(result.getResponse().getContentAsByteArray()));
                    assertThat(image.getWidth()).isEqualTo(512);
                    assertThat(image.getHeight()).isEqualTo(512);
                });

        calls.delete(ana, "/" + room + "/picture").andExpect(jsonPath("$.picture").isEmpty());
        calls.get(ana, "/" + room + "/picture").andExpect(status().isNotFound());

        String second = addressOf(calls.picture(ana, room, photo, 0, 0, 200, 200));
        assertThat(second).as("the first one's is kept for good by whoever saw it").isNotEqualTo(first);
    }

    @Test
    void aBrokenPictureIsRefusedWithTheReason() throws Exception {
        String room = calls.room(ana, "Sofá");

        calls.picture(ana, room, "not an image".getBytes(), 0, 0, 100, 100)
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.detail").value(startsWith("That isn't")));
        calls.picture(ana, room, TestImages.png(300, 200, false), 200, 0, 200, 200).andExpect(status().isBadRequest());
        calls.get(ana, "").andExpect(jsonPath("$[0].picture").isEmpty());
    }

    private static String addressOf(org.springframework.test.web.servlet.ResultActions answer) throws Exception {
        return JsonPath.read(answer.andReturn().getResponse().getContentAsString(), "$.picture");
    }
}
