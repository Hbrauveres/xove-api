package dev.hbrauveres.xove.stream;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The qualities offered for screens and for cameras (spec 0386), from a setting both apps
 * share: each as "name:Mbit/s", best first. The API uses the names; the web app sends with
 * the bitrates.
 */
public class StreamQualities {

    private static final Map<String, Integer> HEIGHTS = Map.of("1080p", 1080, "720p", 720, "480p", 480);
    private static final int CAMERA_MAX_HEIGHT = 720;

    private final List<String> screen;
    private final List<String> camera;

    private StreamQualities(List<String> screen, List<String> camera) {
        this.screen = screen;
        this.camera = camera;
    }

    /** @throws IllegalArgumentException when a setting isn't a list of known qualities with bitrates */
    public static StreamQualities parse(String screen, String camera) {
        return new StreamQualities(names("XOVE_SCREEN_QUALITIES", screen, HEIGHTS.get("1080p")),
                names("XOVE_CAMERA_QUALITIES", camera, CAMERA_MAX_HEIGHT));
    }

    /** The settings as they'll be sent: a quality that isn't offered becomes the nearest one that is. */
    StreamSettings fit(StreamKind kind, StreamSettings settings) {
        List<String> offered = kind == StreamKind.CAMERA ? camera : screen;
        if (offered.contains(settings.quality())) {
            return settings;
        }
        int wanted = HEIGHTS.get(settings.quality());
        String nearest = offered.stream()
                .min(Comparator.comparingInt(q -> Math.abs(HEIGHTS.get(q) - wanted)))
                .orElseThrow();
        return new StreamSettings(nearest, settings.mode());
    }

    private static List<String> names(String variable, String setting, int maxHeight) {
        List<String> names = new ArrayList<>();
        for (String entry : setting.split(",", -1)) {
            String[] parts = entry.strip().split(":", -1);
            Integer height = HEIGHTS.get(parts[0]);
            if (parts.length != 2 || height == null || height > maxHeight || !isBitrate(parts[1])
                    || names.contains(parts[0])) {
                throw new IllegalArgumentException(variable + " must list qualities up to " + maxHeight
                        + "p as name:Mbit/s, for example 720p:4, not \"" + setting + "\"");
            }
            names.add(parts[0]);
        }
        return List.copyOf(names);
    }

    private static boolean isBitrate(String mbit) {
        return mbit.matches("\\d+(\\.\\d+)?") && Double.parseDouble(mbit) > 0;
    }
}
