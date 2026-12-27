package dev.hbrauveres.xove.profile;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** The rules a banner's look must meet before it's kept; a look that breaks one is refused whole. */
final class BannerCheck {

    static final Set<String> TYPES = Set.of("spots", "bars");
    static final Set<String> SHOWS = Set.of("image", "colours");
    static final int MAX_COLOURS = 3;
    private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");

    private BannerCheck() {
    }

    /** A look broken; the detail says which rule. */
    static final class Refused extends RuntimeException {
        Refused(String message) {
            super(message);
        }
    }

    /**
     * Checks a look. {@code kept} are the colours already kept (or null), {@code hasPicture} whether a
     * picture is kept: {@code image} needs one, {@code colours} needs colours, sent or kept.
     */
    static void check(BannerLook look, BannerColours kept, boolean hasPicture) {
        if (look != null && look.onlyPixels()) {
            return;
        }
        if (look == null || look.shows() == null || !SHOWS.contains(look.shows())) {
            throw new Refused("Say what the banner shows: image or colours.");
        }
        if (look.colours() != null) {
            colours(look.colours());
        }
        if ("image".equals(look.shows()) && !hasPicture) {
            throw new Refused("There's no picture to show. Choose one first.");
        }
        if ("colours".equals(look.shows()) && look.colours() == null && kept == null) {
            throw new Refused("There are no colours to show.");
        }
    }

    private static void colours(BannerColours colours) {
        if (colours.type() == null || !TYPES.contains(colours.type())) {
            throw new Refused("A banner's type is spots or bars.");
        }
        List<BannerColour> list = colours.colours();
        if (list == null || list.isEmpty() || list.size() > MAX_COLOURS) {
            throw new Refused("A banner has 1 to " + MAX_COLOURS + " colours.");
        }
        for (BannerColour colour : list) {
            if (colour == null || colour.colour() == null || !HEX.matcher(colour.colour()).matches()) {
                throw new Refused("A colour is written #rrggbb.");
            }
            if (colour.strength() == null || colour.strength() < 0 || colour.strength() > 100) {
                throw new Refused("A colour's strength is 0 to 100.");
            }
            if (outOfPlace(colour.x()) || outOfPlace(colour.y())) {
                throw new Refused("A colour's place is 0 to 100 across and down.");
            }
        }
    }

    private static boolean outOfPlace(Double value) {
        return value == null || value.isNaN() || value < 0 || value > 100;
    }
}
