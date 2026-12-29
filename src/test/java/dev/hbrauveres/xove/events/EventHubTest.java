package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.hbrauveres.xove.auth.MeResponse;
import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.stream.StreamsView;
import dev.hbrauveres.xove.user.UserStatus;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import tools.jackson.databind.json.JsonMapper;

/** The hub's rules, on tabs that write into lists (workspace spec 0282). */
class EventHubTest {

    static final String ANA = "ANA00000";
    static final String BIA = "BIA00000";
    static final String CAU = "CAU00000";

    final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    final Map<String, Snapshot> people = new HashMap<>();
    final List<String> presence = new ArrayList<>();
    final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    EventHub hub;

    /** What a tab was sent, in order: "name data" per event, "#" per comment, "closed" at the end. */
    static final class Written implements TabOutput {
        final List<String> lines = new ArrayList<>();
        boolean failing;

        @Override
        public void event(String name, String data) throws java.io.IOException {
            if (failing) {
                throw new java.io.IOException("the browser is gone");
            }
            lines.add(name + " " + data);
        }

        @Override
        public void comment(String text) {
            lines.add("#");
        }

        @Override
        public void close() {
            lines.add("closed");
        }

        List<String> names() {
            return lines.stream().map(l -> l.split(" ", 2)[0]).toList();
        }
    }

    @BeforeEach
    void setUp() {
        scheduler.initialize();
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("presence", new RoomPresence() {
            @Override
            public void connected(String code) {
                presence.add("+" + code);
            }

            @Override
            public void disconnected(String code) {
                presence.add("-" + code);
            }
        });
        hub = new EventHub(code -> Optional.ofNullable(people.get(code)), json, scheduler,
                beans.getBeanProvider(RoomPresence.class));
        hub.start();
        people.put(ANA, member(ANA, SeatStatus.in(), false));
        people.put(BIA, member(BIA, SeatStatus.waiting(1), false));
        people.put(CAU, member(CAU, null, true));
    }

    @AfterEach
    void tearDown() {
        hub.stop();
        scheduler.shutdown();
    }

    static Snapshot member(String code, SeatStatus seat, boolean admin) {
        StreamsView room = new StreamsView(List.of(), 6, 6, seat != null && "in".equals(seat.status()),
                new StreamsView.Seats(20, 1, 0), List.of(), List.of());
        return new Snapshot(new MeResponse(code + "@example.com", code, code, null, UserStatus.MEMBER, admin, null, null, null, false, false, false),
                seat, room, admin ? new Snapshot.Admin(List.of(), List.of()) : null, List.of());
    }

    static Snapshot pending(String code) {
        return new Snapshot(new MeResponse(code + "@example.com", code, code, null, UserStatus.PENDING, false, null, null, null, false, false, false),
                null, null, null, null);
    }

    Written open(String code) {
        Written out = new Written();
        hub.open(code, out);
        return out;
    }

    static Delivered event(String type, Audience audience, String data) {
        return new Delivered(type, audience, data);
    }

    @Test
    void aTabGetsItsSnapshotFirst() {
        Written ana = open(ANA);

        assertThat(ana.names()).containsExactly("snapshot");
        assertThat(ana.lines.getFirst()).contains("\"code\":\"" + ANA + "\"");
    }

    @Test
    void eventsGoToWhoMayHearThem() {
        Written ana = open(ANA);
        Written bia = open(BIA);
        Written cau = open(CAU);

        hub.deliver(event("stream.ended", Audience.members(), "{}"));
        hub.deliver(event("person.left", Audience.seated(), "{}"));
        hub.deliver(event("access.requested", Audience.admins(), "{}"));
        hub.deliver(event("profile.changed", Audience.membersNotAdmins(), "{}"));

        assertThat(ana.names()).containsExactly("snapshot", "stream.ended", "person.left", "profile.changed");
        assertThat(bia.names()).containsExactly("snapshot", "stream.ended", "profile.changed");
        assertThat(cau.names()).containsExactly("snapshot", "stream.ended", "access.requested");
    }

    @Test
    void someoneWaitingForAccessHearsOnlyTheirOwn() {
        people.put(BIA, pending(BIA));
        Written bia = open(BIA);

        hub.deliver(event("stream.ended", Audience.members(), "{}"));
        hub.deliver(event("seat.updated", Audience.person(ANA), "{\"status\":\"in\"}"));

        assertThat(bia.names()).containsExactly("snapshot");
    }

    @Test
    void beingLetInBringsAFreshSnapshot() {
        people.put(BIA, pending(BIA));
        Written bia = open(BIA);
        people.put(BIA, member(BIA, null, false));

        hub.deliver(event("access.updated", Audience.person(BIA), "{\"status\":\"MEMBER\"}"));
        hub.deliver(event("stream.ended", Audience.members(), "{}"));

        assertThat(bia.names()).containsExactly("snapshot", "snapshot", "stream.ended");
        assertThat(bia.lines.get(1)).contains("\"status\":\"MEMBER\"");
    }

    @Test
    void gettingASeatBringsAFreshSnapshotAndWhosHere() {
        Written bia = open(BIA);
        people.put(BIA, member(BIA, SeatStatus.in(), false));

        hub.deliver(event("seat.updated", Audience.person(BIA), "{\"status\":\"in\"}"));
        hub.deliver(event("person.left", Audience.seated(), "{}"));

        assertThat(bia.names()).containsExactly("snapshot", "snapshot", "person.left");
    }

    @Test
    void aPlaceThatMovesIsJustAnEvent() {
        Written bia = open(BIA);

        hub.deliver(event("seat.updated", Audience.person(BIA), "{\"status\":\"offered\",\"seconds\":60}"));

        assertThat(bia.names()).containsExactly("snapshot", "seat.updated");
    }

    @Test
    void eventsWhileTheSnapshotIsBuiltWaitForIt() {
        Written ana = new Written();
        // The snapshot is built while an event arrives on another thread: it's written after the snapshot.
        hub = new EventHub(code -> {
            hub.deliver(event("stream.ended", Audience.members(), "{\"during\":true}"));
            return Optional.of(people.get(code));
        }, json, scheduler, new StaticListableBeanFactory().getBeanProvider(RoomPresence.class));
        hub.open(ANA, ana);

        assertThat(ana.lines).containsExactly(ana.lines.getFirst(), "stream.ended {\"during\":true}");
        assertThat(ana.names().getFirst()).isEqualTo("snapshot");
    }

    @Test
    void atMostFiveTabsAPerson() {
        for (int i = 0; i < EventHub.MAX_TABS; i++) {
            open(ANA);
        }

        assertThatThrownBy(() -> open(ANA)).isInstanceOf(TooManyTabsException.class);
        open(BIA);
    }

    @Test
    void hereIsTheFirstTabOpenUntilTheLastCloses() {
        Written first = new Written();
        Tab one = hub.open(ANA, first);
        Tab two = hub.open(ANA, new Written());

        hub.closed(one);
        assertThat(presence).containsExactly("+" + ANA);
        hub.closed(two);
        assertThat(presence).containsExactly("+" + ANA, "-" + ANA);
    }

    @Test
    void aTabWhoseBrowserIsGoneIsClosed() {
        Written ana = open(ANA);
        ana.failing = true;

        hub.deliver(event("stream.ended", Audience.members(), "{}"));

        assertThat(hub.open()).isZero();
        assertThat(presence).containsExactly("+" + ANA, "-" + ANA);
    }

    @Test
    void aRemovedMembersTabsClose() {
        Written bia = open(BIA);
        Written cau = open(CAU);

        hub.deliver(event("member.removed", Audience.admins(), "{\"code\":\"" + BIA + "\"}"));

        assertThat(bia.lines.getLast()).isEqualTo("closed");
        assertThat(cau.names()).containsExactly("snapshot", "member.removed");
    }

    @Test
    void aLostEventSendsEveryTabAFreshSnapshot() {
        Written ana = open(ANA);
        Written bia = open(BIA);

        hub.resync();

        assertThat(ana.names()).containsExactly("snapshot", "snapshot");
        assertThat(bia.names()).containsExactly("snapshot", "snapshot");
    }

    @Test
    void stoppingClosesEveryStreamWithoutLeavingTheRoom() {
        Written ana = open(ANA);

        hub.stop();

        assertThat(ana.lines.getLast()).isEqualTo("closed");
        assertThat(presence).containsExactly("+" + ANA);
    }

    @Test
    void theHeartbeatIsAComment() {
        Written ana = open(ANA);

        hub.beat();

        assertThat(ana.lines).last().isEqualTo("#");
    }

    @Test
    void someoneWhoIsGoneGetsTheirTabClosed() {
        people.remove(ANA);
        Written ana = open(ANA);

        assertThat(ana.lines).containsExactly("closed");
    }
}
