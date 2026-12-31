package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What a tab reads of each event: its fields, never whom it's for. */
class XoveEventTest {

    final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    @Test
    void everyKindOfEventHasItsOwnName() {
        Set<String> names = new HashSet<>();
        for (Class<?> kind : XoveEvent.class.getPermittedSubclasses()) {
            assertThat(kind.isRecord()).as(kind.getSimpleName()).isTrue();
            assertThat(names.add(XoveEvent.nameOf(kind))).as(kind.getSimpleName()).isTrue();
        }
        assertThat(names).hasSize(XoveEvent.class.getPermittedSubclasses().length);
    }

    @Test
    void aPersonsEventDoesNotRepeatWhoItsFor() {
        String seat = json.writeValueAsString(XoveEvent.SeatUpdated.of("K7Q4M2XP", SeatStatus.waiting(2), null));
        assertThat(json.readTree(seat)).isEqualTo(json.readTree("{\"status\":\"waiting\",\"place\":2}"));
        String access = json.writeValueAsString(new XoveEvent.AccessUpdated("K7Q4M2XP", UserStatus.MEMBER));
        assertThat(access).isEqualTo("{\"status\":\"MEMBER\"}");
    }

    @Test
    void insideOneRoomAnEventIsTheSameAndSaysWhichRoom() {
        var ended = new XoveEvent.InRoom("ROOM0001", new XoveEvent.StreamEnded("K7Q4M2XP", "screen"));
        assertThat(ended.type()).isEqualTo("stream.ended");
        assertThat(ended.audience()).isEqualTo(Audience.inside("ROOM0001"));
        assertThat(json.readTree(json.writeValueAsString(ended)))
                .isEqualTo(json.readTree("{\"room\":\"ROOM0001\",\"code\":\"K7Q4M2XP\",\"kind\":\"screen\"}"));

        var seat = new XoveEvent.InRoom("ROOM0001", XoveEvent.SeatUpdated.of("K7Q4M2XP", SeatStatus.waiting(2), null));
        assertThat(seat.audience()).as("where I stand is only mine").isEqualTo(Audience.person("K7Q4M2XP").on(Program.APP));
        assertThat(json.readTree(json.writeValueAsString(seat)))
                .isEqualTo(json.readTree("{\"room\":\"ROOM0001\",\"status\":\"waiting\",\"place\":2}"));
    }

    @Test
    void noSeatIsOut() {
        XoveEvent.SeatUpdated out = XoveEvent.SeatUpdated.of("K7Q4M2XP", null, null);
        assertThat(out.status()).isEqualTo("out");
        assertThat(out.audience()).isEqualTo(Audience.person("K7Q4M2XP").on(Program.WEB));
    }

    @Test
    void aStreamCarriesWhatTheRoomShows() {
        String stream = json.writeValueAsString(new XoveEvent.StreamEnded("K7Q4M2XP", "screen"));
        assertThat(json.readTree(stream)).isEqualTo(json.readTree("{\"code\":\"K7Q4M2XP\",\"kind\":\"screen\"}"));
        assertThat(Arrays.stream(XoveEvent.StreamUpdated.class.getRecordComponents()).map(c -> c.getName()))
                .containsExactly("kind", "code", "name", "picture", "since", "settings");
        assertThat(new XoveEvent.PersonArrived("K7Q4M2XP", "Ana", null, Instant.EPOCH).audience())
                .isEqualTo(Audience.seated());
    }
}
