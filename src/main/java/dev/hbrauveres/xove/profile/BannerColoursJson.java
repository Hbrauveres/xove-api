package dev.hbrauveres.xove.profile;

import tools.jackson.databind.json.JsonMapper;

/** A banner's colours as the database keeps them: JSON, written only once checked. */
final class BannerColoursJson {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private BannerColoursJson() {
    }

    static String write(BannerColours colours) {
        return colours == null ? null : JSON.writeValueAsString(colours);
    }

    static BannerColours read(String json) {
        return json == null ? null : JSON.readValue(json, BannerColours.class);
    }
}
