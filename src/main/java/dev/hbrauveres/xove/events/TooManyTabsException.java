package dev.hbrauveres.xove.events;

/** One person already has {@link EventHub#MAX_TABS} streams open. */
public class TooManyTabsException extends RuntimeException {

    public TooManyTabsException() {
        super("Too many tabs open. Close one and reload.");
    }
}
