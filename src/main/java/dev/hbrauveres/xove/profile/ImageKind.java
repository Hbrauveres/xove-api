package dev.hbrauveres.xove.profile;

/** A profile's two images and the exact size the page crops each to. */
public enum ImageKind {
    PICTURE(512, 512),
    BANNER(1500, 500);

    final int width;
    final int height;

    ImageKind(int width, int height) {
        this.width = width;
        this.height = height;
    }

    /** "picture" or "banner", as in the addresses. */
    String path() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
