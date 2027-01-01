package dev.hbrauveres.xove.profile;

/** A still of a stream, drawn again as the other pictures people send are, and never near a disk. */
public final class StillPicture {

    /** More than this isn't read. */
    public static final int MAX_BYTES = 200 * 1024;
    /** Of its longer side, and of its shorter one. */
    static final int LONGEST = 640;
    static final int SHORTEST = 16;

    private StillPicture() {
    }

    /** As a JPEG. Refuses what isn't one, and one that's too large or too small. */
    public static byte[] from(byte[] upload) {
        return ImageCheck.still(upload);
    }
}
