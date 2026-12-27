package dev.hbrauveres.xove.profile;

/**
 * What my banner shows: {@code image} (the kept picture) or {@code colours}; and the colours, kept
 * whichever shows. Sent without colours, the ones already kept stay. {@code pixels}: the desktop app
 * shows it in pixels; left out, it stays as it was, and sent alone, nothing else changes.
 */
public record BannerLook(String shows, BannerColours colours, Boolean pixels) {

    /** Only the pixels: what shows, and its colours, stay as they are. */
    boolean onlyPixels() {
        return pixels != null && shows == null && colours == null;
    }
}
