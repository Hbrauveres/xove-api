package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.livekit.VideoRooms;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import dev.hbrauveres.xove.stream.CoverTest;
import dev.hbrauveres.xove.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** A room seen by a member who isn't in it, and by everyone else (workspace spec 0457, ADR-0166). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
class OutsideTest {

    static final String SCREEN = "{\"kind\":\"screen\",\"participantSid\":\"PA_1\",\"trackSid\":\"TR_1\"}";

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired LiveRooms live;
    @MockitoSpyBean EventPublisher events;
    @MockitoSpyBean VideoRooms video;

    User ana;
    User bia;
    String sofa;

    @BeforeEach
    void setUp() throws Exception {
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
    }

    static String cover(int grey) {
        return "{\"cover\":\"" + CoverTest.of(grey).colours() + "\"}";
    }

    @Test
    void aMemberSeesWhoIsInAndWhatTheyShareAndTakesNoSeat() throws Exception {
        calls.get(ana, "/" + sofa + "/outside").andExpect(status().isOk())
                .andExpect(jsonPath("$.people", hasSize(0))).andExpect(jsonPath("$.total").isNumber());
        calls.post(bia, "/" + sofa + "/enter", null);
        calls.post(bia, "/" + sofa + "/streams", SCREEN);

        String seen = calls.get(ana, "/" + sofa + "/outside").andExpect(status().isOk())
                .andExpect(jsonPath("$.taken").value(1)).andExpect(jsonPath("$.waiting").value(0))
                .andExpect(jsonPath("$.people", hasSize(1))).andExpect(jsonPath("$.people[0].name").value("Bia"))
                .andExpect(jsonPath("$.streams", hasSize(1))).andExpect(jsonPath("$.streams[0].kind").value("screen"))
                .andExpect(jsonPath("$.streams[0].code").value(bia.getCode()))
                .andExpect(jsonPath("$.streams[0].cover").value(nullValue()))
                .andReturn().getResponse().getContentAsString();

        assertThat(seen).as("nothing that leads to the video").doesNotContain("PA_1", "TR_1");
        assertThat(live.whereIs(ana.getCode())).isEmpty();
        calls.post(ana, "/" + sofa + "/video", null).andExpect(status().isConflict());
    }

    @Test
    void whoIsNotAMemberSeesNoRoom() throws Exception {
        User stranger = people.member("Zeca");

        calls.get(stranger, "/" + sofa + "/outside").andExpect(status().isNotFound());
        calls.put(stranger, "/" + sofa + "/streams/screen/cover", cover(9)).andExpect(status().isNotFound());
    }

    @Test
    void aNewNameShowsAndItsMembersAreToldToAskAgain() throws Exception {
        calls.post(bia, "/" + sofa + "/enter", null);
        clearInvocations(events);

        calls.api(bia, "PUT", "/api/me/profile", "{\"name\":\"Bia Lima\",\"about\":\"\",\"accounts\":[]}")
                .andExpect(status().isOk());

        verify(events).publishNow(argThat(told -> told instanceof XoveEvent.RoomNow now && now.code().equals(sofa)));
        calls.get(ana, "/" + sofa + "/outside").andExpect(jsonPath("$.people[0].name").value("Bia Lima"));
    }

    @Test
    void onlyItsPersonGivesAStreamItsCover() throws Exception {
        calls.post(ana, "/" + sofa + "/enter", null);
        calls.post(bia, "/" + sofa + "/enter", null);
        calls.post(bia, "/" + sofa + "/streams", SCREEN);

        calls.put(ana, "/" + sofa + "/streams/screen/cover", cover(9)).andExpect(status().isConflict());
        calls.put(bia, "/" + sofa + "/streams/camera/cover", cover(9)).andExpect(status().isConflict());
        calls.put(bia, "/" + sofa + "/streams/window/cover", cover(9)).andExpect(status().isBadRequest());
        calls.put(bia, "/" + sofa + "/streams/screen/cover", "{\"cover\":\"AAAA\"}").andExpect(status().isBadRequest());
        calls.put(bia, "/" + sofa + "/streams/screen/cover", "{}").andExpect(status().isBadRequest());
        calls.put(bia, "/" + sofa + "/streams/screen/cover", cover(9)).andExpect(status().isNoContent());

        calls.get(ana, "/" + sofa + "/outside")
                .andExpect(jsonPath("$.streams[0].cover").value(CoverTest.of(9).colours()));
    }

    @Test
    void aStreamThatStartsAgainAfterItEndedHasNoOldCover() throws Exception {
        calls.post(bia, "/" + sofa + "/enter", null);
        calls.post(bia, "/" + sofa + "/streams", SCREEN);
        calls.put(bia, "/" + sofa + "/streams/screen/cover", cover(9));
        calls.post(bia, "/" + sofa + "/streams", SCREEN);
        calls.get(ana, "/" + sofa + "/outside")
                .andExpect(jsonPath("$.streams[0].cover").value(CoverTest.of(9).colours()));

        calls.post(bia, "/" + sofa + "/streams/screen/stop", null);
        calls.post(bia, "/" + sofa + "/streams", SCREEN);

        calls.get(ana, "/" + sofa + "/outside").andExpect(jsonPath("$.streams[0].cover").value(nullValue()));
    }
}
