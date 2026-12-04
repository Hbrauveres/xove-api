package dev.hbrauveres.xove.events;

import java.io.IOException;

/** Where a tab's events are written: its open HTTP answer ({@link SseTabOutput}), or a test's list. */
public interface TabOutput {

    /** One event: its name and its fields as JSON. */
    void event(String name, String json) throws IOException;

    /** A comment line, which keeps an idle stream open through the proxies. */
    void comment(String text) throws IOException;

    /** Ends the answer: the browser reconnects by itself. */
    void close();
}
