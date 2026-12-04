package dev.hbrauveres.xove.stream;

import java.time.Instant;

/** One live stream: whose it is (their code), what it shows, where it comes from, how it's sent, since when. */
public record Stream(String code, StreamKind kind,
                     SharingConnection connection, StreamSettings settings, Instant since) {

    Stream with(SharingConnection connection, StreamSettings settings) {
        return new Stream(code, kind, connection, settings, since);
    }

    boolean isOf(String code, StreamKind kind) {
        return this.code.equals(code) && this.kind == kind;
    }
}
