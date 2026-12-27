package dev.hbrauveres.xove.auth.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.regex.Pattern;

/** The scrambled copies kept in place of a secret, as PKCE (RFC 7636) makes them. */
final class AppChallenge {

    private static final Pattern SHAPE = Pattern.compile("[A-Za-z0-9_-]{43}");

    private AppChallenge() {
    }

    static boolean isOne(String text) {
        return text != null && SHAPE.matcher(text).matches();
    }

    /** SHA-256, in base64 for addresses, without its padding: 43 characters. */
    static String of(String secret) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
