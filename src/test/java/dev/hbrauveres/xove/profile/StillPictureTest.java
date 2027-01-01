package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What the API takes as a still of someone's screen, and what it does with it (workspace #456). */
class StillPictureTest {

    @Test
    void itIsDrawnAgainWithNothingElseThatCameInTheFile() throws Exception {
        byte[] sent = TestImages.jpegWithLocation(640, 360);

        byte[] kept = StillPicture.from(sent);

        assertThat(TestImages.holdsSecret(sent)).isTrue();
        assertThat(TestImages.holdsSecret(kept)).isFalse();
        var image = ImageIO.read(new ByteArrayInputStream(kept));
        assertThat(image.getWidth()).isEqualTo(640);
        assertThat(image.getHeight()).isEqualTo(360);
    }

    @Test
    void whatComesAfterThePictureIsntKept() {
        byte[] plain = TestImages.jpeg(64, 36);
        byte[] sent = Arrays.copyOf(plain, plain.length + 1000);
        Arrays.fill(sent, plain.length, sent.length, (byte) 'x');

        assertThat(new String(StillPicture.from(sent), StandardCharsets.ISO_8859_1)).doesNotContain("xxxx");
    }

    @Test
    void itNeverPassesThroughAFile(@TempDir Path dir) throws Exception {
        byte[] sent = TestImages.jpeg(64, 36);
        File before = ImageIO.getCacheDirectory();
        Path nowhere = Files.createDirectory(dir.resolve("gone"));
        ImageIO.setCacheDirectory(nowhere.toFile());
        try {
            // Whatever wanted a file for it would fail.
            Files.delete(nowhere);
            assertThat(StillPicture.from(sent)).isNotEmpty();
        } finally {
            ImageIO.setCacheDirectory(before);
        }
    }

    @ParameterizedTest
    @CsvSource({"640, 360", "360, 640", "640, 640", "16, 16"})
    void anyShapeUpTo640PixelsOnASideIsTaken(int width, int height) {
        assertThat(StillPicture.from(TestImages.jpeg(width, height))).isNotEmpty();
    }

    @ParameterizedTest
    @CsvSource({"641, 360, tooBig", "360, 641, tooBig", "15, 360, wrongSize", "360, 15, wrongSize"})
    void anyOtherSizeIsRefused(int width, int height, String reason) {
        refused(TestImages.jpeg(width, height), reason);
    }

    @Test
    void whatIsntAJpegIsRefused() {
        refused(new byte[0], "notAnImage");
        refused(TestImages.png(64, 36, false), "notAnImage");
        refused("<svg/>".getBytes(StandardCharsets.UTF_8), "notAnImage");
        refused(Arrays.copyOf(TestImages.jpeg(64, 36), 40), "notAnImage");
    }

    @Test
    void over200KilobytesIsRefused() {
        byte[] padded = Arrays.copyOf(TestImages.jpeg(64, 36), StillPicture.MAX_BYTES);
        assertThat(StillPicture.from(padded)).isNotEmpty();

        refused(Arrays.copyOf(padded, StillPicture.MAX_BYTES + 1), "tooBig");
    }

    private static void refused(byte[] sent, String reason) {
        assertThatThrownBy(() -> StillPicture.from(sent)).isInstanceOfSatisfying(ImageCheck.Refused.class,
                why -> assertThat(why.reason).isEqualTo(reason));
    }
}
