package dev.hbrauveres.xove.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Where a Google sign-in comes back to (workspace spec 0295). The web app starts it with
 * {@code next=signed-in} (in Google's window, or in the tab when the window is blocked): it then
 * comes back to {@code /signed-in}, which tells the page underneath and closes the window.
 * Without it, it comes back where it always has, so an older web app keeps working.
 * Runs in the security chain, before Spring sends the browser to Google.
 */
public class SignInReturn extends OncePerRequestFilter {

    public static final String START = "/api/oauth2/authorization/";
    static final String WINDOW = "signed-in";
    static final String KEY = "xove.signInReturn";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(request.getContextPath() + START);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (WINDOW.equals(request.getParameter("next"))) {
            remember(request.getSession());
        } else {
            HttpSession session = request.getSession(false);
            if (session != null) session.removeAttribute(KEY);
        }
        chain.doFilter(request, response);
    }

    static void remember(HttpSession session) {
        session.setAttribute(KEY, Boolean.TRUE);
    }

    /** Whether this sign-in comes back to {@code /signed-in}; forgotten once read. */
    public static boolean take(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || session.getAttribute(KEY) == null) return false;
        session.removeAttribute(KEY);
        return true;
    }

    /** The address after the sign-in: {@code to} today, or {@code /signed-in} for the window. */
    public static String after(boolean window, String to, String error) {
        if (!window) return error == null ? to : "/?error=" + error;
        return error == null ? "/signed-in" : "/signed-in?error=" + error;
    }
}
