package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.auth.MeResponse;
import dev.hbrauveres.xove.inside.InsideView;
import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomView;
import dev.hbrauveres.xove.rooms.Voice;
import dev.hbrauveres.xove.stream.StreamsView;
import dev.hbrauveres.xove.user.UserStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What the desktop app's stream hears of the rooms people create, and what the web's does (workspace spec 0448). */
class TabTest {

    static final String ANA = "ANA00001";
    static final String BIA = "BIA00002";
    static final String SOFA = "S0FA0001";
    static final String GAMES = "GAMES002";
    static final String THEIRS = "THE1RS03";

    final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    final List<String> heard = new ArrayList<>();

    @Test
    void theAppHearsTheInsideOfTheRoomItIsInAndOnlyTheOutsideOfItsOthers() {
        Tab tab = app(in(SOFA));

        tell(tab, new XoveEvent.InRoom(SOFA, new XoveEvent.PersonLeft(BIA)));
        tell(tab, new XoveEvent.InRoom(GAMES, new XoveEvent.PersonLeft(BIA)));
        tell(tab, new XoveEvent.RoomNow(SOFA, 1, false, 1, List.of(), List.of()));
        tell(tab, new XoveEvent.RoomNow(GAMES, 2, true, 1, List.of(), List.of()));
        tell(tab, new XoveEvent.RoomNow(THEIRS, 3, true, 1, List.of(), List.of()));

        assertThat(heard).containsExactly("person.left " + SOFA, "room.now " + SOFA, "room.now " + GAMES);
    }

    @Test
    void waitingForASeatIsBeingOutside() {
        Tab tab = app(new InsideView(SOFA, SeatStatus.waiting(1), null));

        tell(tab, new XoveEvent.InRoom(SOFA, new XoveEvent.StreamEnded(BIA, "screen")));

        assertThat(heard).isEmpty();
    }

    @Test
    void theAppHearsNothingOfTodaysRoomAndTheWebNothingOfTheRooms() {
        List<XoveEvent> today = List.of(new XoveEvent.StreamEnded(BIA, "screen"), new XoveEvent.SeatsUpdated(20, 1, 0),
                new XoveEvent.PersonLeft(BIA), new XoveEvent.WatchCleared(BIA), XoveEvent.SeatUpdated.of(ANA, SeatStatus.waiting(2), null));
        List<XoveEvent> rooms = List.of(new XoveEvent.InRoom(SOFA, new XoveEvent.PersonLeft(BIA)),
                new XoveEvent.InRoom(SOFA, XoveEvent.SeatUpdated.of(ANA, SeatStatus.in(), null)), new XoveEvent.RoomNow(SOFA, 1, false, 1, List.of(), List.of()),
                new XoveEvent.RoomGone(ANA, SOFA, null, null), new XoveEvent.MembersChanged(ANA, SOFA));

        Tab app = app(in(SOFA));
        today.forEach(event -> tell(app, event));
        assertThat(heard).isEmpty();

        Tab web = tab(Program.WEB);
        web.snapshot(new Snapshot(me(), SeatStatus.in(), view(), null));
        heard.clear();
        rooms.forEach(event -> tell(web, event));
        assertThat(heard).isEmpty();
    }

    @Test
    void bothHearNamesAndTheirOwnAccess() {
        XoveEvent named = new XoveEvent.PersonChanged(BIA, "Bia", null);
        Tab app = app(null);
        tell(app, named);
        assertThat(heard).containsExactly("person.changed");
        assertThat(tell(app, new XoveEvent.AccessUpdated(ANA, UserStatus.NONE))).as("a fresh snapshot").isTrue();
    }

    @Test
    void aSeatGivenOrLostAsksForAFreshSnapshotAndAPlaceDoesNot() {
        Tab tab = app(null);
        assertThat(tell(tab, seat(SOFA, SeatStatus.waiting(1)))).isFalse();
        assertThat(tell(tab, seat(SOFA, SeatStatus.in()))).isTrue();

        tab.snapshot(snapshot(in(SOFA)));
        assertThat(tell(tab, seat(SOFA, SeatStatus.in()))).as("already in it").isFalse();
        assertThat(tell(tab, seat(GAMES, null))).as("out of another").isFalse();
        assertThat(tell(tab, seat(SOFA, null))).isTrue();
    }

    @Test
    void whoIsPutOutHearsItBeforeTheSnapshotThatOnlySaysTheyAreOut() {
        Tab tab = app(in(SOFA));

        boolean fresh = tell(tab, new XoveEvent.InRoom(SOFA,
                XoveEvent.SeatUpdated.of(ANA, null, new LastMove(7, "the-app-0", true, false))));

        assertThat(fresh).isTrue();
        assertThat(heard).containsExactly("seat.updated " + SOFA);
    }

    @Test
    void aRoomIComeIntoIsHeardFromThenOnAndOneIAmOutOfNoMore() {
        Tab tab = app(in(SOFA));

        tell(tab, new XoveEvent.RoomUpdated(ANA, room(THEIRS)));
        tell(tab, new XoveEvent.RoomNow(THEIRS, 1, false, 1, List.of(), List.of()));
        tell(tab, new XoveEvent.RoomGone(ANA, SOFA, null, null));
        tell(tab, new XoveEvent.RoomNow(SOFA, 0, false, 1, List.of(), List.of()));
        tell(tab, new XoveEvent.InRoom(SOFA, new XoveEvent.PersonLeft(BIA)));

        assertThat(heard).containsExactly("room.updated", "room.now " + THEIRS, "room.gone " + SOFA);
    }

    @Test
    void theAppsSnapshotHoldsOnlyWhatItSays() {
        var fields = json.readTree(json.writeValueAsString(snapshot(in(SOFA))));

        assertThat(fields.propertyNames()).containsExactlyInAnyOrder("me", "admin", "rooms", "bans", "inside", "moved", "by", "started");
        assertThat(fields.get("inside").propertyNames()).containsExactlyInAnyOrder("room", "seat", "view");
    }

    /** Ana's app, a member of two rooms, and in this one. */
    private Tab app(InsideView inside) {
        Tab tab = tab(Program.APP);
        tab.snapshot(snapshot(inside));
        heard.clear();
        return tab;
    }

    private Tab tab(Program program) {
        return new Tab(ANA, program, new TabOutput() {
            @Override
            public void event(String name, String data) {
                var fields = json.readTree(data);
                var room = Set.of("room.now", "room.gone").contains(name) ? fields.path("code") : fields.path("room");
                heard.add((name + " " + (room.isString() ? room.asString() : "")).strip());
            }

            @Override
            public void comment(String text) {
            }

            @Override
            public void close() {
            }
        }, json, () -> { });
    }

    /** True when it asks for a fresh snapshot. */
    private boolean tell(Tab tab, XoveEvent event) {
        return tab.offer(new Delivered(event.type(), event.audience(), json.writeValueAsString(event)));
    }

    private static XoveEvent seat(String room, SeatStatus status) {
        return new XoveEvent.InRoom(room, XoveEvent.SeatUpdated.of(ANA, status, null));
    }

    private static InsideView in(String room) {
        return new InsideView(room, SeatStatus.in(), view());
    }

    private static AppSnapshot snapshot(InsideView inside) {
        return new AppSnapshot(me(), null, Stream.of(SOFA, GAMES).map(TabTest::room).collect(Collectors.toList()), List.of(), inside, 0, null, 0);
    }

    private static RoomView room(String code) {
        return new RoomView(code, "Sala", null, Role.MEMBER, false, false, Voice.EVERYONE, 0, 0, false, null, List.of(), List.of(), null, null, null);
    }

    private static StreamsView view() {
        return new StreamsView(List.of(), 6, 6, true, new StreamsView.Seats(20, 1, 0), List.of(), List.of());
    }

    private static MeResponse me() {
        return new MeResponse("ana@example.com", ANA, ANA, null, UserStatus.MEMBER, false, null, null, null, false, false, false);
    }
}
