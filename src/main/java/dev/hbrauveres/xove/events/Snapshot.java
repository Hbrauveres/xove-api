package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.access.AccessRequestView;
import dev.hbrauveres.xove.access.MemberView;
import dev.hbrauveres.xove.auth.MeResponse;
import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.rooms.RoomView;
import dev.hbrauveres.xove.stream.StreamsView;
import java.util.List;

/**
 * Everything a tab shows, first on its stream and again after every reconnect, or when what it may
 * see changes (workspace spec 0282). The events that follow change it bit by bit.
 *
 * @param me    who's signed in, as {@code GET /api/me} answers
 * @param seat  where they stand with the room; null with no seat and no place
 * @param room  the room as a stream action answers it ({@link dev.hbrauveres.xove.stream.RoomViews}); null for someone who isn't a member
 * @param admin the admin's two lists; null for everyone else
 * @param rooms the rooms they're in, as {@code GET /api/rooms} answers; null for someone who isn't a member
 */
public record Snapshot(MeResponse me, SeatStatus seat, StreamsView room, Admin admin, List<RoomView> rooms) {

    /** What the admin page lists: the requests waiting, oldest first, and the members. */
    public record Admin(List<AccessRequestView> requests, List<MemberView> members) {
    }

    public boolean member() {
        return room != null;
    }

    public boolean seated() {
        return seat != null && "in".equals(seat.status());
    }

    public boolean forAdmin() {
        return admin != null;
    }
}
