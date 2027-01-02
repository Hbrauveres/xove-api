package dev.hbrauveres.xove.events;

/** Someone's desktop app with its event stream open, whose events nobody reads. */
public final class OpenApp {

    private static final class Deaf implements TabOutput {
        @Override
        public void event(String name, String data) {
        }

        @Override
        public void comment(String text) {
        }

        @Override
        public void close() {
        }
    }

    private final EventHub hub;
    private final Tab tab;

    public OpenApp(EventHub hub, String person) {
        this.hub = hub;
        this.tab = hub.open(person, Program.APP, new Deaf());
    }

    public void close() {
        hub.closed(tab);
    }
}
