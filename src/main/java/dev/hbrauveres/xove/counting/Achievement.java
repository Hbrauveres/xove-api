package dev.hbrauveres.xove.counting;

import java.time.Duration;

/**
 * What can be earned, in the order the profile's page shows it. The names are in the database and in the app: they
 * never change.
 */
enum Achievement {
    /** A screen went live. */
    FIRST_STREAM,
    HUNDRED_HOURS(Count.STREAMED, Duration.ofHours(100)),
    NIGHT_OWL(Count.NIGHTS, 5),
    /** Everyone else in the room watches them, and they're at least {@link Counting#FULL_HOUSE}. */
    FULL_HOUSE,
    /** Made a room. */
    ROOM_BUILDER,
    CHATTERBOX(Count.MESSAGES, 1000),
    /** Worked out each time, and never written: {@link dev.hbrauveres.xove.user.Founders}. */
    FOUNDER,
    /** Only the app knows; nothing counts it yet. */
    MULTI_VIEWER(Duration.ofHours(1)),
    FRONT_ROW(Count.WATCHED, Duration.ofHours(250)),
    /** A camera went live. */
    FACE_TO_FACE,
    MARATHON(Count.LONGEST_LIVE, Duration.ofHours(6)),
    /** A screen and a camera together. */
    DOUBLE_FEATURE,
    MOVIE_NIGHT(Count.LONGEST_WATCH, Duration.ofHours(3)),
    /** As {@link #MULTI_VIEWER}. */
    BIG_SCREEN(Duration.ofHours(10)),
    /** As {@link #MULTI_VIEWER}. */
    SIDE_BY_SIDE,
    EARLY_BIRD(Count.ARRIVALS, 10),
    /** Different people who came into a room with an invite of theirs. */
    HOST(10),
    /** Days in one room. */
    REGULAR(Achievement.DAYS),
    /** Made a moderator by someone. */
    TRUSTED,
    /** Rooms they're in. */
    NEIGHBOUR(5),
    GOOD_ANSWER(Count.REPLIES, 100),
    CROWD_PLEASER(Count.REACTIONS, 10),
    /** As {@link #MULTI_VIEWER}. */
    ON_THE_AIR(Duration.ofHours(10)),
    /** Different people whose profile they commented on. */
    WELL_WISHER(10);

    static final int DAYS = 30;

    /** What earns it, or null when it isn't a count. */
    final Count count;
    final long goal;
    /** The goal is a time, in milliseconds. */
    final boolean time;

    /** Once is enough. */
    Achievement() {
        this(null, 1, false);
    }

    Achievement(long goal) {
        this(null, goal, false);
    }

    Achievement(Duration goal) {
        this(null, goal.toMillis(), true);
    }

    Achievement(Count count, long goal) {
        this(count, goal, false);
    }

    Achievement(Count count, Duration goal) {
        this(count, goal.toMillis(), true);
    }

    Achievement(Count count, long goal, boolean time) {
        this.count = count;
        this.goal = goal;
        this.time = time;
    }
}
