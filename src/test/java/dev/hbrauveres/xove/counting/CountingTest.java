package dev.hbrauveres.xove.counting;

import static dev.hbrauveres.xove.stream.StreamKind.CAMERA;
import static dev.hbrauveres.xove.stream.StreamKind.SCREEN;
import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.counting.Done.Run;
import dev.hbrauveres.xove.stream.RoomMoment;
import dev.hbrauveres.xove.stream.StreamKind;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What's counted of what goes on in a room, and for whom (workspace #476). */
class CountingTest {

    static final String SOFA = "S0FA0001";
    static final String GAMES = "GAMES002";
    static final String ANA = "ANA00001";
    static final String BIA = "B1A00002";
    static final String CAIO = "CA100003";
    static final String DUDA = "DVDA0004";
    static final Instant START = Instant.parse("2027-01-02T20:00:00Z");

    final MutableClock clock = new MutableClock(START);
    final Counting counting = new Counting(clock);

    /** The room as the test makes it. */
    final Set<String> seated = new TreeSet<>();
    final Set<String> away = new TreeSet<>();
    final Map<String, Set<StreamKind>> live = new HashMap<>();
    final Map<String, String> watching = new HashMap<>();

    @BeforeEach
    void everyoneIsBack() {
        clock.advance(Counting.EVERYONE_COMES_BACK);
        seated.addAll(List.of(ANA, BIA));
    }

    @Test
    void aStreamNobodyWatchesCountsNothingButTheTimeInARow() {
        live.put(ANA, Set.of(SCREEN));
        during(Duration.ofMinutes(1));

        Done ana = done(ANA);
        assertThat(ana.counts).isEmpty();
        assertThat(ana.runs.get(Run.LIVE)).singleElement().satisfies(run -> {
            assertThat(run.millis()).isEqualTo(60_000);
            assertThat(run.watched()).isFalse();
        });
    }

    @Test
    void watchedItCountsForBoth() {
        live.put(ANA, Set.of(SCREEN));
        during(Duration.ofSeconds(50));
        watching.put(BIA, ANA);
        during(Duration.ofSeconds(70));
        watching.clear();
        during(Duration.ofSeconds(30));

        Map<String, Done> all = counting.take();
        assertThat(all.get(ANA).counts).containsOnly(Map.entry(Count.STREAMED, 70_000L));
        assertThat(all.get(ANA).runs.get(Run.LIVE)).singleElement().satisfies(run -> {
            assertThat(run.millis()).isEqualTo(150_000);
            assertThat(run.watched()).isTrue();
        });
        assertThat(all.get(BIA).counts).containsOnly(Map.entry(Count.WATCHED, 70_000L));
        assertThat(all.get(BIA).runs.get(Run.WATCHING)).singleElement()
                .satisfies(run -> assertThat(run.millis()).isEqualTo(70_000));
    }

    @Test
    void tenWhoWatchAndACameraBesideTheScreenCountOnce() {
        live.put(ANA, Set.of(SCREEN, CAMERA));
        IntStream.range(0, 10).mapToObj(i -> "FR1END0" + i).forEach(friend -> {
            seated.add(friend);
            watching.put(friend, ANA);
        });
        during(Duration.ofMinutes(1));

        assertThat(done(ANA).counts).containsOnly(Map.entry(Count.STREAMED, 60_000L));
    }

    @Test
    void myOwnStreamOnMyStageIsNotWatching() {
        live.put(ANA, Set.of(CAMERA));
        watching.put(ANA, ANA);
        during(Duration.ofMinutes(1));

        assertThat(done(ANA).counts).isEmpty();
    }

    /** Whoever's connection is cut counts nothing, and nobody counts as watched by them. */
    @ParameterizedTest
    @CsvSource({"ANA00001, 0, 60000", "B1A00002, 0, 0"})
    void aCutConnectionCountsNothing(String whose, long streamed, long watched) {
        live.put(ANA, Set.of(SCREEN));
        watching.put(BIA, ANA);
        away.add(whose);
        during(Duration.ofMinutes(1));

        Map<String, Done> all = counting.take();
        assertThat(counted(all, ANA, Count.STREAMED)).isEqualTo(streamed);
        assertThat(counted(all, BIA, Count.WATCHED)).isEqualTo(watched);
        assertThat(all.getOrDefault(whose, new Done()).runs).isEmpty();
    }

    @Test
    void takenInTheMiddleNothingIsCountedTwiceNorLost() {
        live.put(ANA, Set.of(SCREEN));
        watching.put(BIA, ANA);
        tell();
        clock.advance(Duration.ofSeconds(60));
        long first = counted(counting.take(), ANA, Count.STREAMED);
        clock.advance(Duration.ofSeconds(45));
        long second = counted(counting.take(), ANA, Count.STREAMED);

        assertThat(List.of(first, second)).containsExactly(60_000L, 45_000L);
        assertThat(counted(counting.take(), ANA, Count.STREAMED)).isZero();
    }

    @Test
    void aClockThatJumpsAddsTwoMinutesAtMostAndNeverTakesAway() {
        live.put(ANA, Set.of(SCREEN));
        watching.put(BIA, ANA);
        tell();
        clock.advance(Duration.ofHours(9));
        tell();
        clock.advance(Duration.ofHours(-9));
        tell();
        clock.advance(Duration.ofSeconds(10));

        assertThat(counted(counting.take(), ANA, Count.STREAMED)).isEqualTo(130_000);
    }

    @ParameterizedTest
    @CsvSource({"PT5M, 1", "PT5M1S, 2"})
    void aShortGapDoesntEndATimeInARow(Duration gap, int times) {
        live.put(ANA, Set.of(SCREEN));
        during(Duration.ofMinutes(1));
        live.clear();
        during(gap);
        live.put(ANA, Set.of(CAMERA));
        during(Duration.ofMinutes(1));

        List<Done.Part> parts = done(ANA).runs.get(Run.LIVE);
        assertThat(parts).hasSize(times);
        assertThat(parts.stream().mapToLong(Done.Part::millis).sum()).as("without the gap").isEqualTo(120_000);
    }

    @Test
    void theFirstTimesNeedNobody() {
        live.put(ANA, Set.of(SCREEN));
        tell();
        assertThat(done(ANA).earned).containsOnlyKeys(Achievement.FIRST_STREAM);
        live.put(ANA, Set.of(CAMERA));
        tell();
        assertThat(done(ANA).earned).containsOnlyKeys(Achievement.FACE_TO_FACE);
        live.put(ANA, Set.of(SCREEN, CAMERA));
        tell();
        assertThat(done(ANA).earned).containsKey(Achievement.DOUBLE_FEATURE);
    }

    @Test
    void aFullHouseIsEveryoneElseAndAtLeastThree() {
        live.put(ANA, Set.of(SCREEN));
        watching.putAll(Map.of(BIA, ANA, CAIO, ANA, DUDA, ANA));
        seated.add(CAIO);
        tell();
        assertThat(done(ANA).earned).as("two").doesNotContainKey(Achievement.FULL_HOUSE);

        seated.addAll(List.of(DUDA, "ED000005"));
        tell();
        assertThat(done(ANA).earned).as("one doesn't").doesNotContainKey(Achievement.FULL_HOUSE);

        seated.remove("ED000005");
        tell();
        assertThat(done(ANA).earned).containsKey(Achievement.FULL_HOUSE);
    }

    @Test
    void theFirstInCountsOnceSomeoneElseComes() {
        empty();
        seated.add(ANA);
        tell();
        assertThat(counted(counting.take(), ANA, Count.ARRIVALS)).as("alone").isZero();

        seated.add(BIA);
        tell();
        seated.add(CAIO);
        tell();
        Map<String, Done> all = counting.take();
        assertThat(counted(all, ANA, Count.ARRIVALS)).isOne();
        assertThat(counted(all, BIA, Count.ARRIVALS)).isZero();
    }

    @Test
    void theFirstInWhoLeftBeforeAnyoneCameDoesntCount() {
        empty();
        seated.add(ANA);
        tell();
        seated.clear();
        tell();
        seated.add(BIA);
        tell();

        assertThat(counted(counting.take(), ANA, Count.ARRIVALS)).isZero();
    }

    @Test
    void nobodyIsTheFirstWhileEveryoneComesBackAfterARestart() {
        clock.set(START.plus(Counting.EVERYONE_COMES_BACK).minusSeconds(1));
        seated.clear();
        seated.add(ANA);
        tell();
        seated.add(BIA);
        tell();

        assertThat(counted(counting.take(), ANA, Count.ARRIVALS)).isZero();
    }

    /** 3 in the morning in São Paulo is 6 in UTC. */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "2027-01-03T05:58:00Z, -180, -",
            "2027-01-03T05:59:30Z, -180, 2027-01-03",
            "2027-01-03T08:59:00Z, -180, 2027-01-03",
            "2027-01-03T09:00:00Z, -180, -",
            "2027-01-03T06:30:00Z, -, -",
            "2027-01-02T18:30:00Z, 540, 2027-01-03"})
    void aNightIsWatchedBetween3And6WhereIAm(Instant from, Integer offset, LocalDate night) {
        clock.set(from);
        counting.isAt(ANA, offset == null ? null : ZoneOffset.ofTotalSeconds(offset * 60));
        live.put(ANA, Set.of(SCREEN));
        during(Duration.ofMinutes(1));
        assertThat(done(ANA).nights).as("nobody watches").isEmpty();

        clock.set(from);
        watching.put(BIA, ANA);
        during(Duration.ofMinutes(1));
        assertThat(done(ANA).nights).isEqualTo(night == null ? Set.of() : Set.of(night));
    }

    /** An evening in São Paulo goes past midnight in UTC, and is one day. */
    @Test
    void aVisitIsOnTheDayWhereIAm() {
        counting.isAt(ANA, ZoneOffset.ofHours(-3));
        clock.set(Instant.parse("2027-01-02T23:59:00Z"));
        during(Duration.ofMinutes(2));
        assertThat(done(ANA).days).isEqualTo(Map.of(SOFA, Set.of(LocalDate.parse("2027-01-02"))));

        during(Duration.ofMinutes(2));
        assertThat(counting.take()).as("already counted, and Bia's app doesn't say where she is").isEmpty();

        clock.set(Instant.parse("2027-01-03T03:00:00Z"));
        tell();
        assertThat(done(ANA).days).isEqualTo(Map.of(SOFA, Set.of(LocalDate.parse("2027-01-03"))));
    }

    @Test
    void eachRoomIsCountedByItself() {
        counting.isAt(ANA, ZoneOffset.UTC);
        during(Duration.ofMinutes(1));
        seated.remove(ANA);
        tell();
        counting.in(GAMES, new RoomMoment(Set.of(ANA), Set.of(ANA), Map.of(), Map.of()));

        assertThat(done(ANA).days).containsOnlyKeys(SOFA, GAMES);
    }

    @Test
    void messagesAnswersAndTheMostReactions() {
        counting.wrote(ANA, false);
        counting.wrote(ANA, true);
        counting.gotReactions(ANA, 4);
        counting.gotReactions(ANA, 2);

        assertThat(done(ANA).counts).containsOnly(Map.entry(Count.MESSAGES, 2L), Map.entry(Count.REPLIES, 1L),
                Map.entry(Count.REACTIONS, 4L));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void whatCouldntBeWrittenIsAddedToWhatCameSince(boolean sinceThen) {
        live.put(ANA, Set.of(SCREEN));
        watching.put(BIA, ANA);
        during(Duration.ofMinutes(1));
        counting.wrote(ANA, false);
        Done first = done(ANA);
        if (sinceThen) {
            counting.wrote(ANA, false);
            clock.advance(Duration.ofMinutes(1));
        } else {
            empty();
        }
        counting.giveBack(ANA, first);

        Done both = done(ANA);
        assertThat(both.counts).containsEntry(Count.MESSAGES, sinceThen ? 2L : 1L)
                .containsEntry(Count.STREAMED, sinceThen ? 120_000L : 60_000L);
        assertThat(both.runs.get(Run.LIVE)).singleElement()
                .satisfies(run -> assertThat(run.millis()).isEqualTo(sinceThen ? 120_000 : 60_000));
        assertThat(both.earned).containsEntry(Achievement.FIRST_STREAM, START.plus(Counting.EVERYONE_COMES_BACK));
    }

    private void tell() {
        Set<String> present = new TreeSet<>(seated);
        present.removeAll(away);
        counting.in(SOFA, new RoomMoment(Set.copyOf(seated), present, Map.copyOf(live), Map.copyOf(watching)));
    }

    /** The room is like this for so long, said again every minute as the writing does. */
    private void during(Duration time) {
        tell();
        for (Duration left = time; left.isPositive(); left = left.minusMinutes(1)) {
            clock.advance(left.compareTo(Duration.ofMinutes(1)) < 0 ? left : Duration.ofMinutes(1));
            tell();
        }
    }

    private void empty() {
        seated.clear();
        live.clear();
        watching.clear();
        tell();
        counting.take();
    }

    private Done done(String person) {
        return counting.take().getOrDefault(person, new Done());
    }

    private static long counted(Map<String, Done> all, String person, Count what) {
        return all.getOrDefault(person, new Done()).counts.getOrDefault(what, 0L);
    }
}
