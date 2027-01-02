package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.auth.MeResponse;
import dev.hbrauveres.xove.inside.InsideView;
import dev.hbrauveres.xove.rooms.BanNotShown;
import dev.hbrauveres.xove.rooms.RoomView;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the desktop app's stream starts with (workspace spec 0448).
 *
 * @param me     who they are
 * @param admin  the admin's two lists; null for everyone else
 * @param rooms  the rooms they're a member of; null for someone who isn't on Xovê
 * @param bans   those of theirs that no app has shown them yet; as rooms, null for someone who isn't on Xovê
 * @param inside the room they went into, with their seat and, once they have one, what goes on in it; or null
 * @param moved  when they last went into or out of a room; 0 for never, since the API started
 * @param by     which of their apps asked for that; null for one that doesn't say
 * @param started when it did: it knows nothing of what they chose before
 */
public record AppSnapshot(MeResponse me, Snapshot.Admin admin, List<RoomView> rooms, List<BanNotShown> bans,
                          InsideView inside,
                          long moved, String by, long started) implements TabSnapshot {

    @Override
    public boolean member() {
        return rooms != null;
    }

    @Override
    public boolean seated() {
        return false;
    }

    @Override
    public boolean forAdmin() {
        return admin != null;
    }

    @Override
    public String insideOf() {
        return inside != null && inside.seated() ? inside.room() : null;
    }

    @Override
    public Set<String> roomCodes() {
        return rooms == null ? Set.of() : rooms.stream().map(RoomView::code).collect(Collectors.toSet());
    }
}
