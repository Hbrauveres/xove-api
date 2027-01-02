package dev.hbrauveres.xove.counting;

import dev.hbrauveres.xove.counting.Done.Part;
import dev.hbrauveres.xove.counting.Done.Run;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What {@link Counting} counted, written down once a minute and when the API stops. Each person's in one step, added
 * to what's there: so two copies of the API can write beside each other, as they do while one takes over.
 * Only whole numbers are lost in a crash: those of the last minute.
 */
@Service
public class Counts {

    private static final Logger log = LoggerFactory.getLogger(Counts.class);

    private final Counting counting;
    private final JdbcClient db;
    private final TransactionTemplate transaction;
    private final Clock clock;
    /** Its own thread: a slow database holds nothing else. */
    private final ScheduledExecutorService minutes = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("xove-counts").daemon().factory());

    Counts(Counting counting, JdbcClient db, TransactionTemplate transaction, Clock clock) {
        this.counting = counting;
        this.db = db;
        this.transaction = transaction;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    void everyMinute() {
        minutes.scheduleWithFixedDelay(this::tryToWrite, 1, 1, TimeUnit.MINUTES);
    }

    /** An error here would end the repetition. */
    private void tryToWrite() {
        try {
            write();
        } catch (RuntimeException failure) {
            log.warn("what people did wasn't counted", failure);
        }
    }

    /** Everything up to now. What can't be written waits for the next time. */
    synchronized void write() {
        Map<String, Done> all = counting.take();
        boolean reached = true;
        for (Map.Entry<String, Done> one : all.entrySet()) {
            if (reached) {
                try {
                    transaction.executeWithoutResult(status -> write(one.getKey(), one.getValue()));
                    continue;
                } catch (CannotCreateTransactionException | DataAccessResourceFailureException noDatabase) {
                    log.warn("no database: what people did waits for the next minute", noDatabase);
                    reached = false;
                } catch (RuntimeException failure) {
                    log.warn("what {} did waits for the next minute", one.getKey(), failure);
                }
            }
            counting.giveBack(one.getKey(), one.getValue());
        }
    }

    /** All of this person's, for good. In the transaction that takes them out of Xovê, with their row held. */
    public void forget(UUID person) {
        for (String table : new String[] {"person_counts", "person_runs", "person_room_days", "person_achievements"}) {
            db.sql("delete from " + table + " where user_id = :person").param("person", person).update();
        }
    }

    private void write(String code, Done done) {
        // Held: someone being taken out of Xovê has nothing written after theirs was forgotten.
        Optional<UUID> found = db.sql("select id from users where code = :code and status = 'MEMBER' for share")
                .param("code", code).query(UUID.class).optional();
        if (found.isEmpty()) {
            return;
        }
        UUID person = found.get();
        Instant now = clock.instant();
        done.counts.forEach((what, amount) -> add(person, what, amount, now));
        done.runs.forEach((what, parts) -> parts.forEach(part -> goOn(person, what, part, now)));
        done.nights.forEach(night -> addNight(person, night, now));
        done.days.forEach((room, days) -> days.forEach(day -> addDay(person, room, day, now)));
        done.earned.forEach((what, at) -> earn(person, what, at));
    }

    private void add(UUID person, Count what, long amount, Instant now) {
        long total = db.sql("""
                insert into person_counts (user_id, what, amount) values (:person, :what, :amount)
                on conflict (user_id, what) do update set amount = %s
                returning amount
                """.formatted(what.most ? "greatest(person_counts.amount, excluded.amount)"
                        : "person_counts.amount + excluded.amount"))
                .param("person", person).param("what", what.name()).param("amount", amount)
                .query(Long.class).single();
        reached(person, what, total, now);
    }

    private void addNight(UUID person, LocalDate night, Instant now) {
        db.sql("""
                insert into person_counts (user_id, what, amount, last_day) values (:person, :what, 1, :night)
                on conflict (user_id, what) do update set amount = person_counts.amount + 1, last_day = excluded.last_day
                where person_counts.last_day < excluded.last_day
                returning amount
                """)
                .param("person", person).param("what", Count.NIGHTS.name()).param("night", night)
                .query(Long.class).optional().ifPresent(nights -> reached(person, Count.NIGHTS, nights, now));
    }

    private record Before(long millis, Instant seenAt, boolean watched) {
    }

    /** What they were on goes on, unless it ended too long before this part of it. */
    private void goOn(UUID person, Run what, Part part, Instant now) {
        Optional<Before> before = db.sql("select millis, seen_at, watched from person_runs where user_id = :person and what = :what for update")
                .param("person", person).param("what", what.name())
                .query((row, n) -> new Before(row.getLong("millis"), row.getObject("seen_at", OffsetDateTime.class).toInstant(),
                        row.getBoolean("watched")))
                .optional().filter(b -> !part.from().isAfter(b.seenAt().plus(Counting.GAP)));
        long millis = part.millis() + before.map(Before::millis).orElse(0L);
        boolean wasWatched = before.map(Before::watched).orElse(false);
        Instant seen = before.map(Before::seenAt).filter(at -> at.isAfter(part.to())).orElse(part.to());
        db.sql("""
                insert into person_runs (user_id, what, millis, seen_at, watched)
                values (:person, :what, :millis, :seen, :watched)
                on conflict (user_id, what) do update
                set millis = excluded.millis, seen_at = excluded.seen_at, watched = excluded.watched
                """)
                .param("person", person).param("what", what.name()).param("millis", millis).param("seen", at(seen))
                .param("watched", wasWatched || part.watched()).update();
        add(person, what.longest, millis, now);
        if (part.watched() && !wasWatched) {
            add(person, Count.STREAMS, 1, now);
        }
    }

    /** Nothing for someone who left the room meanwhile. */
    private void addDay(UUID person, String room, LocalDate day, Instant now) {
        db.sql("""
                insert into person_room_days (room_id, user_id, days, last_day)
                select m.room_id, m.user_id, 1, :day from room_members m join rooms r on r.id = m.room_id
                where r.code = :room and m.user_id = :person for key share of m
                on conflict (room_id, user_id) do update
                set days = person_room_days.days + 1, last_day = excluded.last_day
                where person_room_days.last_day < excluded.last_day
                returning days
                """)
                .param("day", day).param("room", room).param("person", person)
                .query(Integer.class).optional().filter(days -> days >= Achievement.DAYS)
                .ifPresent(days -> earn(person, Achievement.REGULAR, now));
    }

    private void reached(UUID person, Count what, long total, Instant now) {
        for (Achievement each : Achievement.values()) {
            if (each.count == what && total >= each.goal) {
                earn(person, each, now);
            }
        }
    }

    /** The first time is the one that stays. */
    private void earn(UUID person, Achievement what, Instant when) {
        db.sql("insert into person_achievements (user_id, what, earned_at) values (:person, :what, :at) on conflict do nothing")
                .param("person", person).param("what", what.name()).param("at", at(when)).update();
    }

    private static OffsetDateTime at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** The last of it, before the database is closed. */
    @PreDestroy
    void stop() throws InterruptedException {
        minutes.shutdown();
        if (!minutes.awaitTermination(5, TimeUnit.SECONDS)) {
            log.warn("stopped while what people did was being written");
        }
        tryToWrite();
    }
}
