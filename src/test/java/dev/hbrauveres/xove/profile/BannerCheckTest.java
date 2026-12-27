package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class BannerCheckTest {

    static BannerColour colour(String hex, Integer strength, Double x, Double y) {
        return new BannerColour(hex, strength, x, y);
    }

    static BannerColour ok() {
        return colour("#7b3fd6", 70, 22.0, 30.0);
    }

    static BannerLook colours(String type, List<BannerColour> list) {
        return new BannerLook("colours", new BannerColours(type, list), null);
    }

    @Test
    void takesOneToThreeColoursAtTheEdgesOfTheirRanges() {
        assertThatCode(() -> BannerCheck.check(colours("spots", List.of(ok())), null, false)).doesNotThrowAnyException();
        assertThatCode(() -> BannerCheck.check(colours("bars", List.of(
                colour("#000000", 0, 0.0, 0.0), colour("#FFFFFF", 100, 100.0, 100.0), colour("#a1B2c3", 50, 50.5, 49.5))),
                null, false)).doesNotThrowAnyException();
    }

    @Test
    void imageNeedsAKeptPictureAndKeepsTheColoursSentWithIt() {
        BannerLook image = new BannerLook("image", new BannerColours("spots", List.of(ok())), null);
        assertThatCode(() -> BannerCheck.check(image, null, true)).doesNotThrowAnyException();
        assertThatThrownBy(() -> BannerCheck.check(image, null, false))
                .isInstanceOf(BannerCheck.Refused.class).hasMessageContaining("no picture");
    }

    @Test
    void coloursWithoutAnyAreRefusedButKeptOnesAreEnough() {
        BannerLook bare = new BannerLook("colours", null, null);
        assertThatThrownBy(() -> BannerCheck.check(bare, null, true)).isInstanceOf(BannerCheck.Refused.class);
        assertThatCode(() -> BannerCheck.check(bare, new BannerColours("spots", List.of(ok())), false))
                .doesNotThrowAnyException();
    }

    @Test
    void thePixelsAloneNeedNothingElse() {
        assertThatCode(() -> BannerCheck.check(new BannerLook(null, null, false), null, false))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> BannerCheck.check(new BannerLook(null, null, null), null, true))
                .isInstanceOf(BannerCheck.Refused.class);
    }

    static Stream<Arguments> broken() {
        return Stream.of(
                Arguments.of("no shows", new BannerLook(null, new BannerColours("spots", List.of(ok())), null)),
                Arguments.of("no shows, with pixels", new BannerLook(null, new BannerColours("spots", List.of(ok())), true)),
                Arguments.of("unknown shows", new BannerLook("video", new BannerColours("spots", List.of(ok())), null)),
                Arguments.of("unknown type", colours("waves", List.of(ok()))),
                Arguments.of("no type", colours(null, List.of(ok()))),
                Arguments.of("no colours", colours("spots", List.of())),
                Arguments.of("4 colours", colours("spots", List.of(ok(), ok(), ok(), ok()))),
                Arguments.of("not hex", colours("spots", List.of(colour("purple", 70, 1.0, 1.0)))),
                Arguments.of("short hex", colours("spots", List.of(colour("#fff", 70, 1.0, 1.0)))),
                Arguments.of("hex with CSS after it", colours("spots", List.of(colour("#ffffff;x", 70, 1.0, 1.0)))),
                Arguments.of("strength under 0", colours("spots", List.of(colour("#ffffff", -1, 1.0, 1.0)))),
                Arguments.of("strength over 100", colours("spots", List.of(colour("#ffffff", 101, 1.0, 1.0)))),
                Arguments.of("no strength", colours("spots", List.of(colour("#ffffff", null, 1.0, 1.0)))),
                Arguments.of("x over 100", colours("spots", List.of(colour("#ffffff", 50, 100.1, 1.0)))),
                Arguments.of("y under 0", colours("spots", List.of(colour("#ffffff", 50, 1.0, -0.1)))),
                Arguments.of("no place", colours("spots", List.of(colour("#ffffff", 50, null, 1.0)))),
                Arguments.of("NaN place", colours("spots", List.of(colour("#ffffff", 50, Double.NaN, 1.0)))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("broken")
    void refusesALookThatBreaksARule(String why, BannerLook look) {
        assertThatThrownBy(() -> BannerCheck.check(look, null, true)).isInstanceOf(BannerCheck.Refused.class);
    }
}
