package dev.hbrauveres.xove.events;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** An {@link EventSink} that keeps what it's given, for tests to read. */
public class CapturedEvents implements EventSink {

    private final List<Delivered> delivered = new CopyOnWriteArrayList<>();
    private final AtomicInteger resyncs = new AtomicInteger();

    @Override
    public void deliver(Delivered event) {
        delivered.add(event);
    }

    @Override
    public void resync() {
        resyncs.incrementAndGet();
    }

    public List<Delivered> all() {
        return List.copyOf(delivered);
    }

    public List<Delivered> ofType(String type) {
        return delivered.stream().filter(e -> e.type().equals(type)).toList();
    }

    public int resyncs() {
        return resyncs.get();
    }

    public void clear() {
        delivered.clear();
        resyncs.set(0);
    }
}
