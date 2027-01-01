package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.livekit.VideoRooms;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import dev.hbrauveres.xove.user.User;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.json.JsonCompareMode;

/** Going into rooms through HTTP, with their streams and the pass to their video (workspace spec 0448). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = {
        "xove.livekit.url=ws://localhost:1",
        "xove.livekit.api-key=APItest",
        "xove.livekit.api-secret=0123456789abcdef0123456789abcdef0123456789abcdef", // gitleaks:allow (fake test value)
        "xove.livekit.room=test"
})
class InsideControllerTest {

    static final String SCREEN = "{\"kind\":\"screen\",\"participantSid\":\"PA_1\",\"trackSid\":\"TR_1\"}";

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired LiveRooms live;
    @MockitoSpyBean EventPublisher events;
    @MockitoSpyBean VideoRooms video;

    User ana;
    User bia;
    String sofa;
    String games;

    @BeforeEach
    void setUp() throws Exception {
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        games = calls.room(ana, "Games");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
    }

    @Test
    void whoGoesInHasASeatAndTheListSaysHowManyAreInAndWhetherSomeoneIsLive() throws Exception {
        calls.post(bia, "/" + sofa + "/enter", null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("in"));
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk())
                .andExpect(jsonPath("$.streams", hasSize(1)))
                .andExpect(jsonPath("$.streams[0].name").value("Bia"))
                .andExpect(jsonPath("$.here", hasSize(1)));

        calls.get(ana, "").andExpect(jsonPath("$[0].people").value(1)).andExpect(jsonPath("$[0].live").value(true))
                .andExpect(jsonPath("$[1].people").value(0)).andExpect(jsonPath("$[1].live").value(false));
    }

    @Test
    void theListSaysWhoIsInEachRoomAndWhatTheyShareToItsMembersOnly() throws Exception {
        User other = people.member("Outra");
        String theirs = calls.room(other, "Outra sala");
        calls.post(bia, "/" + sofa + "/enter", null);
        calls.post(bia, "/" + sofa + "/streams", SCREEN);

        String mine = calls.get(ana, "")
                .andExpect(jsonPath("$[0].here", hasSize(1)))
                .andExpect(jsonPath("$[0].here[0].code").value(bia.getCode()))
                .andExpect(jsonPath("$[0].here[0].name").value("Bia"))
                .andExpect(jsonPath("$[0].streams", hasSize(1)))
                .andExpect(jsonPath("$[0].streams[0].code").value(bia.getCode()))
                .andExpect(jsonPath("$[0].streams[0].kind").value("screen"))
                .andExpect(jsonPath("$[1].here", hasSize(0))).andExpect(jsonPath("$[1].streams", hasSize(0)))
                .andReturn().getResponse().getContentAsString();
        assertThat(mine).as("nothing that leads to the video").doesNotContain("PA_1", "TR_1");

        String others = calls.get(other, "").andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].code").value(theirs)).andExpect(jsonPath("$[0].here", hasSize(0)))
                .andReturn().getResponse().getContentAsString();
        assertThat(others).doesNotContain(bia.getCode(), sofa);
        calls.signedOut("").andExpect(status().isUnauthorized());
    }

    @Test
    void aStreamIsChangedAndEndedInItsRoom() throws Exception {
        calls.post(ana, "/" + sofa + "/enter", null);
        calls.post(ana, "/" + sofa + "/streams", SCREEN);

        calls.post(ana, "/" + sofa + "/streams/screen/settings", "{\"quality\":\"720p\",\"mode\":\"smooth\"}")
                .andExpect(jsonPath("$.streams[0].settings.quality").value("720p"));
        calls.put(ana, "/" + sofa + "/watching", "{\"sharerCode\":\"" + ana.getCode() + "\",\"kind\":\"screen\"}")
                .andExpect(status().isNoContent());
        assertThat(live.whereIs(ana.getCode()).orElseThrow().view().watching()).hasSize(1);
        calls.post(ana, "/" + sofa + "/streams/screen/stop", null).andExpect(jsonPath("$.streams", hasSize(0)));
    }

    @Test
    void goingIntoAnotherRoomEndsWhatIHadInTheFirst() throws Exception {
        calls.post(ana, "/" + sofa + "/enter", null);
        calls.post(ana, "/" + sofa + "/streams", SCREEN);

        calls.post(ana, "/" + games + "/enter", null).andExpect(jsonPath("$.status").value("in"));

        calls.post(ana, "/" + sofa + "/video", null).andExpect(status().isConflict());
        calls.get(ana, "").andExpect(jsonPath("$[0].people").value(0)).andExpect(jsonPath("$[0].live").value(false))
                .andExpect(jsonPath("$[1].people").value(1));
    }

    @Test
    void thePassIsForThatRoomsVideoAndLastsTwoMinutes() throws Exception {
        calls.post(ana, "/" + sofa + "/enter", null);

        String answer = calls.post(ana, "/" + sofa + "/video", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.room").value("test-" + sofa))
                .andExpect(jsonPath("$.identity").value(ana.getCode()))
                .andReturn().getResponse().getContentAsString();

        JWTClaimsSet pass = SignedJWT.parse(JsonPath.<String>read(answer, "$.token")).getJWTClaimsSet();
        assertThat(Duration.between(Instant.now(), pass.getExpirationTime().toInstant()))
                .isBetween(Duration.ofSeconds(100), Duration.ofSeconds(120));
        assertThat((Map<String, Object>) pass.getJSONObjectClaim("video")).containsEntry("room", "test-" + sofa)
                .doesNotContainKeys("roomAdmin", "roomCreate");
    }

    @Test
    void aRequestOlderThanMyLastChoiceIsRefusedAndSaysWhenThatWas() throws Exception {
        long told = live.whereabouts(ana.getCode()).started();
        String moved = calls.post(ana, "/" + sofa + "/enter", null, "test-app 2 " + told).andExpect(status().isOk())
                .andExpect(header().exists("X-Xove-Moved")).andReturn().getResponse().getHeader("X-Xove-Moved");

        calls.post(ana, "/" + games + "/enter", null, "test-app 1 " + told).andExpect(status().isPreconditionFailed())
                .andExpect(header().string("X-Xove-Moved", moved))
                .andExpect(jsonPath("$.detail").value("You chose something else since."));
        calls.post(ana, "/" + sofa + "/exit", null, "other-app 1 " + told).andExpect(status().isPreconditionFailed());
        assertThat(live.whereIs(ana.getCode()).orElseThrow().room()).isEqualTo(sofa);

        calls.post(ana, "/" + sofa + "/exit", null, "other-app 2 " + moved).andExpect(status().isNoContent())
                .andExpect(header().exists("X-Xove-Moved"));
        assertThat(live.whereIs(ana.getCode())).isEmpty();
        calls.post(ana, "/" + sofa + "/enter", null, "nonsense").andExpect(status().isBadRequest());
    }

    @Test
    void aRoomThatSaysNoMakesWhatWasAskedBeforeOld() throws Exception {
        long told = live.whereabouts(bia.getCode()).started();
        calls.post(bia, "/" + games + "/enter", null, "test-app 2 " + told).andExpect(status().isNotFound());

        calls.post(bia, "/" + sofa + "/enter", null, "test-app 1 " + told).andExpect(status().isPreconditionFailed());

        assertThat(live.whereIs(bia.getCode())).isEmpty();
    }

    @Test
    void whoSaysNothingOfTheirRequestIsAnsweredAsAlways() throws Exception {
        calls.post(ana, "/" + sofa + "/enter", null).andExpect(status().isOk())
                .andExpect(header().doesNotExist("X-Xove-Moved"))
                .andExpect(content().json("{\"status\":\"in\"}", JsonCompareMode.STRICT));
        calls.post(ana, "/" + sofa + "/exit", null).andExpect(status().isNoContent())
                .andExpect(header().doesNotExist("X-Xove-Moved"));
    }

    @Test
    void whoIsNoLongerAMemberIsOutAtOnceHoweverItHappened() throws Exception {
        calls.post(bia, "/" + sofa + "/enter", null);
        calls.delete(ana, "/" + sofa + "/members/" + bia.getCode()).andExpect(status().isOk());
        assertThat(live.whereIs(bia.getCode())).isEmpty();

        User caio = people.in(sofa, "Caio", Role.MEMBER, 0);
        calls.post(caio, "/" + sofa + "/enter", null);
        calls.post(caio, "/" + sofa + "/leave", null).andExpect(status().isNoContent());
        assertThat(live.whereIs(caio.getCode())).isEmpty();

        calls.post(ana, "/" + games + "/enter", null);
        calls.delete(ana, "/" + games).andExpect(status().isNoContent());
        assertThat(live.whereIs(ana.getCode())).isEmpty();
        org.mockito.Mockito.verify(video).close(games);
    }
}
