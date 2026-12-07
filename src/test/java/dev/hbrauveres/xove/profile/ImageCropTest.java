package dev.hbrauveres.xove.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ImageCropTest {

    @Test
    void takesASquareOrAThreeToOneRectangleInsideThePhoto() {
        assertThatCode(() -> new ImageCrop(0, 0, 2000, 2000).check(3000, 2000, ImageKind.PICTURE)).doesNotThrowAnyException();
        assertThatCode(() -> new ImageCrop(100, 50, 1500, 500).check(3000, 2000, ImageKind.BANNER)).doesNotThrowAnyException();
        // a pixel of rounding either way, as a page's numbers have
        assertThatCode(() -> new ImageCrop(0, 0, 301, 300).check(400, 400, ImageKind.PICTURE)).doesNotThrowAnyException();
        assertThatCode(() -> new ImageCrop(0, 0, 899, 300).check(900, 400, ImageKind.BANNER)).doesNotThrowAnyException();
    }

    @Test
    void refusesACropOutsideThePhoto() {
        assertRefused(new ImageCrop(-1, 0, 500, 500), 1000, 1000, ImageKind.PICTURE, "inside");
        assertRefused(new ImageCrop(600, 0, 500, 500), 1000, 1000, ImageKind.PICTURE, "inside");
        assertRefused(new ImageCrop(0, 501, 1500, 500), 1500, 1000, ImageKind.BANNER, "inside");
    }

    @Test
    void refusesTheWrongShape() {
        assertRefused(new ImageCrop(0, 0, 500, 400), 1000, 1000, ImageKind.PICTURE, "shape");
        assertRefused(new ImageCrop(0, 0, 1000, 500), 1000, 1000, ImageKind.BANNER, "shape");
    }

    @Test
    void refusesACropUnder64PixelsOnItsShortSideButTakesSmallPhotos() {
        assertRefused(new ImageCrop(0, 0, 63, 63), 300, 300, ImageKind.PICTURE, "small");
        assertRefused(new ImageCrop(0, 0, 189, 63), 300, 300, ImageKind.BANNER, "small");
        assertThatCode(() -> new ImageCrop(0, 0, 64, 64).check(64, 64, ImageKind.PICTURE)).doesNotThrowAnyException();
        assertThatCode(() -> new ImageCrop(0, 0, 300, 300).check(300, 300, ImageKind.PICTURE)).doesNotThrowAnyException();
    }

    @Test
    void hugeNumbersAreRefusedNotWrappedAround() {
        assertRefused(new ImageCrop(2_000_000_000, 0, 2_000_000_000, 2_000_000_000), 1000, 1000, ImageKind.PICTURE, "inside");
        assertRefused(new ImageCrop(0, Integer.MAX_VALUE, 500, 500), 1000, 1000, ImageKind.PICTURE, "inside");
    }

    @Test
    void aCropOnThePhotoAsItCameIsScaledToThePhotoAsItsKept() {
        // a 48-megapixel photo, 8000 × 6000, kept at 4000 × 3000
        assertThat(new ImageCrop(2000, 1000, 4000, 4000).scaled(8000, 6000, 4000, 3000, ImageKind.PICTURE))
                .isEqualTo(new ImageCrop(1000, 500, 2000, 2000));
        assertThat(new ImageCrop(0, 4500, 7500, 2500).scaled(8000, 6000, 2667, 2000, ImageKind.BANNER))
                .satisfies(c -> {
                    assertThat(c.w()).isEqualTo(2500);
                    assertThat(c.h()).isEqualTo(833);
                    assertThatCode(() -> c.check(2667, 2000, ImageKind.BANNER)).doesNotThrowAnyException();
                });
        ImageCrop same = new ImageCrop(1, 2, 300, 300);
        assertThat(same.scaled(900, 900, 900, 900, ImageKind.PICTURE)).isSameAs(same);
    }

    @Test
    void theWholePhotoIsItsOwnCrop() {
        assertThat(ImageCrop.whole(1500, 500)).isEqualTo(new ImageCrop(0, 0, 1500, 500));
    }

    private static void assertRefused(ImageCrop crop, int width, int height, ImageKind kind, String word) {
        assertThatThrownBy(() -> crop.check(width, height, kind))
                .isInstanceOf(ImageCrop.Refused.class).hasMessageContaining(word);
    }
}
