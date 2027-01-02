package dev.hbrauveres.xove.counting;

import java.time.Duration;

/** What can be earned by what's counted today. The names are in the database: they never change. */
enum Achievement {
    /** A screen went live. */
    FIRST_STREAM,
    HUNDRED_HOURS(Count.STREAMED, Duration.ofHours(100)),
    NIGHT_OWL(Count.NIGHTS, 5),
    /** Everyone else in the room watches them, and they're at least {@link Counting#FULL_HOUSE}. */
    FULL_HOUSE,
    CHATTERBOX(Count.MESSAGES, 1000),
    FRONT_ROW(Count.WATCHED, Duration.ofHours(250)),
    /** A camera went live. */
    FACE_TO_FACE,
    MARATHON(Count.LONGEST_LIVE, Duration.ofHours(6)),
    /** A screen and a camera together. */
    DOUBLE_FEATURE,
    MOVIE_NIGHT(Count.LONGEST_WATCH, Duration.ofHours(3)),
    EARLY_BIRD(Count.ARRIVALS, 10),
    /** Days in one room: {@link #DAYS}. */
    REGULAR,
    GOOD_ANSWER(Count.REPLIES, 100),
    CROWD_PLEASER(Count.REACTIONS, 10);

    static final int DAYS = 30;

    /** What earns it, or null when it isn't a count. */
    final Count count;
    final long goal;

    Achievement() {
        this(null, 1);
    }

    Achievement(Count count, Duration goal) {
        this(count, goal.toMillis());
    }

    Achievement(Count count, long goal) {
        this.count = count;
        this.goal = goal;
    }
}
