package dev.hbrauveres.xove.counting;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What people earn by what the database has already (workspace #476): rooms, invites and comments. These are counted
 * from their own tables, never apart. Each is looked at right after what may earn it, in the same transaction and
 * once that's written, so it stays earned whatever the count does later.
 */
@Component
public class Earned {

    /** Only since they were last let into Xovê: someone taken out starts from zero. */
    private static final String SINCE_THEY_CAME = """
            (select coalesce(max(decided_at), '-infinity') from access_requests where user_id = :person and status = 'APPROVED')
            """;
    /** Different people who came in with this person's invites. */
    static final String HOSTED = """
            select count(distinct used_by) from room_invites
            where made_by = :person and used_by <> :person and used_at >=\s""" + SINCE_THEY_CAME;
    /** Different people whose profile they commented on. */
    static final String WISHED = """
            select count(distinct profile_user_id) from profile_comments
            where author_user_id = :person and profile_user_id <> :person and created_at >=\s""" + SINCE_THEY_CAME;
    static final String ROOMS = "select count(*) from room_members where user_id = :person";

    private final JdbcClient db;
    private final Clock clock;

    Earned(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    public void madeARoom(UUID person) {
        earn(db, person, Achievement.ROOM_BUILDER, clock.instant());
        cameIntoARoom(person);
    }

    public void cameIntoARoom(UUID person) {
        atItsGoal(person, Achievement.NEIGHBOUR, ROOMS);
    }

    /** By someone who may; not for handing their own room over. */
    public void madeModerator(UUID person) {
        earn(db, person, Achievement.TRUSTED, clock.instant());
    }

    /** Someone came in with an invite of theirs; {@code maker} is null when they're no longer known. */
    public void inviteUsed(UUID maker) {
        if (maker != null) {
            atItsGoal(maker, Achievement.HOST, HOSTED);
        }
    }

    /**
     * On someone else's profile. No room is held here, so someone being taken out of Xovê right now can be waited
     * for: nothing is written after theirs was forgotten.
     */
    public void commented(UUID author) {
        if (db.sql("select id from users where id = :person and status = 'MEMBER' for share").param("person", author)
                .query(UUID.class).optional().isPresent()) {
            atItsGoal(author, Achievement.WELL_WISHER, WISHED);
        }
    }

    private void atItsGoal(UUID person, Achievement what, String count) {
        if (db.sql(count).param("person", person).query(Long.class).single() >= what.goal) {
            earn(db, person, what, clock.instant());
        }
    }

    /** The first time is the one that stays. */
    static void earn(JdbcClient db, UUID person, Achievement what, Instant when) {
        db.sql("insert into person_achievements (user_id, what, earned_at) values (:person, :what, :at) on conflict do nothing")
                .param("person", person).param("what", what.name()).param("at", when.atOffset(ZoneOffset.UTC)).update();
    }
}
