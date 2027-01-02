package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.rooms.Ban;
import dev.hbrauveres.xove.rooms.RoomView;
import java.util.Optional;

/** Builds a person's snapshot from this copy's memory and the database. */
public interface Snapshots {

    /** Empty when nobody has this code any more. */
    Optional<Snapshot> of(String code);

    /** The same, for the desktop app's stream. */
    default Optional<AppSnapshot> app(String code) {
        return Optional.empty();
    }

    /** One of this person's rooms, as they see it now; empty when they aren't in it. */
    default Optional<RoomView> room(String person, String room) {
        return Optional.empty();
    }

    /** This person's ban from this room; empty when they aren't banned. */
    default Optional<Ban> ban(String person, String room) {
        return Optional.empty();
    }
}
