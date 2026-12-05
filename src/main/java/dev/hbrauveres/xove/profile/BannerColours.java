package dev.hbrauveres.xove.profile;

import java.util.List;

/**
 * A banner made of colours (workspace spec 0291), drawn by the web app: {@code type} is {@code spots}
 * (a soft light at each colour's place) or {@code bars} (one gradient from the first colour's place to
 * the last's); 1 to 3 {@code colours}.
 */
public record BannerColours(String type, List<BannerColour> colours) {
}
