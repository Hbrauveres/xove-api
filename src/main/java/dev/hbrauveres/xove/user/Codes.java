package dev.hbrauveres.xove.user;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Optional;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * A person's public code: 8 characters of Crockford's base32 (no I, L, O or U), stored in
 * capitals without the hyphen, written {@code K7Q4-M2XP}. Random and unrelated to the id.
 */
@Component
public class Codes {

    static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    public static final int LENGTH = 8;
    private static final Pattern STORED = Pattern.compile("[0-9A-HJKMNP-TV-Z]{8}");

    private final RandomGenerator random;

    @Autowired
    public Codes() {
        this(new SecureRandom());
    }

    Codes(RandomGenerator random) {
        this.random = random;
    }

    public String draw() {
        var code = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    /** A code as someone typed or pasted it: any case, with or without the hyphen or spaces. */
    public static Optional<String> read(String typed) {
        if (typed == null) {
            return Optional.empty();
        }
        String code = typed.strip().replace("-", "").toUpperCase(Locale.ROOT);
        return isCode(code) ? Optional.of(code) : Optional.empty();
    }

    public static boolean isCode(String stored) {
        return stored != null && STORED.matcher(stored).matches();
    }

    public static String written(String stored) {
        return stored.substring(0, 4) + "-" + stored.substring(4);
    }
}
