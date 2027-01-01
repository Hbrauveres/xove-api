package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.events.XoveEvent.MessageReacted.Reaction;
import dev.hbrauveres.xove.events.XoveEvent.MessageReacted.Who;
import dev.hbrauveres.xove.events.XoveEvent.MessageSent.Answered;
import dev.hbrauveres.xove.user.NameRules;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** What the chats know of their last messages, and until when. */
class RememberedTest {

    static final String SOFA = "S0FA0001";
    static final String GAMES = "GAMES002";
    static final String FIRST = "MSG00000";

    final MutableClock clock = new MutableClock(Instant.parse("2027-01-02T20:00:00Z"));
    final Remembered remembered = new Remembered(clock);

    @Test
    void aMessageIsQuotedByItsStartInOneLine() {
        add(SOFA, FIRST, "oi\ngente " + "👩‍💻".repeat(300));

        assertThat(remembered.quote(SOFA, FIRST)).contains(
                new Answered(FIRST, "ANA00001", "Ana", "oi gente " + "👩‍💻".repeat(191)));
        assertThat(remembered.quote(SOFA, "msg0-0000")).as("as someone may write its code").isPresent();
        assertThat(remembered.quote(GAMES, FIRST)).as("another room's").isEmpty();
        assertThat(remembered.quote(SOFA, "not a code")).isEmpty();
    }

    @Test
    void onlyTheLast500OfEachRoomAreKnown() {
        add(GAMES, FIRST, "oi");
        add(SOFA, FIRST, "oi");
        for (int i = 1; i < 500; i++) {
            add(SOFA, code(i), "oi");
        }
        assertThat(remembered.authorOf(SOFA, FIRST)).isPresent();

        add(SOFA, code(500), "oi");

        assertThat(remembered.authorOf(SOFA, FIRST)).isEmpty();
        assertThat(remembered.authorOf(SOFA, code(1))).isPresent();
        assertThat(remembered.authorOf(GAMES, FIRST)).isPresent();
        assertThat(remembered.size()).isEqualTo(501);
    }

    @Test
    void after12HoursItIsForgotten() {
        add(SOFA, FIRST, "oi");
        clock.advance(Duration.ofHours(1));
        add(SOFA, code(1), "oi");

        clock.advance(Duration.ofHours(11).minusMillis(1));
        assertThat(remembered.quote(SOFA, FIRST)).isPresent();
        clock.advance(Duration.ofMillis(1));
        assertThat(remembered.quote(SOFA, FIRST)).isEmpty();
        assertThat(remembered.quote(SOFA, code(1))).isPresent();

        clock.advance(Duration.ofHours(1));
        remembered.forgetOld();
        assertThat(remembered.size()).as("though nobody asks for it").isZero();
    }

    @Test
    void anEmptiedRoomIsForgottenAndNoOther() {
        add(SOFA, FIRST, "oi");
        add(GAMES, FIRST, "oi");

        remembered.forget(SOFA);

        assertThat(remembered.authorOf(SOFA, FIRST)).isEmpty();
        assertThat(remembered.authorOf(GAMES, FIRST)).isPresent();
    }

    @Test
    void reactionsComeInTheOrderEachKindAndPersonFirstCame() {
        add(SOFA, FIRST, "oi");

        react("😂", true, "BIA");
        react("👍", true, "ANA");
        assertThat(react("😂", true, "ANA")).contains(List.of(
                new Reaction("😂", List.of(new Who("BIA", "name of BIA"), new Who("ANA", "name of ANA"))),
                new Reaction("👍", List.of(new Who("ANA", "name of ANA")))));

        assertThat(react("😂", true, "ANA")).as("already so").isEmpty();
        assertThat(react("🎉", false, "ANA")).as("never there").isEmpty();
        react("😂", false, "BIA");
        assertThat(react("😂", false, "ANA")).as("nobody has it any more").contains(List.of(
                new Reaction("👍", List.of(new Who("ANA", "name of ANA")))));
        assertThat(react("👍", false, "ANA")).contains(List.of());
    }

    @Test
    void aMessageHolds20Kinds() {
        add(SOFA, FIRST, "oi");
        for (int i = 0; i < 20; i++) {
            react(Character.toString(0x1F600 + i), true, "ANA");
        }

        assertThatThrownBy(() -> react("❤️", true, "BIA")).isInstanceOf(NameRules.RuleBroken.class)
                .hasMessage("A message holds up to 20 different reactions.");
        assertThat(react("❤️", false, "BIA")).isEmpty();
        assertThat(react("😀", true, "BIA")).as("a kind that's there").isPresent();
        react("😁", false, "ANA");
        assertThat(react("❤️", true, "BIA")).as("one went").isPresent();
    }

    @Test
    void ofADeletedMessageOnlyWhoseItWasStays() {
        add(SOFA, FIRST, "oi");
        react("😂", true, "ANA");

        assertThat(remembered.delete(SOFA, FIRST)).isTrue();

        assertThat(remembered.delete(SOFA, FIRST)).as("already").isFalse();
        assertThat(remembered.authorOf(SOFA, FIRST)).contains("ANA00001");
        assertThat(remembered.quote(SOFA, FIRST)).isEmpty();
        assertThatThrownBy(() -> react("😂", true, "ANA")).isInstanceOf(NoMessageException.class);
        assertThatThrownBy(() -> react("😂", false, "ANA")).isInstanceOf(NoMessageException.class);
        assertThatThrownBy(() -> remembered.delete(SOFA, code(1))).isInstanceOf(NoMessageException.class);
    }

    private void add(String room, String message, String text) {
        remembered.add(room, message, clock.instant(), "ANA00001", "Ana", text);
    }

    private Optional<List<Reaction>> react(String emoji, boolean on, String person) {
        return remembered.react(SOFA, FIRST, emoji, on, person, "name of " + person);
    }

    private static String code(int i) {
        return "MSG%05d".formatted(i);
    }
}
