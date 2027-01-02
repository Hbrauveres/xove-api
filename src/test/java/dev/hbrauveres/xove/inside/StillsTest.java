package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.Audience;
import dev.hbrauveres.xove.events.EventHub;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.OpenApp;
import dev.hbrauveres.xove.events.Program;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.profile.TestImages;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import dev.hbrauveres.xove.stream.Still;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.user.User;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

/** Who sends a still of their screen, when, and who gets it (workspace #456). Bia shares; Ana looks from Home. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
class StillsTest {

    static final Instant NOW = Instant.parse("2027-01-01T20:00:00Z");
    static final String SCREEN = "{\"kind\":\"screen\",\"participantSid\":\"PA_1\",\"trackSid\":\"TR_1\"}";
    static final byte[] PICTURE = TestImages.jpeg(64, 36);

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }

    @Autowired MutableClock clock;
    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired LiveRooms live;
    @Autowired Stills stills;
    @Autowired EventHub hub;
    @MockitoSpyBean EventPublisher events;

    User ana;
    User bia;
    String sofa;
    /** Bia keeps her seat while her app is open. */
    OpenApp biasApp;

    @BeforeEach
    void setUp() throws Exception {
        clock.set(NOW);
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
        biasApp = new OpenApp(hub, bia.getCode());
        calls.post(bia, "/" + sofa + "/enter", null).andExpect(status().isOk());
        live.find(sofa).orElseThrow().seats().joined(bia.getCode(), "PA_1");
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());
        clearInvocations(events);
    }

    @AfterEach
    void closeEveryStream() {
        hub.stop();
        hub.start();
    }

    @Test
    void withNobodyLookingNothingIsAskedForNorTaken() throws Exception {
        send().andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("unwanted"));

        assertThat(told()).isEmpty();
        look(ana).andExpect(status().isNoContent());
    }

    @Test
    void lookingAsksItsPersonAndThenShowsWhatTheySend() throws Exception {
        look(ana).andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store"));
        assertThat(told()).containsExactly(wanted(30));
        assertThat(told().getFirst().audience()).isEqualTo(Audience.person(bia.getCode()).on(Program.APP));

        send().andExpect(status().isNoContent());

        byte[] got = look(ana).andExpect(status().isOk()).andExpect(content().contentType("image/jpeg"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(got).isNotEmpty().isNotEqualTo(PICTURE);
    }

    @Test
    void thePictureIsInNoEvent() throws Exception {
        look(ana);
        clearInvocations(events);

        send().andExpect(status().isNoContent());

        verify(events, never()).publishNow(any());
        verify(events, never()).publish(any());
        verify(events, never()).passOn(any());
    }

    @Test
    void itsPersonIsToldOnceInTenSecondsHoweverManyLook() throws Exception {
        User caio = people.in(sofa, "Caio", Role.MEMBER, 0);
        look(ana);
        look(caio);
        clock.advance(Duration.ofSeconds(9));
        look(ana);
        assertThat(told()).hasSize(1);

        clock.advance(Duration.ofSeconds(1));
        look(caio);
        assertThat(told()).containsExactly(wanted(30), wanted(30));
    }

    @Test
    void halfAMinuteAfterTheLastLookNothingIsTakenNorShown() throws Exception {
        look(ana);
        send().andExpect(status().isNoContent());
        clock.advance(Duration.ofSeconds(29));
        send().andExpect(status().isNoContent());

        clock.advance(Duration.ofSeconds(1));
        send().andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("unwanted"));
        clock.advance(Duration.ofSeconds(29));
        look(ana).andExpect(status().isNoContent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"closes Home", "closes the app"})
    void whenTheLastOneLookingGoesItStopsAtOnceAndTheStillIsDropped(String how) throws Exception {
        OpenApp anasApp = new OpenApp(hub, ana.getCode());
        look(ana);
        send().andExpect(status().isNoContent());
        clearInvocations(events);

        if (how.equals("closes Home")) {
            calls.api(ana, "DELETE", "/api/stills", null).andExpect(status().isNoContent());
        } else {
            anasApp.close();
        }

        assertThat(told()).containsExactly(wanted(0));
        assertThat(kept()).isNull();
        send().andExpect(status().isConflict());
    }

    @Test
    void whenTheLastOneLookingJustStopsAskingTheStillIsDroppedToo() throws Exception {
        look(ana);
        send().andExpect(status().isNoContent());

        clock.advance(Duration.ofSeconds(29));
        stills.forget();
        assertThat(kept()).isNotNull();

        clock.advance(Duration.ofSeconds(1));
        stills.forget();
        assertThat(kept()).isNull();
    }

    @Test
    void itGoesOnForWhoeverStillLooks() throws Exception {
        look(ana);
        look(people.in(sofa, "Caio", Role.MEMBER, 0));

        calls.api(ana, "DELETE", "/api/stills", null).andExpect(status().isNoContent());

        assertThat(told()).containsExactly(wanted(30));
        send().andExpect(status().isNoContent());
    }

    @Test
    void someoneTakenOutOfTheRoomSeesNothingAndNothingIsTakenForThem() throws Exception {
        User caio = people.in(sofa, "Caio", Role.MEMBER, 0);
        look(caio);
        send().andExpect(status().isNoContent());

        calls.delete(ana, "/" + sofa + "/members/" + caio.getCode()).andExpect(status().isOk());

        look(caio).andExpect(status().isNotFound());
        send().andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("unwanted"));
        assertThat(told()).containsExactly(wanted(30), wanted(0));
    }

    @Test
    void onlyTheRoomsMembersLookAndNobodyElseMakesItStart() throws Exception {
        look(people.member("Outside")).andExpect(status().isNotFound());
        look(people.stranger("Stranger")).andExpect(status().isForbidden());
        calls.signedOut("/" + sofa + "/streams/screen/still?of=" + bia.getCode()).andExpect(status().isUnauthorized());

        assertThat(told()).isEmpty();
    }

    @Test
    void whatIsntLiveIsNeverAskedFor() throws Exception {
        calls.get(ana, "/" + sofa + "/streams/camera/still?of=" + bia.getCode()).andExpect(status().isNotFound());
        calls.get(ana, "/" + sofa + "/streams/screen/still?of=" + ana.getCode()).andExpect(status().isNotFound());
        calls.get(ana, "/" + sofa + "/streams/screen/still").andExpect(status().isNotFound());
        calls.get(ana, "/" + sofa + "/streams/window/still?of=" + bia.getCode()).andExpect(status().isBadRequest());

        assertThat(told()).isEmpty();
    }

    @Test
    void onlyItsOwnPersonSendsOneOfALiveStream() throws Exception {
        look(ana);

        calls.still(ana, sofa, "screen", PICTURE).andExpect(status().isConflict());
        calls.post(ana, "/" + sofa + "/enter", null).andExpect(status().isOk());
        calls.still(ana, sofa, "screen", PICTURE).andExpect(status().isConflict());
        calls.still(bia, sofa, "camera", PICTURE).andExpect(status().isConflict());
        calls.still(people.member("Outside"), sofa, "screen", PICTURE).andExpect(status().isNotFound());

        look(ana).andExpect(status().isNoContent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"stops", "goes out", "is taken out", "closes the app", "the room is deleted"})
    void itIsGoneWithItsStreamHoweverThatEnds(String how) throws Exception {
        look(ana);
        send().andExpect(status().isNoContent());

        switch (how) {
            case "stops" -> calls.post(bia, "/" + sofa + "/streams/screen/stop", null).andExpect(status().isOk());
            case "goes out" -> calls.post(bia, "/" + sofa + "/exit", null).andExpect(status().isNoContent());
            case "is taken out" -> calls.delete(ana, "/" + sofa + "/members/" + bia.getCode()).andExpect(status().isOk());
            case "closes the app" -> {
                biasApp.close();
                clock.advance(Duration.ofSeconds(30));
            }
            default -> calls.delete(ana, "/" + sofa).andExpect(status().isNoContent());
        }

        look(ana).andExpect(status().isNotFound());
        assertThat(send().andReturn().getResponse().getStatus()).isIn(404, 409);
    }

    @Test
    void theNextStreamDoesntShowTheLastOnesStill() throws Exception {
        look(ana);
        send().andExpect(status().isNoContent());
        calls.post(bia, "/" + sofa + "/streams/screen/stop", null).andExpect(status().isOk());
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());

        look(ana).andExpect(status().isNoContent());
    }

    @Test
    void theSamePictureIsntSentTwiceToWhoHasIt() throws Exception {
        look(ana);
        send();
        String tag = look(ana).andReturn().getResponse().getHeader("ETag");
        String path = "/" + sofa + "/streams/screen/still?of=" + bia.getCode();

        calls.withTag(ana, path, tag).andExpect(status().isNotModified()).andExpect(content().string(""));
        calls.still(bia, sofa, "screen", TestImages.jpeg(100, 36)).andExpect(status().isNoContent());
        calls.withTag(ana, path, tag).andExpect(status().isOk());
    }

    @Test
    void tenInAMinuteAndThenTheyWait() throws Exception {
        look(ana);
        for (int i = 0; i < Stills.MOST_A_MINUTE; i++) {
            send().andExpect(status().isNoContent());
        }

        send().andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.retryAt").value("2027-01-01T20:01:00Z"));
    }

    @Test
    void aWrongPictureIsRefusedAndTheLastOneStays() throws Exception {
        look(ana);
        send().andExpect(status().isNoContent());

        calls.still(bia, sofa, "screen", TestImages.jpeg(641, 36)).andExpect(status().isContentTooLarge());
        calls.still(bia, sofa, "screen", new byte[300 * 1024]).andExpect(status().isContentTooLarge());
        calls.still(bia, sofa, "screen", TestImages.jpeg(64, 8)).andExpect(status().isUnprocessableContent());
        calls.still(bia, sofa, "screen", TestImages.png(64, 36, false)).andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.detail").value(containsString("JPEG")));
        calls.put(bia, "/" + sofa + "/streams/screen/still", "{}").andExpect(status().isUnsupportedMediaType());

        look(ana).andExpect(status().isOk());
    }

    @Test
    void turnedOffItsGoneAtOnceAndNothingIsAskedForNorTaken() throws Exception {
        look(ana);
        send().andExpect(status().isNoContent());

        preview(bia, false).andExpect(status().isNoContent());
        clearInvocations(events);
        clock.advance(Stills.TOLD);

        assertThat(kept()).isNull();
        look(ana).andExpect(status().isNoContent()).andExpect(content().string(""));
        assertThat(told()).isEmpty();
        send().andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("unwanted"));
        assertThat(previewFromOutside()).as("a still doesn't turn it on").isFalse();
    }

    /** It was sent before, and its picture is still coming in when its person turns it off. */
    @Test
    void aStillThatWasOnItsWayDoesntBringItBack() throws Exception {
        look(ana);
        InputStream slow = new ByteArrayInputStream(PICTURE) {
            @Override
            public byte[] readNBytes(int most) throws IOException {
                stills.preview(bia, sofa, StreamKind.SCREEN, false);
                return super.readNBytes(most);
            }
        };

        assertThatThrownBy(() -> stills.send(bia, sofa, StreamKind.SCREEN, slow)).isInstanceOf(Stills.Unwanted.class);

        assertThat(kept()).isNull();
        assertThat(previewFromOutside()).isFalse();
    }

    @Test
    void turnedOnAgainItComesAsBefore() throws Exception {
        preview(bia, false);
        preview(bia, true).andExpect(status().isNoContent());

        assertThat(previewFromOutside()).isTrue();
        look(ana).andExpect(status().isNoContent());
        assertThat(told()).containsExactly(wanted(30));
        send().andExpect(status().isNoContent());
        look(ana).andExpect(status().isOk());
    }

    @Test
    void bothChangesAreToldToTheRoomsMembersOnceEach() throws Exception {
        preview(bia, false);
        preview(bia, false);
        preview(bia, true);

        ArgumentCaptor<XoveEvent> all = ArgumentCaptor.forClass(XoveEvent.class);
        verify(events, atLeast(0)).publishNow(all.capture());
        assertThat(all.getAllValues().stream().filter(XoveEvent.RoomNow.class::isInstance).map(XoveEvent.RoomNow.class::cast)
                .map(now -> now.streams().getFirst().preview())).containsExactly(false, true);
    }

    @Test
    void aStreamCanStartOffAndStaysAsItWasWhenItsAppSaysItAgain() throws Exception {
        calls.post(bia, "/" + sofa + "/streams/screen/stop", null).andExpect(status().isOk());
        calls.post(bia, "/" + sofa + "/streams", SCREEN.replace("}", ",\"preview\":false}")).andExpect(status().isOk());
        assertThat(previewFromOutside()).isFalse();

        calls.post(bia, "/" + sofa + "/streams", SCREEN.replace("TR_1", "TR_2")).andExpect(status().isOk());
        calls.post(bia, "/" + sofa + "/streams/screen/settings", "{\"quality\":\"720p\",\"mode\":\"sharp\"}").andExpect(status().isOk());
        assertThat(previewFromOutside()).isFalse();

        calls.post(bia, "/" + sofa + "/streams/screen/stop", null).andExpect(status().isOk());
        calls.post(bia, "/" + sofa + "/streams", SCREEN).andExpect(status().isOk());
        assertThat(previewFromOutside()).as("the next one").isTrue();
    }

    @Test
    void onlyItsPersonTurnsItOffAndSaysWhich() throws Exception {
        preview(ana, false).andExpect(status().isConflict());
        calls.put(bia, "/" + sofa + "/streams/camera/preview", "{\"on\":false}").andExpect(status().isConflict());
        calls.put(bia, "/" + sofa + "/streams/screen/preview", "{}").andExpect(status().isBadRequest());

        assertThat(previewFromOutside()).isTrue();
    }

    private ResultActions preview(User who, boolean on) throws Exception {
        return calls.put(who, "/" + sofa + "/streams/screen/preview", "{\"on\":" + on + "}");
    }

    /** As the room's list and the room from outside say it, which is the same. */
    private boolean previewFromOutside() throws Exception {
        String outside = calls.get(ana, "/" + sofa + "/outside").andReturn().getResponse().getContentAsString();
        boolean preview = JsonPath.read(outside, "$.streams[0].preview");
        calls.get(ana, "").andExpect(jsonPath("$[0].streams[0].preview").value(preview));
        return preview;
    }

    private Still kept() {
        return live.find(sofa).orElseThrow().streams().all().getFirst().still();
    }

    private ResultActions look(User who) throws Exception {
        return calls.get(who, "/" + sofa + "/streams/screen/still?of=" + bia.getCode());
    }

    private ResultActions send() throws Exception {
        return calls.still(bia, sofa, "screen", PICTURE);
    }

    private XoveEvent.StillWanted wanted(long seconds) {
        return new XoveEvent.StillWanted(bia.getCode(), sofa, "screen", seconds);
    }

    /** What the sharer's apps were told. */
    private List<XoveEvent.StillWanted> told() {
        ArgumentCaptor<XoveEvent> all = ArgumentCaptor.forClass(XoveEvent.class);
        verify(events, atLeast(0)).publishNow(all.capture());
        return all.getAllValues().stream().filter(XoveEvent.StillWanted.class::isInstance)
                .map(XoveEvent.StillWanted.class::cast).toList();
    }
}
