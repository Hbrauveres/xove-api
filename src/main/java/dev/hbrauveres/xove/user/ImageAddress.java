package dev.hbrauveres.xove.user;

/** Where a person's picture or banner is served; the version makes a new image a new address. */
public final class ImageAddress {

    private ImageAddress() {
    }

    /** {@code kind} is "picture" or "banner"; null when there's no image (version 0). */
    public static String of(String code, String kind, int version) {
        return version <= 0 ? null : "/api/people/" + code + "/" + kind + "?v=" + version;
    }
}
