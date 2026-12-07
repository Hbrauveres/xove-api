package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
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

    @Test
    void anOriginalKeepsItsOwnSizeWithoutItsMetadata() throws IOException {
        ImageCheck.Original original = ImageCheck.original(TestImages.jpegWithLocation(3000, 2000));

        assertThat(original.width()).isEqualTo(3000);
        assertThat(original.height()).isEqualTo(2000);
        assertThat(original.encoded().contentType()).isEqualTo("image/jpeg");
        assertThat(TestImages.holdsSecret(original.encoded().bytes())).isFalse();
        assertThat(read(original.encoded().bytes()).getWidth()).isEqualTo(3000);
    }

    @Test
    void aPhotoOverTheCeilingIsReadSmallerNotRefused() {
        // the ceiling is 24 megapixels; here a smaller one, so the test stays light
        ImageCheck.Original original = ImageCheck.original(TestImages.png(1000, 1000, false), 250_000);

        assertThat(original.width()).isEqualTo(500);
        assertThat(original.height()).isEqualTo(500);
    }

    @Test
    void anOriginalStillRefusesWhatIsntAnImageAndHugeHeaders() {
        assertThatThrownBy(() -> ImageCheck.original("<svg>".getBytes(StandardCharsets.UTF_8)))
                .hasMessage("That isn't a PNG or JPEG image.");
        assertThatThrownBy(() -> ImageCheck.original(TestImages.pngClaiming(60_000, 60_000)))
                .hasMessage("That image is too large.");
        assertThatThrownBy(() -> ImageCheck.original(new byte[5 * 1024 * 1024 + 1]))
                .hasMessage("An image can be up to 5 MB.");
    }

    @Test
    void aCutIsTheCropScaledToTheKindsSize() throws IOException {
        // left half red, right half black
        ImageCheck.Original original = ImageCheck.original(TestImages.png(1200, 400, false));

        BufferedImage left = read(ImageCheck.cut(original.image(), new ImageCrop(0, 0, 400, 400), ImageKind.PICTURE).bytes());
        BufferedImage right = read(ImageCheck.cut(original.image(), new ImageCrop(700, 0, 400, 400), ImageKind.PICTURE).bytes());
        BufferedImage small = read(ImageCheck.cut(original.image(), new ImageCrop(0, 0, 300, 100), ImageKind.BANNER).bytes());

        assertThat(left.getWidth()).isEqualTo(512);
        assertThat(left.getHeight()).isEqualTo(512);
        assertThat(red(left.getRGB(256, 256))).isGreaterThan(150);
        assertThat(red(right.getRGB(256, 256))).isLessThan(40);
        assertThat(small.getWidth()).isEqualTo(1500);
        assertThat(small.getHeight()).isEqualTo(500);
    }

    @Test
    void aCutKeepsTransparencyAsPng() {
        ImageCheck.Original original = ImageCheck.original(TestImages.png(600, 600, true));

        assertThat(original.encoded().contentType()).isEqualTo("image/png");
        assertThat(ImageCheck.cut(original.image(), ImageCrop.whole(600, 600), ImageKind.PICTURE).contentType())
                .isEqualTo("image/png");
    }

    @Test
    void aKeptOriginalIsReadBack() {
        ImageCheck.Original original = ImageCheck.original(TestImages.png(800, 600, false));

        BufferedImage back = ImageCheck.decode(original.encoded().bytes());

        assertThat(back.getWidth()).isEqualTo(800);
        assertThat(back.getHeight()).isEqualTo(600);
    }

    private static BufferedImage read(byte[] bytes) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(bytes));
    }

    private static int red(int rgb) {
        return (rgb >> 16) & 0xFF;
    }
}
