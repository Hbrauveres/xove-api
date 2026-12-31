package dev.hbrauveres.xove.inside;

/** The person chose something newer than this request, here or in another app of theirs. Nothing was done. */
public class OutdatedMoveException extends RuntimeException {

    private final long moved;

    OutdatedMoveException(long moved) {
        super("You chose something else since.");
        this.moved = moved;
    }

    /** When they last moved. */
    public long moved() {
        return moved;
    }
}
