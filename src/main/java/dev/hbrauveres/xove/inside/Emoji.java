package dev.hbrauveres.xove.inside;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Whether something is exactly one emoji, by the shapes Unicode gives them (UTS #51): a picture, with a skin
 * tone or not; up to {@link #MOST_JOINED} of them joined into one (a family, a job, a heart on fire); a keycap;
 * a flag. Digits, letters and a skin tone alone aren't, though Unicode counts them among emoji.
 *
 * <p>Java has no list of the joined ones that exist, so any pictures with a joiner between them pass.
 */
final class Emoji {

    /** A family of four: no emoji joins more. */
    private static final int MOST_JOINED = 4;
    /** In {@code char}s, longer than any. */
    private static final int LONGEST = 32;

    private static final int JOINER = 0x200D;
    /** Asks for the emoji's look where the character alone may be drawn as text: ❤ and ❤️. */
    private static final int EMOJI_LOOK = 0xFE0F;
    private static final int KEYCAP = 0x20E3;
    private static final int BLACK_FLAG = 0x1F3F4;
    private static final int TAG = 0xE0000;
    private static final int LAST_TAG = 0xE007F;

    /** England, Scotland and Wales: the flags written with tags. */
    private static final Set<String> PARTS = Set.of("gbeng", "gbsct", "gbwls");
    /** Flags of what isn't in Java's list of countries. */
    private static final Set<String> COUNTRIES = Stream.concat(Arrays.stream(java.util.Locale.getISOCountries()),
            Stream.of("AC", "CP", "CQ", "DG", "EA", "EU", "IC", "TA", "UN", "XK")).collect(Collectors.toUnmodifiableSet());

    private final int[] typed;
    private final StringBuilder written = new StringBuilder();
    private int at;

    private Emoji(String typed) {
        this.typed = typed.codePoints().toArray();
    }

    /** The emoji, always written the same way ({@code ❤} as {@code ❤️}); empty for anything else. */
    static Optional<String> one(String typed) {
        if (typed == null || typed.isEmpty() || typed.length() > LONGEST) {
            return Optional.empty();
        }
        Emoji emoji = new Emoji(typed);
        boolean one = (emoji.keycap() || emoji.flag() || emoji.pictures()) && emoji.at == emoji.typed.length;
        return one ? Optional.of(emoji.written.toString()) : Optional.empty();
    }

    private boolean keycap() {
        int key = peek();
        if (!(key >= '0' && key <= '9' || key == '#' || key == '*')) {
            return false;
        }
        at = typed.length;
        write(key, EMOJI_LOOK, KEYCAP);
        return typed[at - 1] == KEYCAP && (at == 2 || at == 3 && typed[1] == EMOJI_LOOK);
    }

    private boolean flag() {
        if (typed.length == 2 && isFlagLetter(typed[0]) && isFlagLetter(typed[1])) {
            at = 2;
            write(typed);
            return COUNTRIES.contains(letter(typed[0]) + letter(typed[1]));
        }
        if (peek() == BLACK_FLAG && typed.length > 2 && typed[typed.length - 1] == LAST_TAG) {
            StringBuilder part = new StringBuilder();
            for (int i = 1; i < typed.length - 1; i++) {
                part.appendCodePoint(Math.max(0, typed[i] - TAG));
            }
            at = typed.length;
            write(typed);
            return PARTS.contains(part.toString());
        }
        return false;
    }

    private boolean pictures() {
        int joined = 0;
        do {
            if (++joined > MOST_JOINED || !picture(joined > 1)) {
                return false;
            }
        } while (joins());
        return true;
    }

    private boolean joins() {
        if (!take(JOINER)) {
            return false;
        }
        write(JOINER);
        return true;
    }

    private boolean picture(boolean afterAnother) {
        int picture = peek();
        if (!isPicture(picture) && !(afterAnother && isHair(picture))) {
            return false;
        }
        at++;
        write(picture);
        if (Character.isEmojiModifierBase(picture) && Character.isEmojiModifier(peek())) {
            write(peek());
            at++;
            return true;
        }
        take(EMOJI_LOOK);
        if (Character.isEmoji(picture) && !Character.isEmojiPresentation(picture)) {
            write(EMOJI_LOOK);
        }
        return true;
    }

    /** Or one newer than this Java, in the places Unicode keeps for them. */
    private static boolean isPicture(int c) {
        return Character.isEmoji(c) && !Character.isEmojiComponent(c)
                || Character.isExtendedPictographic(c) && Character.getType(c) == Character.UNASSIGNED;
    }

    /** Red, curly, none or white: only as part of someone. */
    private static boolean isHair(int c) {
        return c >= 0x1F9B0 && c <= 0x1F9B3;
    }

    private static boolean isFlagLetter(int c) {
        return c >= 0x1F1E6 && c <= 0x1F1FF;
    }

    private static String letter(int flagLetter) {
        return Character.toString('A' + flagLetter - 0x1F1E6);
    }

    /** 0 past the end, which is no emoji. */
    private int peek() {
        return at < typed.length ? typed[at] : 0;
    }

    private boolean take(int c) {
        if (peek() != c) {
            return false;
        }
        at++;
        return true;
    }

    private void write(int... points) {
        for (int point : points) {
            written.appendCodePoint(point);
        }
    }
}
