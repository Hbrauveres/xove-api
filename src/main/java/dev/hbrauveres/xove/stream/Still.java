package dev.hbrauveres.xove.stream;

import java.time.Instant;
import java.util.zip.CRC32;

/**
 * A small picture of what a stream shows, for its room's members on Home (workspace #456). It's someone's
 * screen: kept only here, in memory, with its stream. Not a record, so that nothing ever writes it out by itself.
 */
public final class Still {

    private final byte[] jpeg;
    private final Instant at;
    private final String tag;

    /** @param jpeg drawn again by the API, never as it came */
    public Still(byte[] jpeg, Instant at) {
        this.jpeg = jpeg;
        this.at = at;
        CRC32 sum = new CRC32();
        sum.update(jpeg);
        this.tag = Long.toHexString(sum.getValue());
    }

    public byte[] jpeg() {
        return jpeg;
    }

    /** When it came. */
    public Instant at() {
        return at;
    }

    /** The same for the same picture. */
    public String tag() {
        return tag;
    }
}
