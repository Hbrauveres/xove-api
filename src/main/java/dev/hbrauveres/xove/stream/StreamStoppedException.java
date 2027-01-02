package dev.hbrauveres.xove.stream;

/** This very track was stopped by someone who may: another share is another track, started by its person. */
public class StreamStoppedException extends RuntimeException {

    public StreamStoppedException() {
        super("A moderator stopped this stream. Share again to start another.");
    }
}
