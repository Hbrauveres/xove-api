package dev.hbrauveres.xove;

import java.time.Instant;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** The app's clock in the test's hands. Several test classes share it: each test sets it before anything else. */
@TestConfiguration(proxyBeanMethods = false)
public class TestClock {

    /** Long before any test's own time: some things count only once the API has been up for a while. */
    private static final Instant STARTED = Instant.parse("2026-01-01T00:00:00Z");

    @Bean
    @Primary
    MutableClock testClock() {
        return new MutableClock(STARTED);
    }
}
