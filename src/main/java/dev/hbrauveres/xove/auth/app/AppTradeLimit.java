package dev.hbrauveres.xove.auth.app;

import dev.hbrauveres.xove.config.MinuteLimit;
import java.time.Clock;
import org.springframework.stereotype.Component;

/** At most 10 failed trades a minute from the same address (workspace spec 0398). */
@Component
class AppTradeLimit extends MinuteLimit {

    static final int FAILED = 10;

    AppTradeLimit(Clock clock) {
        super(FAILED, clock);
    }
}
