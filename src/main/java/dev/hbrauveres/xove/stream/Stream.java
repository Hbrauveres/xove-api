package dev.hbrauveres.xove.stream;

import java.time.Instant;

/**
 * One live stream: whose it is (their code), what it shows, where it comes from, how it's sent, since when;
 * and its cover, or null until its app gives one: all that someone outside the room gets of it ({@link Cover}).
 */
public record Stream(String code, StreamKind kind,
                     SharingConnection connection, StreamSettings settings, Instant since, Cover cover) {

    Stream with(SharingConnection connection, StreamSettings settings) {
        return new Stream(code, kind, connection, settings, since, cover);
    }

    Stream with(Cover cover) {
        return new Stream(code, kind, connection, settings, since, cover);
    }

    boolean isOf(String code, StreamKind kind) {
        return this.code.equals(code) && this.kind == kind;
    }
}
