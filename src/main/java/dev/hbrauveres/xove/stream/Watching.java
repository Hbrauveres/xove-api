package dev.hbrauveres.xove.stream;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Who has which stream on their stage (spec 0104), so the people panel can say "Watching
 * Ana". Kept in memory like the streams: after a restart, each page reports it again.
 * Nothing runs on a timer: what's out of date is left out when it's read.
 */
public class Watching {

    /** {@code code} has {@code sharerCode}'s {@code kind} on their stage. */
    public record Watch(String code, String sharerCode, StreamKind kind) {
    }

    /** By the watching person's user id. */
    private final Map<String, Watch> watches = new HashMap<>();

    public synchronized void watch(String code, String sharerCode, StreamKind kind) {
        watches.put(code, new Watch(code, sharerCode, kind));
    }

    /** An empty stage, or someone who left. */
    public synchronized void clear(String code) {
        watches.remove(code);
    }

    /** What seated people watch, of the streams still live; by user id. */
    public synchronized List<Watch> current(Predicate<String> seated, Streams streams) {
        List<Stream> live = streams.all();
        return watches.values().stream()
                .filter(w -> seated.test(w.code()))
                .filter(w -> live.stream().anyMatch(s -> s.code().equals(w.sharerCode()) && s.kind() == w.kind()))
                .sorted(Comparator.comparing(Watch::code))
                .toList();
    }

    /** Forgets everyone. Only for tests, which share one across a Spring context. */
    public synchronized void reset() {
        watches.clear();
    }
}
