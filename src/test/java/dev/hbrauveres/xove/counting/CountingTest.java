package dev.hbrauveres.xove.counting;

import static dev.hbrauveres.xove.stream.StreamKind.CAMERA;
import static dev.hbrauveres.xove.stream.StreamKind.SCREEN;
import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.counting.Done.Run;
import dev.hbrauveres.xove.stream.RoomMoment;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.stream.Watched;
import dev.hbrauveres.xove.stream.Watched.Playing;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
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
    /** Whose screen is on each one's stage. */
    final Map<String, String> watching = new HashMap<>();
    /** For more than that: all that plays at theirs. */
    final Map<String, Watched> playing = new HashMap<>();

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
    void whoPlaysBesideTheStageIsWatchedToo() {
        live.putAll(Map.of(ANA, Set.of(SCREEN), CAIO, Set.of(CAMERA)));
        seated.add(CAIO);
        playing.put(BIA, new Watched(Set.of(new Playing(ANA, SCREEN), new Playing(CAIO, CAMERA)), false, false));
        during(Duration.ofMinutes(1));

        Map<String, Done> all = counting.take();
        assertThat(counted(all, ANA, Count.STREAMED)).isEqualTo(60_000);
        assertThat(counted(all, CAIO, Count.STREAMED)).isEqualTo(60_000);
        assertThat(counted(all, BIA, Count.WATCHED)).as("two at once count once").isEqualTo(60_000);
    }

    /** Mine is beside them, and isn't one of them; a screen and a camera of the same person are two. */
    @ParameterizedTest
    @CsvSource({"true, 60000", "false, 0"})
    void fourOfOthersAtOnceAreSeveral(boolean fourth, long counted) {
        Set<Playing> streams = new HashSet<>(Set.of(new Playing(BIA, CAMERA), new Playing(ANA, SCREEN),
                new Playing(ANA, CAMERA), new Playing(CAIO, SCREEN)));
        if (fourth) {
            streams.add(new Playing(DUDA, SCREEN));
        }
        playing.put(BIA, new Watched(streams, false, false));
        during(Duration.ofMinutes(1));

        assertThat(counted(counting.take(), BIA, Count.SEVERAL_AT_ONCE)).isEqualTo(counted);
    }

    @Test
    void fullScreenAndOverAnotherProgramCountOnlyWhileSomeoneElseIsWatched() {
        playing.put(ANA, new Watched(Set.of(new Playing(ANA, SCREEN)), true, true));
        playing.put(BIA, new Watched(Set.of(new Playing(ANA, SCREEN)), true, false));
        during(Duration.ofMinutes(1));
        playing.put(BIA, new Watched(Set.of(new Playing(ANA, SCREEN)), false, true));
        during(Duration.ofMinutes(1));

        Map<String, Done> all = counting.take();
        assertThat(counted(all, ANA, Count.FULL_SCREEN)).isZero();
        assertThat(counted(all, BIA, Count.FULL_SCREEN)).isEqualTo(60_000);
        assertThat(all.getOrDefault(ANA, new Done()).earned).doesNotContainKey(Achievement.SIDE_BY_SIDE);
        assertThat(all.get(BIA).earned).containsEntry(Achievement.SIDE_BY_SIDE,
                START.plus(Counting.EVERYONE_COMES_BACK).plus(Duration.ofMinutes(1)));
    }

    /** What they say, what there was time for, and what counts. */
    @ParameterizedTest
    @CsvSource({"41, 60, 41000", "60, 60, 60000", "61, 60, 60000", "9223372036854775807, 60, 60000", "0, 60, 0",
            "500, 119, 119000", "500, 121, 120000", "500, 86400, 120000"})
    void noOneTalksForLongerThanThereWasTimeNorThanTwoMinutes(long says, long since, long counts) {
        tell();
        clock.advance(Duration.ofSeconds(since));
        counting.talked(SOFA, ANA, says, true);

        assertThat(talked(ANA)).isEqualTo(counts);
    }

    @Test
    void saidTwiceTheSecondHasNoTimeLeftEvenWhenTheFirstWasShort() {
        tell();
        clock.advance(Duration.ofMinutes(1));
        counting.talked(SOFA, ANA, 20, true);
        counting.talked(SOFA, ANA, 20, true);
        assertThat(talked(ANA)).isEqualTo(20_000);

        clock.advance(Duration.ofSeconds(5));
        counting.talked(SOFA, ANA, 20, true);
        assertThat(talked(ANA)).as("the 40 seconds not said are gone").isEqualTo(5_000);
    }

    @Test
    void justAfterComingInThereWasNoTime() {
        counting.talked(SOFA, ANA, 60, true);
        tell();
        counting.talked(SOFA, ANA, 60, true);
        clock.advance(Duration.ofSeconds(3));
        counting.talked(SOFA, ANA, 60, true);

        assertThat(talked(ANA)).isEqualTo(3_000);
    }

    /** Out of the room, or with the connection cut, and back: the time in between was no time to talk. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void awayAndBackItStartsAgain(boolean onlyTheConnection) {
        tell();
        clock.advance(Duration.ofMinutes(1));
        Set<String> gone = onlyTheConnection ? away : seated;
        if (onlyTheConnection) {
            gone.add(ANA);
        } else {
            gone.remove(ANA);
        }
        tell();
        counting.talked(SOFA, ANA, 60, true);
        clock.advance(Duration.ofMinutes(1));
        away.clear();
        seated.add(ANA);
        tell();
        clock.advance(Duration.ofSeconds(10));
        counting.talked(SOFA, ANA, 60, true);

        assertThat(talked(ANA)).isEqualTo(10_000);
    }

    @Test
    void inAnotherRoomThereWasNoTimeHere() {
        tell();
        clock.advance(Duration.ofMinutes(1));
        counting.talked(GAMES, ANA, 60, true);
        counting.talked(SOFA, CAIO, 60, true);

        assertThat(counting.take().values()).allSatisfy(done -> assertThat(done.counts).doesNotContainKey(Count.TALKED));
    }

    @Test
    void whileTheyMayNotSpeakNothingCountsNorIsItSavedForLater() {
        tell();
        clock.advance(Duration.ofMinutes(1));
        counting.talked(SOFA, ANA, 60, false);
        clock.advance(Duration.ofMinutes(1));
        // Nobody told that they may again: when that was isn't known.
        counting.talked(SOFA, ANA, 60, true);
        assertThat(talked(ANA)).isZero();

        clock.advance(Duration.ofSeconds(10));
        counting.talked(SOFA, ANA, 60, true);
        assertThat(talked(ANA)).isEqualTo(10_000);
    }

    /** As a time-out that came and went between two reports, or a voice that was given. */
    @Test
    void onlyTheTimeSinceTheyMaySpeakCounts() {
        tell();
        counting.maySpeak(SOFA, ANA, false);
        clock.advance(Duration.ofSeconds(80));
        counting.maySpeak(SOFA, ANA, true);
        clock.advance(Duration.ofSeconds(10));
        // Told again, and in another room: nothing changes.
        counting.maySpeak(SOFA, ANA, true);
        counting.maySpeak(GAMES, ANA, false);
        counting.talked(SOFA, ANA, 60, true);

        assertThat(talked(ANA)).isEqualTo(10_000);
    }

    @Test
    void aClockThatGoesBackGivesNoTimeToTalk() {
        tell();
        clock.advance(Duration.ofHours(-1));
        counting.talked(SOFA, ANA, 60, true);

        assertThat(talked(ANA)).isZero();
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

    private long talked(String person) {
        return counted(counting.take(), person, Count.TALKED);
    }

    private void tell() {
        Set<String> present = new TreeSet<>(seated);
        present.removeAll(away);
        Map<String, Watched> all = new HashMap<>(playing);
        watching.forEach((who, whose) -> all.put(who, new Watched(Set.of(new Playing(whose, SCREEN)), false, false)));
        counting.in(SOFA, new RoomMoment(Set.copyOf(seated), present, Map.copyOf(live), all));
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
