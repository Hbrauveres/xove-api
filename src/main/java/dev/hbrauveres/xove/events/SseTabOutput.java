package dev.hbrauveres.xove.events;

import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** A tab's events as Server-Sent Events, on the answer Spring MVC keeps open. */
class SseTabOutput implements TabOutput {

    private final SseEmitter emitter;

    SseTabOutput(SseEmitter emitter) {
        this.emitter = emitter;
    }

    @Override
    public void event(String name, String json) throws IOException {
        emitter.send(SseEmitter.event().name(name).data(json, MediaType.APPLICATION_JSON));
    }

    @Override
    public void comment(String text) throws IOException {
        emitter.send(SseEmitter.event().comment(text));
    }

    @Override
    public void close() {
        emitter.complete();
    }
}
