package dev.hbrauveres.xove.events;

import java.util.Optional;

/** Builds a person's snapshot from this copy's memory and the database. */
public interface Snapshots {

    /** Empty when nobody has this code any more. */
    Optional<Snapshot> of(String code);
}
