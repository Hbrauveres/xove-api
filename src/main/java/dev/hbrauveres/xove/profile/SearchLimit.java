package dev.hbrauveres.xove.profile;

import dev.hbrauveres.xove.config.MinuteLimit;
import java.time.Clock;
import org.springframework.stereotype.Component;

/** At most 30 searches a minute per person (ADR-0121). */
@Component
public class SearchLimit extends MinuteLimit {

    static final int SEARCHES = 30;

    public SearchLimit(Clock clock) {
        super(SEARCHES, clock);
    }
}
