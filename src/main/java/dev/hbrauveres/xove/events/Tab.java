package dev.hbrauveres.xove.events;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One open tab's stream. Until its snapshot is written, the events that arrive wait; after it, each
 * event it may hear is written as it comes. An event can reach it twice (published while its snapshot
 * was being built): every event describes a state, so that does no harm.
 */
final class Tab {

    final String code;
    private final TabOutput out;
    private final JsonMapper json;
    private final Runnable onBroken;

    private boolean ready;
    private boolean closed;
    private final List<Delivered> waiting = new ArrayList<>();
    private boolean member;
    private boolean seated;
    private boolean admin;

    Tab(String code, TabOutput out, JsonMapper json, Runnable onBroken) {
        this.code = code;
        this.out = out;
        this.json = json;
        this.onBroken = onBroken;
    }

    /**
     * Writes the snapshot and what waited for it.
     *
     * @return true when something that waited changes what this tab may see: it needs another snapshot
     */
    synchronized boolean snapshot(Snapshot snapshot) {
        if (closed) {
            return false;
        }
        member = snapshot.member();
        seated = snapshot.seated();
        admin = snapshot.forAdmin();
        write("snapshot", json.writeValueAsString(snapshot));
        boolean again = false;
        if (!ready) {
            ready = true;
            for (Delivered event : waiting) {
                again |= write(event);
            }
            waiting.clear();
        }
        return again;
    }

    /**
     * An event, as it comes.
     *
     * @return true when it changes what this tab may see: it needs a fresh snapshot instead
     */
    synchronized boolean offer(Delivered event) {
        if (closed) {
            return false;
        }
        if (!ready) {
            waiting.add(event);
            return false;
        }
        return write(event);
    }

    synchronized void comment(String text) {
        if (closed || !ready) {
            return;
        }
        try {
            out.comment(text);
        } catch (IOException | RuntimeException gone) {
            broken();
        }
    }

    synchronized void close() {
        closed = true;
        out.close();
    }

    synchronized boolean isClosed() {
        return closed;
    }

    /** Who may hear what: the same people who may read it through a request. */
    boolean hears(Audience audience) {
        return switch (audience.kind()) {
            case MEMBERS -> member;
            case MEMBERS_NOT_ADMINS -> member && !admin;
            case SEATED -> member && seated;
            case ADMINS -> admin;
            case PERSON -> code.equals(audience.code());
            case NOBODY -> false;
        };
    }

    private boolean write(Delivered event) {
        if (!hears(event.audience())) {
            return false;
        }
        if (changesWhatItSees(event)) {
            return true;
        }
        write(event.type(), event.data());
        return false;
    }

    /** Let in or out, or given or losing a seat: what this tab may hear changes with it. */
    private boolean changesWhatItSees(Delivered event) {
        if (event.audience().kind() != Audience.Kind.PERSON) {
            return false;
        }
        return switch (event.type()) {
            case "access.updated" -> true;
            case "seat.updated" -> {
                JsonNode status = json.readTree(event.data()).get("status");
                yield seated != (status != null && "in".equals(status.asString()));
            }
            default -> false;
        };
    }

    private void write(String name, String data) {
        try {
            out.event(name, data);
        } catch (IOException | RuntimeException gone) {
            broken();
        }
    }

    private void broken() {
        closed = true;
        onBroken.run();
    }
}
