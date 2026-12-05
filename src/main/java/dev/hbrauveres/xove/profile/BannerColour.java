package dev.hbrauveres.xove.profile;

/**
 * One of a banner's colours: {@code colour} as {@code #rrggbb}, its {@code strength} (0 to 100), and its
 * place on the banner, {@code x} and {@code y} in percent (0 to 100).
 */
public record BannerColour(String colour, Integer strength, Double x, Double y) {
}
