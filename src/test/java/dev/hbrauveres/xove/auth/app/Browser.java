package dev.hbrauveres.xove.auth.app;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** A client with its own cookies: a browser, or the desktop app. It follows no redirect by itself. */
final class Browser {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private final String site;
    private final Map<String, String> cookies = new TreeMap<>();

    Browser(int port) {
        this.site = "http://localhost:" + port;
    }

    HttpResponse<String> get(String path) {
        return send("GET", path, null, Map.of());
    }

    HttpResponse<String> get(String path, Map<String, String> headers) {
        return send("GET", path, null, headers);
    }

    /** An answer that never ends: what has come so far, until it's closed. */
    InputStream open(String path) throws IOException, InterruptedException {
        return HTTP.send(request("GET", path, null, Map.of()), HttpResponse.BodyHandlers.ofInputStream()).body();
    }

    HttpResponse<String> post(String path, String json, Map<String, String> headers) {
        return send("POST", path, json, headers);
    }

    /** A change, with the CSRF token the web app copies from its cookie. */
    HttpResponse<String> change(String method, String path) {
        return send(method, path, null, Map.of("X-XSRF-TOKEN", cookies.get("XSRF-TOKEN")));
    }

    Map<String, String> cookies() {
        return Map.copyOf(cookies);
    }

    private HttpRequest request(String method, String path, String json, Map<String, String> headers) {
        var request = HttpRequest.newBuilder(URI.create(site + path)).method(method, json == null
                ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        if (json != null && !headers.containsKey("Content-Type")) request.header("Content-Type", "application/json");
        if (!cookies.isEmpty()) {
            request.header("Cookie", cookies.entrySet().stream().map(c -> c.getKey() + "=" + c.getValue())
                    .collect(Collectors.joining("; ")));
        }
        headers.forEach(request::header);
        return request.build();
    }

    private HttpResponse<String> send(String method, String path, String json, Map<String, String> headers) {
        try {
            var response = HTTP.send(request(method, path, json, headers), HttpResponse.BodyHandlers.ofString());
            for (String set : response.headers().allValues("Set-Cookie")) {
                String[] pair = set.split(";", 2)[0].split("=", 2);
                if (set.contains("Max-Age=0")) cookies.remove(pair[0]);
                else cookies.put(pair[0], pair[1]);
            }
            return response;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
