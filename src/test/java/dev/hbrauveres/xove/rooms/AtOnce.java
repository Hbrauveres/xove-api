package dev.hbrauveres.xove.rooms;

import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/** Two things at the same moment, each in its own transaction. */
final class AtOnce {

    private AtOnce() {
    }

    /** Both start together; how many weren't refused. */
    static long atOnce(Callable<?> one, Callable<?> other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var running = Stream.of(one, other).map(work -> threads.submit(() -> {
                start.await();
                try {
                    work.call();
                    return 1L;
                } catch (org.springframework.web.server.ResponseStatusException | BannedException
                         | RestrictedException refused) {
                    return 0L;
                }
            })).toList();
            long done = 0;
            for (var each : running) {
                done += each.get();
            }
            return done;
        }
    }
}
