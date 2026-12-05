package dev.hbrauveres.xove.profile;

/**
 * What my banner shows: {@code image} (the kept picture) or {@code colours}; and the colours, kept
 * whichever shows. Sent without colours, the ones already kept stay.
 */
public record BannerLook(String shows, BannerColours colours) {
}
