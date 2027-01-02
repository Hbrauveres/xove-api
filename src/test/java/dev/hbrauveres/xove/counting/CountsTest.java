package dev.hbrauveres.xove.counting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.inside.LiveRooms;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import dev.hbrauveres.xove.stream.RoomMoment;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.stream.Watched;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What people did, as the database keeps it (workspace #476). Nothing is rolled back: the writing is in its own
 * transactions. Each test has people and a room of its own.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
class CountsTest {

    static final Instant STARTED = Instant.parse("2027-01-02T19:00:00Z");
    static final Instant NOW = STARTED.plus(Duration.ofHours(1));

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(STARTED);
        }
    }

    @Autowired MutableClock clock;
    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired LiveRooms live;
    @Autowired Counts counts;
    @Autowired JdbcTemplate db;
    @Autowired JdbcClient client;
    @Autowired TransactionTemplate transaction;
    @Autowired AccessService access;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @MockitoSpyBean EventPublisher events;

    User ana;
    User bia;
    String sofa;

    @BeforeEach
    void setUp() throws Exception {
        clock.set(NOW);
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
    }

    @Test
    void anEveningInARoom() throws Exception {
        comeIn();
        share(ana, "screen");
        clock.advance(Duration.ofMinutes(1));
        watch(bia, ana);
        clock.advance(Duration.ofMinutes(2));
        String message = say(ana, null);
        say(bia, message);
        calls.put(bia, "/" + sofa + "/messages/" + message + "/reactions", "{\"emoji\":\"🔥\",\"on\":true}")
                .andExpect(status().is2xxSuccessful());
        calls.post(bia, "/" + sofa + "/exit", null).andExpect(status().isNoContent());
        clock.advance(Duration.ofMinutes(2));
        counts.write();

        assertThat(countsOf(ana)).containsEntry("STREAMED", 120_000L).containsEntry("STREAMS", 1L)
                .containsEntry("LONGEST_LIVE", 300_000L).containsEntry("MESSAGES", 1L).containsEntry("ARRIVALS", 1L)
                .containsEntry("REACTIONS", 1L)
                .doesNotContainKeys("WATCHED", "REPLIES");
        assertThat(countsOf(bia)).containsEntry("WATCHED", 120_000L).containsEntry("LONGEST_WATCH", 120_000L)
                .containsEntry("MESSAGES", 1L).containsEntry("REPLIES", 1L).doesNotContainKeys("STREAMED", "STREAMS", "ARRIVALS");
        assertThat(earned(ana)).containsExactly("FIRST_STREAM 2027-01-02T20:00:00Z");
        assertThat(days(ana)).containsExactly("1 2027-01-02");
        assertThat(days(bia)).as("their app didn't say where they are").isEmpty();
    }

    @Test
    void aMessageSentTwiceMyOwnAnswersAndMyOwnReactionsDontCount() throws Exception {
        comeIn();
        for (int again = 0; again < 2; again++) {
            calls.post(ana, "/" + sofa + "/messages", "{\"text\":\"oi\",\"mark\":\"mark-0001\"}").andExpect(status().is2xxSuccessful());
        }
        String mine = say(ana, null);
        say(ana, mine);
        calls.put(ana, "/" + sofa + "/messages/" + mine + "/reactions", "{\"emoji\":\"🔥\",\"on\":true}")
                .andExpect(status().is2xxSuccessful());
        calls.delete(ana, "/" + sofa + "/messages/" + mine).andExpect(status().is2xxSuccessful());
        counts.write();

        assertThat(countsOf(ana)).as("deleted, it still counts").containsEntry("MESSAGES", 3L)
                .doesNotContainKeys("REPLIES", "REACTIONS");
    }

    @Test
    void aStreamNobodyWatchesIsntOneOfTheirs() throws Exception {
        comeIn();
        share(ana, "screen");
        clock.advance(Duration.ofMinutes(2));
        counts.write();

        assertThat(countsOf(ana)).containsEntry("LONGEST_LIVE", 120_000L).doesNotContainKeys("STREAMED", "STREAMS");
    }

    /** As the event stream says it, which is what a cut connection is to the API. */
    @Test
    void aCutConnectionStopsTheCount() throws Exception {
        comeIn();
        share(ana, "screen");
        watch(bia, ana);
        clock.advance(Duration.ofMinutes(1));
        live.disconnected(bia.getCode());
        clock.advance(Duration.ofSeconds(20));
        live.connected(bia.getCode());
        clock.advance(Duration.ofMinutes(1));
        counts.write();

        assertThat(countsOf(ana)).containsEntry("STREAMED", 120_000L).containsEntry("LONGEST_LIVE", 140_000L);
        assertThat(countsOf(bia)).containsEntry("WATCHED", 120_000L).containsEntry("LONGEST_WATCH", 120_000L);
    }

    /** What a moderator does ends the time as anything else does, and what was counted stays. */
    @ParameterizedTest
    @CsvSource(quoteCharacter = '`', value = {
            "POST, streams/stop, `{\"streams\":[{\"code\":\"BIA\",\"kind\":\"screen\"}]}`",
            "POST, members/BIA/disconnect, ",
            "POST, disconnect, `{\"codes\":[\"BIA\"]}`",
            "PUT, members/BIA/time-out, `{\"until\":\"2027-01-02T21:00:00Z\"}`",
            "PUT, bans/BIA, `{}`"})
    void whoIsStoppedOrPutOutCountsNoLonger(String method, String path, String body) throws Exception {
        comeIn();
        share(bia, "screen");
        watch(ana, bia);
        clock.advance(Duration.ofMinutes(1));
        calls.send(ana, method, "/" + sofa + "/" + path.replace("BIA", bia.getCode()),
                body == null ? null : body.replace("BIA", bia.getCode())).andExpect(status().is2xxSuccessful());
        clock.advance(Duration.ofMinutes(1));
        counts.write();

        assertThat(countsOf(bia)).containsEntry("STREAMED", 60_000L).containsEntry("LONGEST_LIVE", 60_000L)
                .containsEntry("STREAMS", 1L);
        assertThat(countsOf(ana)).containsEntry("WATCHED", 60_000L).containsEntry("LONGEST_WATCH", 60_000L);
    }

    @ParameterizedTest
    @CsvSource({"PT5M, 1, 240000", "PT5M1S, 2, 120000"})
    void afterARestartOfTheApiATimeInARowGoesOn(Duration down, long streams, long longest) {
        Counting before = new Counting(clock);
        tell(before, true);
        clock.advance(Duration.ofMinutes(2));
        writer(before, transaction).write();

        clock.advance(down);
        Counting after = new Counting(clock);
        tell(after, true);
        clock.advance(Duration.ofMinutes(2));
        writer(after, transaction).write();

        assertThat(countsOf(ana)).containsEntry("STREAMED", 240_000L).containsEntry("STREAMS", streams)
                .containsEntry("LONGEST_LIVE", longest);
    }

    @Test
    void whenTheApiStopsTheLastMinuteIsWritten() throws Exception {
        Counting counting = new Counting(clock);
        tell(counting, true);
        clock.advance(Duration.ofSeconds(40));
        writer(counting, transaction).stop();

        assertThat(countsOf(ana)).containsEntry("STREAMED", 40_000L);
    }

    @Test
    void withNoDatabaseItWaitsAndIsAddedOnce() {
        Counting counting = new Counting(clock);
        TransactionTemplate none = mock(TransactionTemplate.class);
        doThrow(new CannotCreateTransactionException("no database")).when(none).executeWithoutResult(any());
        tell(counting, true);
        clock.advance(Duration.ofMinutes(1));
        writer(counting, none).write();
        assertThat(countsOf(ana)).isEmpty();
        clock.advance(Duration.ofMinutes(1));
        writer(counting, transaction).write();
        writer(counting, transaction).write();

        assertThat(countsOf(ana)).containsEntry("STREAMED", 120_000L).containsEntry("STREAMS", 1L);
        assertThat(countsOf(bia)).containsEntry("WATCHED", 120_000L);
    }

    /** As during a deploy, when the version that takes over runs beside the other. */
    @Test
    void twoCopiesWritingAtOnceLoseNothing() throws Exception {
        List<Counts> copies = Stream.of(new Counting(clock), new Counting(clock)).map(counting -> {
            tell(counting, true);
            return writer(counting, transaction);
        }).toList();
        clock.advance(Duration.ofMinutes(1));
        CyclicBarrier start = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            for (var written : copies.stream().map(copy -> threads.submit(() -> {
                start.await();
                copy.write();
                return true;
            })).toList()) {
                written.get();
            }
        }

        assertThat(countsOf(ana)).containsEntry("STREAMED", 120_000L).containsEntry("STREAMS", 1L);
    }

    @ParameterizedTest
    @CsvSource({
            "STREAMED, 359999999, 1, HUNDRED_HOURS",
            "WATCHED, 899999999, 1, FRONT_ROW",
            "MESSAGES, 999, 1, CHATTERBOX",
            "REPLIES, 99, 1, GOOD_ANSWER",
            "ARRIVALS, 9, 1, EARLY_BIRD",
            "REACTIONS, 9, 10, CROWD_PLEASER",
            "TALKED, 35999999, 1, ON_THE_AIR",
            "FULL_SCREEN, 35999999, 1, BIG_SCREEN",
            "SEVERAL_AT_ONCE, 3599999, 1, MULTI_VIEWER"})
    void eachIsEarnedAtItsGoalAndNotOneShortOfIt(Count what, long almost, long more, String achievement) {
        write(done -> done.count(what, almost));
        assertThat(earned(ana)).isEmpty();

        clock.advance(Duration.ofMinutes(1));
        write(done -> done.count(what, more));
        assertThat(earned(ana)).containsExactly(achievement + " 2027-01-02T20:01:00Z");

        clock.advance(Duration.ofDays(1));
        write(done -> done.count(what, more));
        assertThat(earned(ana)).as("once").containsExactly(achievement + " 2027-01-02T20:01:00Z");
    }

    @ParameterizedTest
    @CsvSource({"LIVE, PT6H, MARATHON", "WATCHING, PT3H, MOVIE_NIGHT"})
    void aLongTimeInARowIsEarnedAcrossWrites(Done.Run what, Duration goal, String achievement) {
        Instant half = NOW.plus(goal.dividedBy(2));
        write(done -> done.run(what, new Done.Part(NOW, half, goal.toMillis() / 2, false)));
        write(done -> done.run(what, new Done.Part(half, half.plusSeconds(1), goal.toMillis() / 2 - 1, false)));
        assertThat(earned(ana)).isEmpty();

        write(done -> done.run(what, new Done.Part(half.plusSeconds(1), half.plusSeconds(2), 1, false)));
        assertThat(earned(ana)).containsExactly(achievement + " 2027-01-02T20:00:00Z");
    }

    @Test
    void oneANightAndOneADayHoweverOftenTheyAreWritten() {
        for (int day = 1; day <= 30; day++) {
            var date = NOW.atOffset(ZoneOffset.UTC).toLocalDate().plusDays(day);
            for (int again = 0; again < 2; again++) {
                write(done -> {
                    done.nights.add(date);
                    done.day(sofa, date);
                });
            }
            if (day == 4) {
                assertThat(earned(ana)).isEmpty();
            }
            if (day == 29) {
                assertThat(earned(ana)).containsExactly("NIGHT_OWL 2027-01-02T20:00:00Z");
            }
        }

        assertThat(countsOf(ana)).containsEntry("NIGHTS", 30L);
        assertThat(days(ana)).containsExactly("30 2027-02-01");
        assertThat(earned(ana)).containsExactly("NIGHT_OWL 2027-01-02T20:00:00Z", "REGULAR 2027-01-02T20:00:00Z");
    }

    @Test
    void theDaysInARoomGoWhenTheyLeaveIt() throws Exception {
        comeIn();
        calls.post(bia, "/" + sofa + "/enter", "{\"utcOffset\":-180}").andExpect(status().isOk());
        counts.write();
        assertThat(days(bia)).hasSize(1);

        calls.post(bia, "/" + sofa + "/leave", null).andExpect(status().isNoContent());
        assertThat(days(bia)).isEmpty();
    }

    @Test
    void whoIsTakenOutOfXoveLosesItAllAtOnceAndStartsFromZero() throws Exception {
        User admin = userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
        comeIn();
        calls.post(bia, "/" + sofa + "/enter", "{\"utcOffset\":-180}").andExpect(status().isOk());
        share(bia, "screen");
        watch(ana, bia);
        clock.advance(Duration.ofMinutes(1));
        counts.write();
        assertThat(rowsOf(bia)).isGreaterThan(5);

        clock.advance(Duration.ofSeconds(30));
        access.removeMember(bia.getCode(), admin);
        assertThat(rowsOf(bia)).isZero();
        // What was counted since the last minute isn't written for someone who's gone.
        counts.write();
        assertThat(rowsOf(bia)).isZero();
        assertThat(countsOf(ana)).as("the others keep theirs").containsEntry("WATCHED", 90_000L);

        User back = users.findByCode(bia.getCode()).orElseThrow();
        back.changeStatus(UserStatus.MEMBER);
        users.saveAndFlush(back);
        counts.write();
        assertThat(rowsOf(bia)).isZero();
    }

    /** Nowhere in what's kept is there anybody else, a room's name or a word of a message. */
    @Test
    void onlyTotalsAreKept() {
        assertThat(db.queryForList("""
                select table_name || '.' || column_name from information_schema.columns
                where table_name in ('person_counts', 'person_runs', 'person_room_days', 'person_achievements')
                order by 1""", String.class)).containsExactly(
                "person_achievements.earned_at", "person_achievements.user_id", "person_achievements.what",
                "person_counts.amount", "person_counts.last_day", "person_counts.user_id", "person_counts.what",
                "person_room_days.days", "person_room_days.last_day", "person_room_days.room_id", "person_room_days.user_id",
                "person_runs.millis", "person_runs.seen_at", "person_runs.user_id", "person_runs.watched", "person_runs.what");
    }

    @ParameterizedTest
    @CsvSource({"-720, 200", "840, 200", "-721, 400", "841, 400"})
    void whereIAmIsAPlaceOnEarth(int offset, int answer) throws Exception {
        live.connected(ana.getCode());
        calls.post(ana, "/" + sofa + "/enter", "{\"utcOffset\":" + offset + "}").andExpect(status().is(answer));
    }

    private void comeIn() throws Exception {
        for (User person : List.of(ana, bia)) {
            live.connected(person.getCode());
            calls.post(person, "/" + sofa + "/enter", person == ana ? "{\"participantSid\":\"PA_1\",\"utcOffset\":-180}"
                    : "{\"participantSid\":\"PA_2\"}").andExpect(status().isOk());
        }
    }

    private void share(User person, String kind) throws Exception {
        calls.post(person, "/" + sofa + "/streams", "{\"kind\":\"" + kind + "\",\"participantSid\":\"PA_1\",\"trackSid\":\"TR_1\"}")
                .andExpect(status().isOk());
    }

    private void watch(User person, User whose) throws Exception {
        calls.put(person, "/" + sofa + "/watching", "{\"sharerCode\":\"" + whose.getCode() + "\",\"kind\":\"screen\"}")
                .andExpect(status().isNoContent());
    }

    private String say(User person, String answers) throws Exception {
        String body = answers == null ? "{\"text\":\"oi\"}" : "{\"text\":\"oi\",\"answers\":\"" + answers + "\"}";
        return JsonPath.read(calls.post(person, "/" + sofa + "/messages", body).andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString(), "$.message");
    }

    /** Ana is live in the room and Bia in it, watching or not. */
    private void tell(Counting counting, boolean watched) {
        Set<String> both = Set.of(ana.getCode(), bia.getCode());
        counting.in(sofa, new RoomMoment(both, both, Map.of(ana.getCode(), Set.of(StreamKind.SCREEN)),
                watched ? Map.of(bia.getCode(),
                        new Watched(Set.of(new Watched.Playing(ana.getCode(), StreamKind.SCREEN)), false, false)) : Map.of()));
    }

    private Counts writer(Counting counting, TransactionTemplate in) {
        return new Counts(counting, client, in, clock);
    }

    /** What Ana did is written, and nothing else. */
    private void write(java.util.function.Consumer<Done> what) {
        Counting counting = new Counting(clock);
        Done done = new Done();
        what.accept(done);
        counting.giveBack(ana.getCode(), done);
        writer(counting, transaction).write();
    }

    private Map<String, Long> countsOf(User person) {
        return client.sql("select what, amount from person_counts where user_id = :id").param("id", person.getId())
                .query((row, n) -> Map.entry(row.getString(1), row.getLong(2))).list().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** By what's counted: making the room they're in earned one too. */
    private List<String> earned(User person) {
        return client.sql("select what, earned_at from person_achievements where user_id = :id and what <> 'ROOM_BUILDER' order by what")
                .param("id", person.getId())
                .query((row, n) -> row.getString(1) + " " + row.getObject(2, OffsetDateTime.class).toInstant()).list();
    }

    private List<String> days(User person) {
        return client.sql("select days || ' ' || last_day from person_room_days where user_id = :id")
                .param("id", person.getId()).query(String.class).list();
    }

    private int rowsOf(User person) {
        return Stream.of("person_counts", "person_runs", "person_room_days", "person_achievements")
                .mapToInt(table -> client.sql("select count(*) from " + table + " where user_id = :id")
                        .param("id", person.getId()).query(Integer.class).single()).sum();
    }
}
