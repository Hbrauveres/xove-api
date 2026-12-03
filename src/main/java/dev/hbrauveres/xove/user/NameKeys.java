package dev.hbrauveres.xove.user;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** A name as the search compares it: lowercase, accents taken off ("Marília" → "marilia"). */
public final class NameKeys {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");

    private NameKeys() {
    }

    public static String of(String name) {
        String plain = MARKS.matcher(Normalizer.normalize(name, Normalizer.Form.NFD)).replaceAll("");
        return plain.toLowerCase(Locale.ROOT);
    }
}
