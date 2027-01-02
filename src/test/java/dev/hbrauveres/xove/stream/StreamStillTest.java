package dev.hbrauveres.xove.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.hbrauveres.xove.MutableClock;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A stream's still lives and dies with it, whatever way it ends (workspace #456). */
class StreamStillTest {

    static final String ANA = "ANA00001";
    static final SharingConnection FIRST = new SharingConnection("PA_1", "TR_1");
    static final SharingConnection ANOTHER = new SharingConnection("PA_1", "TR_2");

    final MutableClock clock = new MutableClock(Instant.parse("2027-01-01T20:00:00Z"));
    final Streams streams = new Streams(6, StreamQualities.parse("1080p:12,720p:3.5", "720p:4"), clock);
    final Still still = new Still(new byte[] {1, 2, 3}, clock.instant());
    Stream screen;

    @BeforeEach
    void setUp() {
        screen = start(FIRST);
        streams.still(screen, still);
    }

    @Test
    void onlyTheNewestIsKept() {
        Still newer = new Still(new byte[] {4}, clock.instant());
        streams.still(screen, newer);

        assertThat(kept()).isSameAs(newer);
    }

    @Test
    void itStaysWhenOnlyTheSettingsOrTheCoverChange() {
        streams.changeSettings(ANA, StreamKind.SCREEN, StreamSettings.defaultFor(StreamKind.SCREEN));
        streams.cover(ANA, StreamKind.SCREEN, CoverTest.of(9));
        start(FIRST);

        assertThat(kept()).isSameAs(still);
    }

    @Test
    void anotherConnectionHasNone() {
        start(ANOTHER);

        assertThat(kept()).isNull();
    }

    @Test
    void oneThatArrivesAfterItsStreamEndedIsntTaken() {
        streams.stop(ANA, StreamKind.SCREEN);
        assertThatThrownBy(() -> streams.still(screen, still)).isInstanceOf(NotYourStreamException.class);

        // Not even by the next one of the same kind.
        start(ANOTHER);
        assertThatThrownBy(() -> streams.still(screen, still)).isInstanceOf(NotYourStreamException.class);
        assertThat(kept()).isNull();
    }

    @Test
    void turnedOffItHasNoneAndTakesNone() {
        streams.preview(ANA, StreamKind.SCREEN, false);
        assertThat(kept()).isNull();

        assertThat(streams.still(screen, still)).isFalse();
        start(ANOTHER);
        assertThat(streams.still(streams.find(ANA, StreamKind.SCREEN).orElseThrow(), still)).isFalse();
        assertThat(kept()).isNull();
    }

    @Test
    void theSamePictureHasTheSameTag() {
        assertThat(new Still(new byte[] {1, 2, 3}, clock.instant().plusSeconds(9)).tag()).isEqualTo(still.tag());
        assertThat(new Still(new byte[] {1, 2, 4}, clock.instant()).tag()).isNotEqualTo(still.tag());
    }

    private Stream start(SharingConnection connection) {
        return streams.start(ANA, StreamKind.SCREEN, connection, StreamSettings.defaultFor(StreamKind.SCREEN));
    }

    private Still kept() {
        return streams.find(ANA, StreamKind.SCREEN).orElseThrow().still();
    }
}
