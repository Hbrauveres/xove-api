package dev.hbrauveres.xove.events;

import java.util.Set;

/** Everything a stream starts with, and what it says about who may hear what from then on. */
public interface TabSnapshot {

    boolean member();

    /** Has a seat in today's room. */
    boolean seated();

    boolean forAdmin();

    /** The room people created that they have a seat in, or null. */
    default String insideOf() {
        return null;
    }

    /** The rooms they're a member of. */
    default Set<String> roomCodes() {
        return Set.of();
    }
}
