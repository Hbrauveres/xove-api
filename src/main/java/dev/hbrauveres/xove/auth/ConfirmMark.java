package dev.hbrauveres.xove.auth;

import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

/**
 * Whether "Is this you?" comes before going in (workspace spec 0295): right after a Google
 * sign-in of an account that already existed, and on coming back after {@link #AWAY} or more.
 * Kept in the session, per browser: the mark until Continue, and the time of the last visit.
 */
@Component
public class ConfirmMark {

    /** How long away before a browser still signed in asks "Is this you?" again. */
    static final Duration AWAY = Duration.ofDays(3);

    static final String MARK = "xove.confirm";
    static final String LAST_VISIT = "xove.lastVisitAt";

    /** A session the desktop app traded for (workspace spec 0398). */
    private static final String APP = "xove.app";

    private final Clock clock;

    public ConfirmMark(Clock clock) {
        this.clock = clock;
    }

    /** After Google: an account that already existed is asked; a new one isn't. */
    public void signedIn(HttpSession session, boolean existed) {
        session.setAttribute(LAST_VISIT, clock.instant());
        if (existed) session.setAttribute(MARK, Boolean.TRUE);
        else session.removeAttribute(MARK);
    }

    /** The desktop app's own session, after Google: asked as a browser is. */
    public void appSignedIn(HttpSession session, boolean existed) {
        session.setAttribute(APP, Boolean.TRUE);
        signedIn(session, existed);
    }

    public static boolean isApp(HttpSession session) {
        return session.getAttribute(APP) != null;
    }

    /** An app that never closed: the time counts as being here, and a question already due stays. */
    public void stillHere(Session session) {
        session.setAttribute(LAST_VISIT, clock.instant());
    }

    /** A visit (the app reading who's signed in): marks a long absence, renews the last visit, says whether to ask. */
    public boolean visit(HttpSession session) {
        Instant now = clock.instant();
        if (session.getAttribute(LAST_VISIT) instanceof Instant last
                && Duration.between(last, now).compareTo(AWAY) >= 0) {
            session.setAttribute(MARK, Boolean.TRUE);
        }
        session.setAttribute(LAST_VISIT, now);
        return Boolean.TRUE.equals(session.getAttribute(MARK));
    }

    /** Continue as …: going in. */
    public void clear(HttpSession session) {
        session.removeAttribute(MARK);
    }
}
