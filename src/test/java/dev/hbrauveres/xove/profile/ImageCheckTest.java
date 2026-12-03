package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ImageCheckTest {

    @Test
    void reEncodesAPhotoAsJpegWithoutItsMetadata() {
        byte[] upload = TestImages.jpegWithLocation(512, 512);
        assertThat(TestImages.holdsSecret(upload)).isTrue();

        ImageCheck.Encoded kept = ImageCheck.check(upload, ImageKind.PICTURE);

        assertThat(kept.contentType()).isEqualTo("image/jpeg");
        assertThat(TestImages.holdsSecret(kept.bytes())).isFalse();
    }

    @Test
    void dropsAnythingHiddenAfterTheImage() {
        ImageCheck.Encoded kept = ImageCheck.check(TestImages.pngWithHiddenTail(1500, 500), ImageKind.BANNER);

        assertThat(TestImages.holdsSecret(kept.bytes())).isFalse();
    }

    @Test
    void keepsTransparencyAsPng() {
        assertThat(ImageCheck.check(TestImages.png(512, 512, true), ImageKind.PICTURE).contentType())
                .isEqualTo("image/png");
    }

    @Test
    void refusesATextFileNamedLikeAnImage() {
        byte[] text = "<svg onload=alert(1)>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> ImageCheck.check(text, ImageKind.PICTURE))
                .hasMessage("That isn't a PNG or JPEG image.");
    }

    @Test
    void refusesABrokenImageThatStartsLikeOne() {
        byte[] start = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1, 2, 3};

        assertThatThrownBy(() -> ImageCheck.check(start, ImageKind.PICTURE))
                .hasMessage("That isn't a PNG or JPEG image.");
    }

    @Test
    void refusesAnImageNotTheSizeThePageCropsTo() {
        assertThatThrownBy(() -> ImageCheck.check(TestImages.pngClaiming(60_000, 60_000), ImageKind.PICTURE))
                .hasMessage("A picture must be 512 × 512.");
        assertThatThrownBy(() -> ImageCheck.check(TestImages.png(512, 512, false), ImageKind.BANNER))
                .hasMessage("A banner must be 1500 × 500.");
    }

    @Test
    void refusesOver5Mb() {
        byte[] big = new byte[5 * 1024 * 1024 + 1];

        assertThatThrownBy(() -> ImageCheck.check(big, ImageKind.PICTURE)).hasMessage("An image can be up to 5 MB.");
    }
}
