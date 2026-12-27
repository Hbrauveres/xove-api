package dev.hbrauveres.xove.auth.app;

import dev.hbrauveres.xove.auth.ConfirmMark;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

/**
 * An app left open is never "back after days away" (workspace spec 0398): while its event stream is
 * open, its session's last visit is renewed every hour. A browser's isn't: there, only opening Xovê
 * is a visit.
 */
@Component
public class AppVisits {

    static final Duration EVERY = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(AppVisits.class);

    private final ConfirmMark confirmMark;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    private final TaskScheduler scheduler;
    /** The app sessions with a stream open on this copy, and how many each has. */
    private final Map<String, Integer> open = new ConcurrentHashMap<>();

    public AppVisits(ConfirmMark confirmMark, FindByIndexNameSessionRepository<? extends Session> sessions,
                     @Qualifier("eventsScheduler") TaskScheduler scheduler) {
        this.confirmMark = confirmMark;
        this.sessions = sessions;
        this.scheduler = scheduler;
    }

    @PostConstruct
    void start() {
        scheduler.scheduleAtFixedRate(this::renew, Instant.now().plus(EVERY), EVERY);
    }

    /** A stream opened. What it gives back is to be run once, when the stream ends. */
    public Runnable opened(HttpSession session) {
        if (!ConfirmMark.isApp(session)) {
            return () -> { };
        }
        confirmMark.visit(session);
        String id = session.getId();
        open.merge(id, 1, Integer::sum);
        return () -> open.computeIfPresent(id, (k, streams) -> streams == 1 ? null : streams - 1);
    }

    void renew() {
        open.keySet().forEach(id -> {
            try {
                renew(sessions, id);
            } catch (RuntimeException e) {
                log.warn("an open app's visit wasn't renewed; the next hour tries again", e);
            }
        });
    }

    private <S extends Session> void renew(FindByIndexNameSessionRepository<S> all, String id) {
        S session = all.findById(id);
        if (session != null) {
            confirmMark.stillHere(session);
            all.save(session);
        }
    }
}
