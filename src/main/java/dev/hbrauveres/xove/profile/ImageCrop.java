package dev.hbrauveres.xove.profile;

/**
 * Where a picture or banner is cut from its original, in the original's pixels: a square for the
 * picture, 3 : 1 for the banner (a pixel of rounding either way), inside the photo, and at least
 * {@link #MIN_SIDE} pixels on its short side. Smaller photos still work: the cut is scaled up, as
 * the page does today (workspace spec 0312).
 */
public record ImageCrop(int x, int y, int w, int h) {

    static final int MIN_SIDE = 64;
    private static final int ROUNDING = 1;

    /** Why a crop is refused. */
    static final class Refused extends RuntimeException {
        Refused(String message) {
            super(message);
        }
    }

    static ImageCrop whole(int width, int height) {
        return new ImageCrop(0, 0, width, height);
    }

    /**
     * The same crop on the photo as it's kept, when it was read smaller than it came: scaled, kept
     * the kind's shape and inside.
     */
    ImageCrop scaled(int fromWidth, int fromHeight, int toWidth, int toHeight, ImageKind kind) {
        if (fromWidth == toWidth && fromHeight == toHeight) {
            return this;
        }
        double k = (double) toWidth / fromWidth;
        int ratio = kind.width / kind.height;
        int sw = Math.min(toWidth, Math.max(1, (int) Math.round(w * k)));
        int sh = Math.min(toHeight, Math.max(1, (int) Math.round((double) sw / ratio)));
        int sx = Math.min(toWidth - sw, (int) Math.round(x * k));
        int sy = Math.min(toHeight - sh, (int) Math.round(y * (double) toHeight / fromHeight));
        return new ImageCrop(Math.max(0, sx), Math.max(0, sy), sw, sh);
    }

    void check(int width, int height, ImageKind kind) {
        if (x < 0 || y < 0 || w <= 0 || h <= 0 || w > width - x || h > height - y) {
            throw new Refused("The crop must be inside the image.");
        }
        int ratio = kind.width / kind.height;
        if (Math.abs(w - h * ratio) > ROUNDING * ratio) {
            throw new Refused("The crop must have the " + kind.path() + "'s shape.");
        }
        if (Math.min(w, h) < MIN_SIDE) {
            throw new Refused("The crop is too small: at least " + MIN_SIDE + " pixels on its short side.");
        }
    }
}
