package dev.hbrauveres.xove.stream;

import java.time.Instant;

/**
 * One live stream: whose it is (their code), what it shows, where it comes from, how it's sent, since when;
 * its cover, or null until its app gives one: what the room looked at from outside shows of it ({@link Cover});
 * and its newest still, or null: what Home shows of it ({@link Still}).
 */
public record Stream(String code, StreamKind kind,
                     SharingConnection connection, StreamSettings settings, Instant since, Cover cover,
                     Still still) {

    Stream with(SharingConnection connection, StreamSettings settings) {
        // Another connection can show something else: a still is of what it was taken from.
        Still same = connection.equals(this.connection) ? still : null;
        return new Stream(code, kind, connection, settings, since, cover, same);
    }

    Stream with(Cover cover) {
        return new Stream(code, kind, connection, settings, since, cover, still);
    }

    Stream with(Still still) {
        return new Stream(code, kind, connection, settings, since, cover, still);
    }

    boolean isOf(String code, StreamKind kind) {
        return this.code.equals(code) && this.kind == kind;
    }
}
