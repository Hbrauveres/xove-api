package dev.hbrauveres.xove.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.annotation.Order;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.CookieSerializer.CookieValue;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Renews the session's cookie on every request that comes with a valid session, so it runs out 30
 * days after the last visit, as the session does on the server. Spring Session writes the cookie
 * only when a session starts or changes its id. Written before the request goes on, through the same
 * writer as Spring Session's (name, lifetime, HttpOnly, Secure, SameSite in one place): when the
 * request then ends the session (signing out), its clearing comes after this and wins.
 */
@Component
@Order(SessionRepositoryFilter.DEFAULT_ORDER + 1)
public class SessionCookieRenewal extends OncePerRequestFilter {

    private final CookieSerializer cookies;

    public SessionCookieRenewal(CookieSerializer cookies) {
        this.cookies = cookies;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var session = request.getSession(false);
        if (session != null) cookies.writeCookieValue(new CookieValue(request, response, session.getId()));
        chain.doFilter(request, response);
    }
}
