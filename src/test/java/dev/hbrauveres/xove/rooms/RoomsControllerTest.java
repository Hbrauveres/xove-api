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
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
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
    @Autowired EntityManager entities;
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
    void aDescriptionIsOptionalStaysUntilChangedAndAnEmptyOneRemovesIt() throws Exception {
        String room = calls.room(ana, "Sofá");
        calls.get(ana, "").andExpect(jsonPath("$[0].description").isEmpty());

        calls.put(ana, "/" + room, "{\"description\":\"  Filmes   de sexta 🎬 \"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Filmes de sexta 🎬"));
        calls.put(ana, "/" + room, "{\"name\":\"Sala\"}").andExpect(jsonPath("$.description").value("Filmes de sexta 🎬"));
        calls.put(ana, "/" + room, "{\"description\":\"um\\ndois\"}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("A description is one line."));
        calls.get(ana, "").andExpect(jsonPath("$[0].description").value("Filmes de sexta 🎬"));
        calls.put(ana, "/" + room, "{\"description\":\" \"}").andExpect(jsonPath("$.description").isEmpty());
    }

    @Test
    void theListAsksTheDatabaseAsMuchForManyRoomsAsForOne() throws Exception {
        String first = calls.room(ana, "Um");
        long one = queriesOfTheList();

        for (String name : new String[] {"Dois", "Três", "Quatro"}) {
            calls.room(ana, name);
        }
        asks(people.member("Bia"), first);
        asks(people.member("Caio"), first);

        assertThat(queriesOfTheList()).isEqualTo(one);
        calls.get(ana, "").andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[?(@.name == 'Um')].asks").value(2))
                .andExpect(jsonPath("$[?(@.name == 'Dois')].asks").value(0));
    }

    private void asks(User person, String room) throws Exception {
        calls.put(ana, "/" + room, "{\"asking\":true}");
        calls.api(person, "POST", "/api/doors/" + room + "/ask", "{}").andExpect(status().is2xxSuccessful());
    }

    private long queriesOfTheList() throws Exception {
        // What's read is read from the database, not from this test's own transaction.
        entities.flush();
        entities.clear();
        Statistics counted = entities.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        counted.setStatisticsEnabled(true);
        try {
            counted.clear();
            calls.get(ana, "").andExpect(status().isOk());
            return counted.getPrepareStatementCount();
        } finally {
            counted.setStatisticsEnabled(false);
        }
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
