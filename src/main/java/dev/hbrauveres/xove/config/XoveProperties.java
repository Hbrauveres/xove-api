package dev.hbrauveres.xove.config;

import dev.hbrauveres.xove.user.User;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under "xove:" in application.yml.
 *
 * @param appLink the name of the link that opens this environment's desktop app, as in {@code xove://}
 *                ({@code XOVE_APP_LINK}, spec 0398); "xove" when not set
 */
@ConfigurationProperties(prefix = "xove")
public record XoveProperties(List<String> adminEmails, Room room, String appLink) {

    private static final Pattern LINK_NAME = Pattern.compile("[a-z][a-z0-9-]{1,30}");

    public XoveProperties {
        adminEmails = adminEmails == null
                ? List.of()
                : adminEmails.stream()
                        .filter(e -> !e.isBlank())
                        .map(User::normalizeEmail)
                        .toList();
        room = room == null ? new Room(null, null, null, null) : room;
        appLink = appLink == null ? "xove" : appLink;
        if (!LINK_NAME.matcher(appLink).matches()) {
            throw new IllegalArgumentException(
                    "XOVE_APP_LINK must be small letters, digits and hyphens, such as xove-stage, not " + appLink);
        }
    }

    public boolean isAdmin(String email) {
        return email != null && adminEmails.contains(User.normalizeEmail(email));
    }

    /**
     * The room (spec 0060).
     *
     * @param seats people in the room at once, sharers included: 1 to 20, 20 when not set
     *              ({@code XOVE_ROOM_SEATS}); a test environment can use fewer to try the queue
     * @param streamPlaces streams (screens and cameras) live at once: 1 to 6, 6 when not set
     *                     ({@code XOVE_STREAM_PLACES}, a setting both apps share; spec 0191)
     * @param screenQualities the screen qualities offered, each as name:Mbit/s, best first
     *                     ({@code XOVE_SCREEN_QUALITIES}, shared with the web app; spec 0386)
     * @param cameraQualities the same for cameras ({@code XOVE_CAMERA_QUALITIES})
     */
    public record Room(Integer seats, Integer streamPlaces, String screenQualities, String cameraQualities) {

        public static final int MAX_SEATS = 20;
        public static final int MAX_STREAM_PLACES = 6;
        public static final String DEFAULT_SCREEN_QUALITIES = "1080p:12,720p:3.5";
        public static final String DEFAULT_CAMERA_QUALITIES = "720p:4";

        public Room {
            if (seats == null) {
                seats = MAX_SEATS;
            }
            if (seats < 1 || seats > MAX_SEATS) {
                throw new IllegalArgumentException(
                        "XOVE_ROOM_SEATS must be a whole number from 1 to " + MAX_SEATS + ", not " + seats);
            }
            if (screenQualities == null) {
                screenQualities = DEFAULT_SCREEN_QUALITIES;
            }
            if (cameraQualities == null) {
                cameraQualities = DEFAULT_CAMERA_QUALITIES;
            }
            if (streamPlaces == null) {
                streamPlaces = MAX_STREAM_PLACES;
            }
            if (streamPlaces < 1 || streamPlaces > MAX_STREAM_PLACES) {
                throw new IllegalArgumentException("XOVE_STREAM_PLACES must be a whole number from 1 to "
                        + MAX_STREAM_PLACES + ", not " + streamPlaces);
            }
        }
    }
}
