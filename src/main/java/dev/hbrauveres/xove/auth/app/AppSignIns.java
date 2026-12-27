package dev.hbrauveres.xove.auth.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * The one-time codes that hand a sign-in from the browser to the desktop app (workspace spec 0398).
 * They're in the database, so a deploy between making one and trading it changes nothing.
 */
@Component
public class AppSignIns {

    static final Duration LIFE = Duration.ofMinutes(1);
    private static final int CODE_BYTES = 32;

    private final JdbcClient db;
    private final PendingSignIns pending;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public AppSignIns(JdbcClient db, PendingSignIns pending, Clock clock) {
        this.db = db;
        this.pending = pending;
        this.clock = clock;
    }

    /** A new code for this sign-in. Only its hash is kept. Those that ran out go now. */
    String code(PendingSignIns.Pending signIn, boolean known) {
        Instant now = clock.instant();
        db.sql("delete from app_sign_ins where expires_at <= ?").param(at(now)).update();

        byte[] bytes = new byte[CODE_BYTES];
        random.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.sql("insert into app_sign_ins (code_hash, challenge, pending_id, known, expires_at) values (?, ?, ?, ?, ?)")
                .params(AppChallenge.of(code), signIn.challenge(), signIn.id(), known, at(now.plus(LIFE)))
                .update();
        return code;
    }

    /**
     * Who signed in, for the code and the app's secret. Any try ends the code, in one step in the
     * database, so of two at once only one gets it; the time and the secret are checked after.
     */
    Optional<Trade> trade(String code, String secret) {
        if (code == null || secret == null) {
            return Optional.empty();
        }
        return db.sql("delete from app_sign_ins where code_hash = ? returning challenge, pending_id, known, expires_at")
                .param(AppChallenge.of(code))
                .query((row, n) -> new Row(row.getString("challenge"), row.getString("pending_id"),
                        row.getBoolean("known"), row.getObject("expires_at", OffsetDateTime.class).toInstant()))
                .optional()
                .flatMap(row -> {
                    Optional<Authentication> who = pending.take(row.pendingId());
                    boolean right = same(row.challenge(), AppChallenge.of(secret))
                            && clock.instant().isBefore(row.expiresAt());
                    return who.filter(w -> right).map(w -> new Trade(w, row.known()));
                });
    }

    /** @param known the account existed before this sign-in */
    record Trade(Authentication who, boolean known) {
    }

    private record Row(String challenge, String pendingId, boolean known, Instant expiresAt) {
    }

    private static boolean same(String one, String other) {
        return MessageDigest.isEqual(one.getBytes(StandardCharsets.US_ASCII), other.getBytes(StandardCharsets.US_ASCII));
    }

    private static OffsetDateTime at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
