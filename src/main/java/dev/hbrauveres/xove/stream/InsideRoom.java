package dev.hbrauveres.xove.stream;

import dev.hbrauveres.xove.room.RoomSeats;

/**
 * What goes on inside one room: its seats and queue, its live streams, and who watches what.
 *
 * @param changed told after anything of it may have changed, so its people hear it
 */
public record InsideRoom(RoomSeats seats, Streams streams, Watching watching, Runnable changed) {
}
