package dev.hbrauveres.xove.rooms;

/** The room is restricted from this, and nothing was done. Its message, which may be logged, has no reason. */
public class RestrictedException extends RuntimeException {

    private final transient Restriction restriction;

    /** @param restriction as whoever asked may read it */
    RestrictedException(Restriction restriction) {
        super(restriction.kind().said());
        this.restriction = restriction;
    }

    public Restriction restriction() {
        return restriction;
    }
}
