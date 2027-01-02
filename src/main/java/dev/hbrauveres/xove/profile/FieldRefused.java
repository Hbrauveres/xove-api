package dev.hbrauveres.xove.profile;

import java.util.function.Supplier;

/** Something in one field of a profile's save that can't be, and so nothing was saved. Its cause says what. */
final class FieldRefused extends RuntimeException {

    private final String field;

    private FieldRefused(String field, RuntimeException why) {
        super(why);
        this.field = field;
    }

    /** As the request names it. */
    String field() {
        return field;
    }

    static void checking(String field, Runnable work) {
        reading(field, () -> {
            work.run();
            return null;
        });
    }

    static <T> T reading(String field, Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException why) {
            throw new FieldRefused(field, why);
        }
    }
}
