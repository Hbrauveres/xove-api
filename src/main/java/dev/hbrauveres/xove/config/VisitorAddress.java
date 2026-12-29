package dev.hbrauveres.xove.config;

import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;

/** Where a request came from: what Cloudflare says, which is in front of the API, or else the connection's own. */
public final class VisitorAddress {

    private static final Pattern ADDRESS = Pattern.compile("[0-9a-fA-F:.]{2,45}");

    private VisitorAddress() {
    }

    public static String of(HttpServletRequest request) {
        String visitor = request.getHeader("CF-Connecting-IP");
        return visitor != null && ADDRESS.matcher(visitor).matches() ? visitor : request.getRemoteAddr();
    }
}
