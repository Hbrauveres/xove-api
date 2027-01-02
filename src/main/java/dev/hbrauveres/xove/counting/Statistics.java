package dev.hbrauveres.xove.counting;

import dev.hbrauveres.xove.counting.StatisticsView.Earnable;
import dev.hbrauveres.xove.rooms.RoomService;
import dev.hbrauveres.xove.user.Founders;
import dev.hbrauveres.xove.user.User;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What people did, for who may see it (workspace #476, ADR-0172): themselves, and who shares a room with them now. */
@Service
public class Statistics {

    private static final long SECOND = 1000;

    private final RoomService rooms;
    private final Founders founders;
    private final JdbcClient db;

    Statistics(RoomService rooms, Founders founders, JdbcClient db) {
        this.rooms = rooms;
        this.founders = founders;
        this.db = db;
    }

    /**
     * Empty when I may not see them, also for an admin of Xovê.
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 for a code that's no member's
     */
    @Transactional(readOnly = true)
    public Optional<StatisticsView> of(User me, String code) {
        return rooms.whoSharesARoom(me, code).map(this::of);
    }

    private StatisticsView of(User person) {
        UUID id = person.getId();
        Map<Count, Long> counts = new HashMap<>();
        // A newer version, rolled back, may have counted what this one doesn't know.
        db.sql("select what, amount from person_counts where user_id = :person and what in (:known)").param("person", id)
                .param("known", Arrays.stream(Count.values()).map(Enum::name).toList())
                .query(row -> {
                    counts.put(Count.valueOf(row.getString("what")), row.getLong("amount"));
                });
        Map<Achievement, Instant> earned = new HashMap<>();
        db.sql("select what, earned_at from person_achievements where user_id = :person and what in (:known)").param("person", id)
                .param("known", Arrays.stream(Achievement.values()).map(Enum::name).toList())
                .query(row -> {
                    earned.put(Achievement.valueOf(row.getString("what")),
                            row.getObject("earned_at", OffsetDateTime.class).toInstant());
                });
        if (founders.isOne(person)) {
            earned.put(Achievement.FOUNDER, person.getCreatedAt());
        }
        return new StatisticsView(counts.getOrDefault(Count.STREAMED, 0L) / SECOND,
                counts.getOrDefault(Count.WATCHED, 0L) / SECOND, counts.getOrDefault(Count.STREAMS, 0L),
                counts.getOrDefault(Count.MESSAGES, 0L),
                Arrays.stream(Achievement.values()).map(what -> {
                    long unit = what.time ? SECOND : 1;
                    return new Earnable(what.name(), what.goal / unit, have(id, what, counts, earned) / unit, earned.get(what));
                }).toList());
    }

    private long have(UUID person, Achievement what, Map<Count, Long> counts, Map<Achievement, Instant> earned) {
        if (what.count != null) {
            return counts.getOrDefault(what.count, 0L);
        }
        return switch (what) {
            case HOST -> count(person, Earned.HOSTED);
            case WELL_WISHER -> count(person, Earned.WISHED);
            case NEIGHBOUR -> count(person, Earned.ROOMS);
            case REGULAR -> count(person, "select coalesce(max(days), 0) from person_room_days where user_id = :person");
            // Once is enough, or nothing counts it yet.
            default -> earned.containsKey(what) ? what.goal : 0;
        };
    }

    private long count(UUID person, String sql) {
        return db.sql(sql).param("person", person).query(Long.class).single();
    }
}
