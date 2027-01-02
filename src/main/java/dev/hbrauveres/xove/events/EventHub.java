package dev.hbrauveres.xove.events;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every open tab's stream on this copy (workspace spec 0282). A tab is registered, then sent its
 * snapshot; from then on it hears every event its person may hear, in order. A person may have up to
 * {@link #MAX_TABS} tabs open. Being here is having one open ({@link RoomPresence}). A comment every
 * {@link #HEARTBEAT} keeps an idle stream open through the proxies; when the API stops, every stream is
 * closed first, so the browsers reconnect to the copy that takes over.
 */
@Component
public class EventHub implements EventSink, SmartLifecycle {

    public static final int MAX_TABS = 5;
    /** Under Cloudflare's 100 s for a quiet connection, with room to spare. */
    static final Duration HEARTBEAT = Duration.ofSeconds(25);
    /** A tab whose events keep changing what it may see gets a fresh snapshot at most this often in a row. */
    private static final int MAX_SNAPSHOTS_IN_A_ROW = 3;

    private static final String ROOM_CHANGED = XoveEvent.nameOf(XoveEvent.RoomChanged.class);

    private static final String TIME_OUT_CHANGED = XoveEvent.nameOf(XoveEvent.TimeOutChanged.class);
    private static final Logger log = LoggerFactory.getLogger(EventHub.class);

    private final Snapshots snapshots;
    private final JsonMapper json;
    private final TaskScheduler scheduler;
    private final ObjectProvider<RoomPresence> presence;
    private final List<Tab> tabs = new CopyOnWriteArrayList<>();

    private volatile boolean running;
    private volatile ScheduledFuture<?> heartbeat;

    public EventHub(Snapshots snapshots, JsonMapper json, @Qualifier("eventsScheduler") TaskScheduler scheduler,
                    ObjectProvider<RoomPresence> presence) {
        this.snapshots = snapshots;
        this.json = json;
        this.scheduler = scheduler;
        this.presence = presence;
    }

    /**
     * Opens a web page's tab for this person and sends its snapshot.
     *
     * @throws TooManyTabsException with {@link #MAX_TABS} already open
     */
    public Tab open(String code, TabOutput out) {
        return open(code, Program.WEB, out);
    }

    /** The same, for a page or for the desktop app: together, at most {@link #MAX_TABS} per person. */
    public Tab open(String code, Program program, TabOutput out) {
        return open(code, program, null, out);
    }

    /**
     * The same, for one run of a program: the stream this run had open before is replaced, as its
     * connection is dead even when nobody noticed yet (the computer slept, the network changed). In one
     * step, so that the old one is never counted beside the new one, and the person never stops being here.
     *
     * @param run the run's random word, or null to replace nothing
     */
    public Tab open(String code, Program program, String run, TabOutput out) {
        Tab tab;
        Tab replaced;
        boolean first;
        synchronized (this) {
            first = tabs.stream().noneMatch(t -> t.code.equals(code) && t.program == program);
            replaced = run == null ? null : tabs.stream()
                    .filter(t -> t.code.equals(code) && t.program == program && run.equals(t.run))
                    .findFirst().orElse(null);
            if (replaced != null) {
                tabs.remove(replaced);
            }
            long open = tabs.stream().filter(t -> t.code.equals(code)).count();
            if (open >= MAX_TABS) {
                throw new TooManyTabsException();
            }
            Tab[] self = new Tab[1];
            tab = new Tab(code, program, run, out, json, () -> closed(self[0]));
            self[0] = tab;
            tabs.add(tab);
        }
        if (replaced != null) {
            // On its own thread: a write stuck on the dead connection holds it, and the new one can't wait for that.
            Thread.ofPlatform().daemon().name("xove-replaced-stream").start(replaced::close);
        }
        if (first) {
            presenceOf(program).forEach(p -> p.connected(code));
        }
        snapshot(tab);
        return tab;
    }

    /** The tab's answer ended: the browser closed it, the network dropped it, or it broke. */
    public void closed(Tab tab) {
        boolean last;
        synchronized (this) {
            if (!tabs.remove(tab)) {
                return;
            }
            last = tabs.stream().noneMatch(t -> t.code.equals(tab.code) && t.program == tab.program);
        }
        if (last && running) {
            presenceOf(tab.program).forEach(p -> p.disconnected(tab.code));
        }
    }

    @Override
    public void deliver(Delivered event) {
        if ("member.removed".equals(event.type())) {
            JsonNode code = json.readTree(event.data()).get("code");
            if (code != null) {
                tabsOf(code.asString()).forEach(Tab::close);
            }
        }
        if (ROOM_CHANGED.equals(event.type())) {
            roomChanged(json.readValue(event.data(), XoveEvent.RoomChanged.class));
            return;
        }
        if (TIME_OUT_CHANGED.equals(event.type())) {
            timeOutChanged(json.readValue(event.data(), XoveEvent.TimeOutChanged.class));
            return;
        }
        for (Tab tab : tabs) {
            if (tab.offer(event)) {
                snapshot(tab);
            }
        }
    }

    /** Each of these people's tabs hears the room as it is now, to them; or that it's gone. */
    private void roomChanged(XoveEvent.RoomChanged change) {
        for (String person : change.people()) {
            List<Tab> theirs = appsOf(person);
            if (theirs.isEmpty()) {
                continue;
            }
            var room = snapshots.room(person, change.room());
            tell(theirs, room.isPresent()
                    ? new XoveEvent.RoomUpdated(person, room.get(), change.byAdmin())
                    : new XoveEvent.RoomGone(person, change.room(),
                            snapshots.ban(person, change.room()).orElse(null), change.byAdmin()));
            if (change.members() && room.isPresent()) {
                tell(theirs, new XoveEvent.MembersChanged(person, change.room()));
            }
        }
    }

    /** This person's apps hear the time-out as it is now, or that there's none; nothing, out of the room. */
    private void timeOutChanged(XoveEvent.TimeOutChanged change) {
        List<Tab> theirs = appsOf(change.person());
        if (theirs.isEmpty()) {
            return;
        }
        snapshots.room(change.person(), change.room()).ifPresent(room -> {
            tell(theirs, new XoveEvent.RoomUpdated(change.person(), room));
            tell(theirs, XoveEvent.TimeOutUpdated.of(change.person(), room));
        });
    }

    private List<Tab> appsOf(String person) {
        return tabsOf(person).stream().filter(t -> t.program == Program.APP).toList();
    }

    private void tell(List<Tab> tabs, XoveEvent event) {
        Delivered delivered = new Delivered(event.type(), event.audience(), json.writeValueAsString(event));
        tabs.forEach(tab -> tab.offer(delivered));
    }

    private Stream<RoomPresence> presenceOf(Program program) {
        return presence.stream().filter(p -> p.program() == program);
    }

    @Override
    public void resync() {
        tabs.forEach(this::snapshot);
    }

    /** A comment on every open stream, so no proxy takes a quiet one for a dead one. */
    void beat() {
        tabs.forEach(t -> t.comment(""));
    }

    /** How many tabs this copy holds open. */
    public int open() {
        return tabs.size();
    }

    private List<Tab> tabsOf(String code) {
        return tabs.stream().filter(t -> t.code.equals(code)).toList();
    }

    private void snapshot(Tab tab) {
        for (int i = 0; i < MAX_SNAPSHOTS_IN_A_ROW; i++) {
            Optional<? extends TabSnapshot> snapshot =
                    tab.program == Program.APP ? snapshots.app(tab.code) : snapshots.of(tab.code);
            if (snapshot.isEmpty()) {
                tab.close();
                return;
            }
            if (!tab.snapshot(snapshot.get())) {
                return;
            }
        }
        log.warn("tab of {} still changing after {} snapshots in a row", tab.code, MAX_SNAPSHOTS_IN_A_ROW);
    }

    @Override
    public void start() {
        running = true;
        heartbeat = scheduler.scheduleAtFixedRate(this::beat, java.time.Instant.now().plus(HEARTBEAT), HEARTBEAT);
    }

    /** Before the web server stops: every stream ends, and each browser reconnects to the next copy. */
    @Override
    public void stop() {
        running = false;
        if (heartbeat != null) {
            heartbeat.cancel(false);
        }
        tabs.forEach(Tab::close);
        tabs.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Stops first: open streams would otherwise hold the web server's graceful shutdown. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
