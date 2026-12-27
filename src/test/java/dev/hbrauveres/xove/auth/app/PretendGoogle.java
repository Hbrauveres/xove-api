package dev.hbrauveres.xove.auth.app;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Google's side of a sign-in, on this computer: it says whoever a test tells it to. Nothing leaves for the real one. */
final class PretendGoogle {

    record Account(String subject, String email, String name, boolean verified) {
    }

    private record Said(Account account, String nonce) {
    }

    private final HttpServer server;
    private final RSAKey key;
    private final Map<String, Said> codes = new ConcurrentHashMap<>();
    private final Map<String, Account> tokens = new ConcurrentHashMap<>();

    PretendGoogle() {
        try {
            key = new RSAKeyGenerator(2048).keyID("test").algorithm(JWSAlgorithm.RS256).generate();
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/keys", x -> answer(x, new JWKSet(key.toPublicJWK()).toString()));
        server.createContext("/token", this::token);
        server.createContext("/userinfo", this::userInfo);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    void settings(DynamicPropertyRegistry registry) {
        String here = "http://localhost:" + server.getAddress().getPort();
        String google = "spring.security.oauth2.client.provider.google.";
        registry.add(google + "token-uri", () -> here + "/token");
        registry.add(google + "jwk-set-uri", () -> here + "/keys");
        registry.add(google + "user-info-uri", () -> here + "/userinfo");
    }

    /** This account said yes to the request at this address: what Google puts in the way back. */
    String yes(Account account, String toGoogle) {
        String code = UUID.randomUUID().toString();
        codes.put(code, new Said(account, query(toGoogle.substring(toGoogle.indexOf('?') + 1)).get("nonce")));
        return code;
    }

    static Map<String, String> query(String query) {
        return Stream.of(query.split("&")).map(p -> p.split("=", 2)).collect(Collectors.toMap(p -> p[0],
                p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
    }

    private void token(HttpExchange exchange) throws IOException {
        String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Said said = codes.remove(query(form).get("code"));
        if (said == null) {
            exchange.sendResponseHeaders(400, -1);
            return;
        }
        String token = UUID.randomUUID().toString();
        tokens.put(token, said.account());
        answer(exchange, """
                {"access_token":"%s","token_type":"Bearer","expires_in":3600,"scope":"openid email profile","id_token":"%s"}
                """.formatted(token, idToken(said)));
    }

    private String idToken(Said said) {
        Instant now = Instant.now();
        var claims = new JWTClaimsSet.Builder().issuer("https://accounts.google.com").audience("not-configured")
                .subject(said.account().subject()).claim("email", said.account().email())
                .claim("email_verified", said.account().verified()).claim("name", said.account().name())
                .claim("nonce", said.nonce()).issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(3600)))
                .build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
        try {
            jwt.sign(new RSASSASigner(key));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    private void userInfo(HttpExchange exchange) throws IOException {
        Account account = tokens.get(exchange.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length()));
        answer(exchange, "{\"sub\":\"%s\",\"email\":\"%s\",\"email_verified\":%s,\"name\":\"%s\"}".formatted(
                account.subject(), account.email(), account.verified(), account.name()));
    }

    private static void answer(HttpExchange exchange, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
