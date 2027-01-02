package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.profile.TestImages;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** The rooms two people share, for the profile page: never one the reader isn't in (workspace #436). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class SharedRoomsTest {

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired UserService users;
    @MockitoSpyBean EventPublisher events;

    User ana;
    User bia;
    String sofa;
    String games;

    /** Bia's own room, and two with Ana, who has one without her. */
    @BeforeEach
    void setUp() throws Exception {
        ana = people.member("Ana");
        bia = people.member("Bia");
        sofa = calls.room(ana, "Sofá");
        people.put(sofa, bia, Role.MODERATOR, 0);
        games = calls.room(bia, "Games");
        people.put(games, ana, Role.MEMBER, 30);
        calls.room(ana, "Only Ana's");
        calls.room(bia, "Only Bia's");
    }

    @Test
    void onlyThoseBothAreInInMyOrderWithTheOthersRole() throws Exception {
        calls.picture(ana, sofa, TestImages.png(64, 64, false), 0, 0, 64, 64).andExpect(status().isOk());

        String read = rooms(ana, bia).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code", contains(games, sofa)))
                .andExpect(jsonPath("$[*].name", contains("Games", "Sofá")))
                .andExpect(jsonPath("$[*].role", contains("OWNER", "MODERATOR")))
                .andExpect(jsonPath("$[0].picture").isEmpty())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<Map<String, Object>>read(read, "$[1]")).containsOnlyKeys("code", "name", "picture", "role");
        calls.api(ana, "GET", JsonPath.read(read, "$[1].picture"), null).andExpect(status().isOk());

        rooms(bia, ana).andExpect(jsonPath("$[*].code", contains(sofa, games)))
                .andExpect(jsonPath("$[*].role", contains("OWNER", "MEMBER")));
    }

    @Test
    void withNoneInCommonItIsAsForSomeoneWithNoRooms() throws Exception {
        User outside = people.member("Outside");
        User alone = people.member("Alone");

        for (User other : List.of(bia, alone)) {
            rooms(outside, other).andExpect(status().isOk()).andExpect(content().string("[]"));
        }
    }

    @Test
    void anAdminOfXoveSeesNoMoreThanAnyone() throws Exception {
        User admin = users.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);

        rooms(admin, bia).andExpect(status().isOk()).andExpect(content().string("[]"));
    }

    @Test
    void mineAreAllMyRoomsWithMyRole() throws Exception {
        rooms(ana, ana).andExpect(jsonPath("$[*].name", contains("Games", "Sofá", "Only Ana's")))
                .andExpect(jsonPath("$[*].role", contains("MEMBER", "OWNER", "OWNER")));
    }

    @Test
    void aRoomOneOfUsLeftIsNoLongerThere() throws Exception {
        calls.post(ana, "/" + games + "/leave", null).andExpect(status().isNoContent());

        rooms(ana, bia).andExpect(jsonPath("$[*].code", contains(sofa)));
        rooms(bia, ana).andExpect(jsonPath("$[*].code", contains(sofa)));
    }

    @Test
    void noOneHasThatCodeAndOnlyMembersRead() throws Exception {
        User stranger = people.stranger("Stranger");

        calls.api(ana, "GET", "/api/people/ZZZZ-ZZZZ/rooms", null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No one has this code"));
        rooms(ana, stranger).andExpect(status().isNotFound());
        rooms(stranger, ana).andExpect(status().isForbidden());
    }

    private ResultActions rooms(User reader, User person) throws Exception {
        return calls.api(reader, "GET", "/api/people/" + person.getCode().toLowerCase() + "/rooms", null);
    }
}
