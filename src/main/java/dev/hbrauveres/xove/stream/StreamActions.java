package dev.hbrauveres.xove.stream;

import dev.hbrauveres.xove.user.Codes;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * What someone does with the streams of the room they're in: start one, change how it's sent, stop it,
 * say what's on their stage. The same in every room. Each answers the room as they see it.
 */
@Component
public class StreamActions {

    private static final String UNKNOWN_KIND = "A stream is a screen or a camera.";
    private static final String WHOSE = "Say whose stream you're watching.";

    private final RoomViews views;

    StreamActions(RoomViews views) {
        this.views = views;
    }

    public StreamsView start(InsideRoom room, String me, StartRequest request) {
        if (request == null || !request.connection().isComplete()) {
            throw refused("Your browser didn't say which video connection is sharing. Reload the page and try again.");
        }
        StreamKind kind = request.streamKind().orElseThrow(() -> refused(UNKNOWN_KIND));
        StreamSettings settings = request.settingsFor(kind);
        if (!settings.isValidFor(kind)) {
            throw refused(StreamSettings.invalidFor(kind));
        }
        if (!room.seats().isSeated(me)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Enter the room first.");
        }
        room.streams().start(me, kind, request.connection(), settings, request.preview());
        return changed(room, me);
    }

    public StreamsView settings(InsideRoom room, String me, String kind, StreamSettings settings) {
        StreamKind streamKind = kindOf(kind);
        if (settings == null || !settings.isValidFor(streamKind)) {
            throw refused(StreamSettings.invalidFor(streamKind));
        }
        room.streams().changeSettings(me, streamKind, settings);
        return changed(room, me);
    }

    public void cover(InsideRoom room, String me, String kind, String cover) {
        StreamKind streamKind = kindOf(kind);
        Cover read = Cover.read(cover).orElseThrow(() -> refused(Cover.WRONG));
        room.streams().cover(me, streamKind, read);
        room.changed().run();
    }

    public StreamsView stop(InsideRoom room, String me, String kind) {
        room.streams().stop(me, kindOf(kind));
        return changed(room, me);
    }

    public void watching(InsideRoom room, String me, WatchRequest request) {
        if (request.sharerCode() == null && request.kind() == null) {
            room.watching().clear(me);
            room.changed().run();
            return;
        }
        String sharer = Codes.read(request.sharerCode()).orElseThrow(() -> refused(WHOSE));
        StreamKind kind = kindOf(request.kind());
        // Only a seated person's watch is kept: anyone else's would never be listed anyway.
        if (room.seats().isSeated(me)) {
            room.watching().watch(me, sharer, kind);
        } else {
            room.watching().clear(me);
        }
        room.changed().run();
    }

    private StreamsView changed(InsideRoom room, String me) {
        room.changed().run();
        return views.of(room, me);
    }

    private static StreamKind kindOf(String kind) {
        return StreamKind.of(kind == null ? "" : kind).orElseThrow(() -> refused(UNKNOWN_KIND));
    }

    private static ResponseStatusException refused(String why) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, why);
    }
}
