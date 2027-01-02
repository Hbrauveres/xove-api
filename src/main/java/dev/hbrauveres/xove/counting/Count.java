package dev.hbrauveres.xove.counting;

/** What's counted of each person. Time is in milliseconds. The names are in the database: they never change. */
enum Count {
    /** Live, with someone else in the room watching. A screen and a camera together count once. */
    STREAMED,
    /** With a stream of someone else on. */
    WATCHED,
    /** Times live that someone watched. */
    STREAMS,
    MESSAGES,
    /** Messages that answer someone else's. */
    REPLIES,
    /** On one message, by others: the most there has been. */
    REACTIONS(true),
    /** Times they came into an empty room and someone else came while they were there. */
    ARRIVALS,
    /** Nights live, with someone watching, between 3 and 6 in the morning where they are. */
    NIGHTS,
    /** The longest time live in a row, watched or not. */
    LONGEST_LIVE(true),
    /** The longest time watching in a row. */
    LONGEST_WATCH(true),
    /** As their app says, within what could be: {@link Counting#talked}. */
    TALKED,
    /** With {@link Counting#SEVERAL} streams of others on at once, or more. */
    SEVERAL_AT_ONCE,
    /** Watching, with the room in full screen. */
    FULL_SCREEN;

    /** It's the most there has been, and not a sum. */
    final boolean most;

    Count() {
        this(false);
    }

    Count(boolean most) {
        this.most = most;
    }
}
