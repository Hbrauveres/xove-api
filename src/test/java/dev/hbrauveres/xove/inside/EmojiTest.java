package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** What counts as exactly one emoji. */
class EmojiTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "😂", "👍", "👍🏽", "✌🏿", "❤️", "☠️", "©️",
            "🇧🇷", "🇪🇺", "🏴󠁧󠁢󠁳󠁣󠁴󠁿", "🏳️‍🌈", "🏴‍☠️",
            "1️⃣", "#️⃣", "*️⃣",
            "👨‍👩‍👧‍👦", "👩🏽‍💻", "👩🏻‍🦰", "🧑🏻‍❤️‍💋‍🧑🏿", "🏃🏻‍♀️‍➡️", "❤️‍🔥", "👁️‍🗨️", "🐻‍❄️"})
    void oneEmojiStaysAsItIs(String emoji) {
        assertThat(Emoji.one(emoji)).contains(emoji);
    }

    @Test
    void oneNewerThanThisJavaPasses() {
        String newer = Character.toString(0x1FAE9);

        assertThat(Emoji.one(newer)).contains(newer);
    }

    /** Or the same heart, from two keyboards, would be two reactions. */
    @ParameterizedTest
    @CsvSource({"❤,❤️", "1⃣,1️⃣", "❤‍🔥,❤️‍🔥", "🏳‍🌈,🏳️‍🌈", "😂️,😂"})
    void theSameEmojiIsAlwaysWrittenTheSameWay(String typed, String written) {
        assertThat(Emoji.one(typed)).contains(written);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "1", "12", "#", "a", "é", "oi", "<", " ",
            "oi 😂", "😂!", " 😂", "1😂",
            "😂😂", "👍🏽👍", "❤️❤️", "🇧🇷🇵🇹", "1️⃣2️⃣", "❤🏽",
            "🇧", "🇿🇿", "🏴󠁧󠁢󠁿", "🏽", "🦰", "️", "‍", "⃣", "1️",
            "👨‍", "‍👨", "👨‍‍👩", "👨‍a", "👨‍1", "👨‍🇧🇷", "👨‍👩‍👧‍👦‍👦", "❤︎"})
    void anythingElseIsNot(String typed) {
        assertThat(Emoji.one(typed)).isEmpty();
    }

    @Test
    void aVeryLongOneIsNot() {
        assertThat(Emoji.one("👨" + "‍👨".repeat(10_000))).isEmpty();
    }
}
