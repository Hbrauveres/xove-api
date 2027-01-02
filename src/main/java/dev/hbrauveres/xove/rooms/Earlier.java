package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.stream.WasLive;
import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.User;
import jakarta.annotation.PreDestroy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What happened lately in the rooms people create (workspace #455): who was live, written down once they stop,
 * and who joined, which is when the room's members came into it. Each person sees it only of their rooms, and
 * from when they came into each.
 */
@Service
public class Earlier implements WasLive {

    static final Duration KEPT = Duration.ofDays(14);
    /** Of each room. */
    static final int MOST = 200;
    static final int PAGE = 30;
    /** Live again this soon after is the same time. */
    static final Duration SAME = Duration.ofMinutes(10);
    /** Whoever made a room came into it as it was made, and didn't join it. */
    private static final Duration MAKING = Duration.ofSeconds(1);

    private static final Logger log = LoggerFactory.getLogger(Earlier.class);

    private final JdbcClient db;
    private final TransactionTemplate transaction;
    private final EventPublisher events;
    private final Clock clock;
    private final TaskScheduler scheduler;
    /** One thread: of the same person's times, the first is written before the next is compared with it. */
    private final ExecutorService writing = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("xove-earlier").daemon().factory());

    Earlier(JdbcClient db, TransactionTemplate transaction, EventPublisher events, Clock clock,
            @Qualifier("eventsScheduler") TaskScheduler scheduler) {
        this.db = db;
        this.transaction = transaction;
        this.events = events;
        this.clock = clock;
        this.scheduler = scheduler;
    }

    /** A page's last entry, as the next page is asked for: an app sends it back as it got it. */
    record Mark(Instant at, String room, String person, String what) {

        private static final Pattern WRITTEN =
                Pattern.compile("(\\d{1,17})_([0-9A-HJKMNP-TV-Z]{8})_([0-9A-HJKMNP-TV-Z]{8})_(live|joined)");

        static Optional<Mark> read(String written) {
            Matcher m = WRITTEN.matcher(written);
            return m.matches()
                    ? Optional.of(new Mark(Instant.EPOCH.plus(Long.parseLong(m.group(1)), ChronoUnit.MICROS),
                            m.group(2), m.group(3), m.group(4)))
                    : Optional.empty();
        }

        static String write(EarlierView.Entry last) {
            return ChronoUnit.MICROS.between(Instant.EPOCH, last.at()) + "_" + last.room() + "_" + last.code() + "_"
                    + last.what();
        }
    }

    /** @param before where the page before this one ended, or null for the first */
    EarlierView seenBy(User me, Mark before) {
        var query = db.sql("""
                with mine as (
                    select m.room_id, m.since, r.code, r.created_at
                    from room_members m join rooms r on r.id = m.room_id
                    where m.user_id = :me
                ), happened as (
                    select mine.code as room, l.user_id, 'live' as what, greatest(l.started_at, mine.since) as since,
                           l.ended_at as at
                    from mine join room_lives l on l.room_id = mine.room_id and l.ended_at >= mine.since
                    union all
                    select mine.code, m.user_id, 'joined', null, m.since
                    from mine join room_members m on m.room_id = mine.room_id and m.since >= mine.since
                    where m.since > mine.created_at + make_interval(secs => :making)
                )
                select h.room, u.code, u.name, u.picture_version, h.what, h.since, h.at
                from happened h join users u on u.id = h.user_id
                where h.at > :oldest %s
                order by h.at desc, h.room desc, u.code desc, h.what desc
                limit :most
                """.formatted(before == null ? "" : "and (h.at, h.room, u.code, h.what) < (:at, :room, :person, :what)"))
                .param("me", me.getId()).param("making", MAKING.toSeconds())
                .param("oldest", at(oldest())).param("most", PAGE + 1);
        if (before != null) {
            query = query.param("at", at(before.at())).param("room", before.room()).param("person", before.person())
                    .param("what", before.what());
        }
        List<EarlierView.Entry> found = query.query((row, n) -> entry(row)).list();
        if (found.size() <= PAGE) {
            return new EarlierView(found, null);
        }
        List<EarlierView.Entry> page = List.copyOf(found.subList(0, PAGE));
        return new EarlierView(page, Mark.write(page.getLast()));
    }

    private static EarlierView.Entry entry(ResultSet row) throws SQLException {
        String person = row.getString("code");
        OffsetDateTime since = row.getObject("since", OffsetDateTime.class);
        return new EarlierView.Entry(row.getString("room"), person, row.getString("name"),
                ImageAddress.of(person, "picture", row.getInt("picture_version")), row.getString("what"),
                since == null ? null : since.toInstant(), row.getObject("at", OffsetDateTime.class).toInstant());
    }

    @Override
    public void in(String room, String person, Instant since) {
        Instant now = clock.instant();
        try {
            writing.execute(() -> tryToWrite(room, person, since, now));
        } catch (RejectedExecutionException stopping) {
            log.debug("the API is stopping: when {} was live in {} isn't kept", person, room);
        }
    }

    private void tryToWrite(String room, String person, Instant from, Instant until) {
        try {
            write(room, person, from, until);
        } catch (RuntimeException failure) {
            // Taken out of the room at this very moment, or no database: the list goes without it.
            log.warn("when {} was live in {} wasn't kept", person, room, failure);
        }
    }

    /** Nothing for someone who is no longer in the room, or only came back to it since. */
    void write(String room, String person, Instant from, Instant until) {
        Boolean kept = transaction.execute(status -> {
            if (again(room, person, from, until) == 0 && first(room, person, from, until) == 0) {
                return false;
            }
            onlyTheNewest(room);
            return true;
        });
        if (Boolean.TRUE.equals(kept)) {
            events.publish(new XoveEvent.EarlierChanged(room));
        }
    }

    private int again(String room, String person, Instant from, Instant until) {
        return db.sql("""
                update room_lives l set ended_at = greatest(l.ended_at, :until)
                from room_members m join rooms r on r.id = m.room_id join users u on u.id = m.user_id
                where r.code = :room and u.code = :person and m.since <= :from
                  and l.room_id = m.room_id and l.user_id = m.user_id and l.ended_at > :near
                """)
                .param("room", room).param("person", person).param("from", at(from)).param("until", at(until))
                .param("near", at(from.minus(SAME))).update();
    }

    private int first(String room, String person, Instant from, Instant until) {
        return db.sql("""
                insert into room_lives (room_id, user_id, started_at, ended_at)
                select m.room_id, m.user_id, :from, greatest(:from, :until)
                from room_members m join rooms r on r.id = m.room_id join users u on u.id = m.user_id
                where r.code = :room and u.code = :person and m.since <= :from
                """)
                .param("room", room).param("person", person).param("from", at(from)).param("until", at(until))
                .update();
    }

    private void onlyTheNewest(String room) {
        db.sql("""
                delete from room_lives l using (
                    select room_id, user_id, started_at, row_number() over (order by ended_at desc, user_id) as place
                    from room_lives where room_id = (select id from rooms where code = :room)
                ) old
                where old.place > :most
                  and l.room_id = old.room_id and l.user_id = old.user_id and l.started_at = old.started_at
                """)
                .param("room", room).param("most", MOST).update();
    }

    /** What's older than two weeks goes every hour: nobody sees it meanwhile. */
    @EventListener(ApplicationReadyEvent.class)
    void cleanEveryHour() {
        scheduler.scheduleAtFixedRate(this::clean, Instant.now().plus(Duration.ofMinutes(1)), Duration.ofHours(1));
    }

    void clean() {
        db.sql("delete from room_lives where ended_at <= :oldest").param("oldest", at(oldest())).update();
    }

    private Instant oldest() {
        return clock.instant().minus(KEPT);
    }

    private static OffsetDateTime at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** What's waiting to be written is, before the database is closed. */
    @PreDestroy
    void stop() throws InterruptedException {
        writing.shutdown();
        if (!writing.awaitTermination(5, TimeUnit.SECONDS)) {
            log.warn("stopped before everything that happened in the rooms was kept");
        }
    }
}
