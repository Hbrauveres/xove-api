package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.stream.StreamsView;

/**
 * The room someone went into.
 *
 * @param room its code
 * @param seat their seat, or their place in its queue
 * @param view what goes on in it; null until they have a seat
 */
public record InsideView(String room, SeatStatus seat, StreamsView view) {

    public boolean seated() {
        return view != null;
    }
}
