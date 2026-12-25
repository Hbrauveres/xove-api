package dev.hbrauveres.xove.stream;

import static dev.hbrauveres.xove.stream.StreamKind.CAMERA;
import static dev.hbrauveres.xove.stream.StreamKind.SCREEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The offered qualities, from XOVE_SCREEN_QUALITIES and XOVE_CAMERA_QUALITIES (spec 0386). */
class StreamQualitiesTest {

    private static String fitted(StreamQualities offered, StreamKind kind, String quality) {
        return offered.fit(kind, new StreamSettings(quality, "sharp")).quality();
    }

    @Test
    void anOfferedQualityStaysAndTheModeIsKept() {
        var offered = StreamQualities.parse("1080p:12,720p:3.5", "720p:4");
        assertThat(offered.fit(SCREEN, new StreamSettings("720p", "sharp")))
                .isEqualTo(new StreamSettings("720p", "sharp"));
    }

    @Test
    void oneThatIsNotOfferedBecomesTheNearest() {
        var offered = StreamQualities.parse("1080p:12,720p:3.5", "720p:4");
        assertThat(fitted(offered, SCREEN, "480p")).isEqualTo("720p");
        assertThat(fitted(offered, CAMERA, "480p")).isEqualTo("720p");
        var other = StreamQualities.parse("1080p:8,480p:2", "480p:2");
        assertThat(fitted(other, SCREEN, "720p")).isEqualTo("480p");
        assertThat(fitted(other, CAMERA, "720p")).isEqualTo("480p");
    }

    @Test
    void aBadSettingStopsTheApi() {
        for (String wrong : new String[] {"", "4k:20", "720p", "720p:0", "720p:-1", "720p:x", "720p:4,720p:2"}) {
            assertThatThrownBy(() -> StreamQualities.parse(wrong, "720p:4"))
                    .as(wrong)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("XOVE_SCREEN_QUALITIES");
        }
        assertThatThrownBy(() -> StreamQualities.parse("720p:4", "1080p:8"))
                .hasMessageContaining("XOVE_CAMERA_QUALITIES");
    }
}
