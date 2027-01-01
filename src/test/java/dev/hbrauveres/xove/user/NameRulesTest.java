package dev.hbrauveres.xove.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NameRulesTest {

    @Test
    void trimsAndMakesRunsOfSpacesOne() {
        assertThat(NameRules.name("  Ana \t  Lima  ")).isEqualTo("Ana Lima");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Jo", "Marília", "Łukasz", "東京の友達", "Ana 🎮", "👩‍💻👩‍💻", "Dr. O'Neil-Smith, Jr."})
    void acceptsAnyLanguagePunctuationAndEmoji(String name) {
        assertThat(NameRules.name(name)).isEqualTo(name);
    }

    @Test
    void countsAnEmojiAsOneCharacter() {
        assertThat(NameRules.name("👩‍💻" .repeat(32))).isNotEmpty();
        assertThatThrownBy(() -> NameRules.name("👩‍💻".repeat(33))).hasMessage("A name needs 2 to 32 characters.");
    }

    @Test
    void refusesWhatItsColumnCannotHoldEvenUnderTheCharacterLimit() {
        // 2 characters to the eye, but each carries 100 accent marks: past the 4 code points a
        // character may take.
        String heavy = ("a" + "\u0301".repeat(100)).repeat(2);
        assertThatThrownBy(() -> NameRules.name(heavy)).hasMessage("A name needs 2 to 32 characters.");
        assertThatThrownBy(() -> NameRules.about(heavy.repeat(4))).hasMessage("About holds up to 160 characters.");
    }

    @Test
    void aDescriptionIsOneLineOfUpTo80AndNothingWhenEmpty() {
        assertThat(NameRules.description("  Filmes \t de   sexta ")).isEqualTo("Filmes de sexta");
        assertThat(NameRules.description("x")).isEqualTo("x");
        assertThat(NameRules.description("👩‍💻".repeat(80))).isNotEmpty();
        assertThat(NameRules.description(" \n ")).isNull();
        assertThatThrownBy(() -> NameRules.description("x".repeat(81))).hasMessage("A description holds up to 80 characters.");
        assertThatThrownBy(() -> NameRules.description("um\ndois")).hasMessage("A description is one line.");
        assertThatThrownBy(() -> NameRules.description("<b>")).hasMessage("A description can't have < or >.");
        assertThatThrownBy(() -> NameRules.description("a\u202Eb"))
                .hasMessage("A description can't have invisible or direction-changing characters.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "A", "  B  "})
    void refusesNamesShorterThanTwo(String name) {
        assertThatThrownBy(() -> NameRules.name(name)).hasMessage("A name needs 2 to 32 characters.");
    }

    @Test
    void refusesNamesLongerThan32() {
        assertThatThrownBy(() -> NameRules.name("x".repeat(33))).hasMessage("A name needs 2 to 32 characters.");
    }

    @Test
    void refusesMarkup() {
        assertThatThrownBy(() -> NameRules.name("<b>Ana</b>")).hasMessage("A name can't have < or >.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ana\u200B", "\u202EanA", "Ana\u2066x", "A\u200Fna", "ㅤㅤ", "Ana\u0007"})
    void refusesInvisibleAndDirectionCharacters(String name) {
        assertThatThrownBy(() -> NameRules.name(name))
                .hasMessage("A name can't have invisible or direction-changing characters.");
    }

    @Test
    void anAboutKeepsLineBreaksAndIsOptional() {
        assertThat(NameRules.about("  Games  \n\n  and films ")).isEqualTo("Games\n\nand films");
        assertThat(NameRules.about("   ")).isNull();
        assertThat(NameRules.about(null)).isNull();
    }

    @Test
    void anAboutHoldsUpTo160Characters() {
        assertThat(NameRules.about("a".repeat(160))).hasSize(160);
        assertThatThrownBy(() -> NameRules.about("a".repeat(161))).hasMessage("About holds up to 160 characters.");
        assertThatThrownBy(() -> NameRules.about("<script>")).hasMessage("About can't have < or >.");
    }

    @Test
    void aNewAccountTakesGooglesNameOrMember() {
        assertThat(NameRules.firstName("Ana Lima")).isEqualTo("Ana Lima");
        assertThat(NameRules.firstName(null)).isEqualTo("Member");
        assertThat(NameRules.firstName("A")).isEqualTo("Member");
        assertThat(NameRules.firstName("x".repeat(40))).isEqualTo("x".repeat(32));
    }
}
