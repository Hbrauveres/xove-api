package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.Audience;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Who was live and who joined, as each member of a room sees it (workspace #455). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
class EarlierTest {

    static final Instant NOW = Instant.parse("2027-01-01T20:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }

    @Autowired MutableClock clock;
    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired Earlier earlier;
    @Autowired AccessService access;
    @Autowired UserService userService;
    @Autowired JdbcTemplate db;
    @MockitoSpyBean EventPublisher events;

    /** In the room since it was made, 20 days ago. */
    User ana;
    /** For 19 days. */
    User bia;
    String sofa;

    @BeforeEach
    void setUp() throws Exception {
        clock.set(NOW.minus(Duration.ofDays(20)));
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, -24 * 60);
        clock.set(NOW);
    }

    @Test
    void whoWasLiveAndWhoJoinedComeTogetherTheNewestFirst() throws Exception {
        live(bia, 300, 240);
        User caio = people.in(sofa, "Caio", Role.MEMBER, 120);
        live(ana, 60, 30);

        read(bia)
                .andExpect(jsonPath("$.entries[0].what").value("live"))
                .andExpect(jsonPath("$.entries[0].room").value(sofa))
                .andExpect(jsonPath("$.entries[0].code").value(ana.getCode()))
                .andExpect(jsonPath("$.entries[0].name").value("Ana"))
                .andExpect(jsonPath("$.entries[0].from").value("2027-01-01T19:00:00Z"))
                .andExpect(jsonPath("$.entries[0].at").value("2027-01-01T19:30:00Z"))
                .andExpect(jsonPath("$.entries[1].what").value("joined"))
                .andExpect(jsonPath("$.entries[1].code").value(caio.getCode()))
                .andExpect(jsonPath("$.entries[1].from").isEmpty())
                .andExpect(jsonPath("$.entries[1].at").value("2027-01-01T18:00:00Z"))
                .andExpect(jsonPath("$.entries[2].code").value(bia.getCode()))
                .andExpect(jsonPath("$.entries.length()").value(3))
                .andExpect(jsonPath("$.next").isEmpty());
    }

    @Test
    void onlyOfMyRooms() throws Exception {
        live(ana, 60, 30);
        User outside = people.member("Outside");
        String games = calls.room(outside, "Games");
        earlier.write(games, outside.getCode(), NOW, NOW);

        assertThat(told(outside)).containsExactly("live " + outside.getCode());
        assertThat(told(bia)).containsExactly("live " + ana.getCode());
    }

    @Test
    void onlyPeopleOnXoveRead() throws Exception {
        calls.api(people.stranger("Stranger"), "GET", "/api/earlier", null).andExpect(status().isForbidden());
        calls.api(ana, "GET", "/api/earlier?before=anything", null).andExpect(status().isBadRequest());
    }

    @Test
    void noIdIsSaid() throws Exception {
        live(ana, 60, 30);

        assertThat(read(bia).andReturn().getResponse().getContentAsString())
                .doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-").doesNotContain("@example.com");
    }

    @Test
    void whoJoinedSeesNothingFromBefore() throws Exception {
        live(bia, 300, 240);
        User caio = people.in(sofa, "Caio", Role.MEMBER, 120);
        live(bia, 150, 90);

        assertThat(told(caio)).containsExactly("live " + bia.getCode(), "joined " + caio.getCode());
        read(caio).andExpect(jsonPath("$.entries[0].from").value("2027-01-01T18:00:00Z"));
        read(ana).andExpect(jsonPath("$.entries[0].from").value("2027-01-01T17:30:00Z"));
    }

    @Test
    void whoeverMadeTheRoomDidntJoinIt() throws Exception {
        User duda = people.member("Duda");
        calls.room(duda, "Nova");

        assertThat(told(duda)).isEmpty();
    }

    @Test
    void someoneLetInByAnInviteJoined() throws Exception {
        User caio = people.member("Caio");
        calls.api(caio, "POST", "/api/invites/" + calls.invite(ana, sofa, "DAY") + "/use", null).andExpect(status().isOk());

        assertThat(told(ana)).containsExactly("joined " + caio.getCode());
    }

    @Test
    void liveAgainWithinTenMinutesIsTheSameTime() throws Exception {
        live(ana, 60, 50);
        live(ana, 41, 30);
        live(ana, 20, 10);

        read(bia).andExpect(jsonPath("$.entries.length()").value(2))
                .andExpect(jsonPath("$.entries[0].from").value("2027-01-01T19:40:00Z"))
                .andExpect(jsonPath("$.entries[1].from").value("2027-01-01T19:00:00Z"))
                .andExpect(jsonPath("$.entries[1].at").value("2027-01-01T19:30:00Z"));
    }

    @Test
    void anotherPersonsTimeIsNeverTheSame() throws Exception {
        live(ana, 60, 50);
        live(bia, 49, 40);

        assertThat(told(ana)).containsExactly("live " + bia.getCode(), "live " + ana.getCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"leaves", "is removed", "is banned", "is no longer on Xovê"})
    void whoGoesTakesTheirsAlong(String how) throws Exception {
        User caio = people.in(sofa, "Caio", Role.MEMBER, 120);
        live(caio, 60, 30);
        live(bia, 60, 30);

        switch (how) {
            case "leaves" -> calls.post(caio, "/" + sofa + "/leave", null).andExpect(status().isNoContent());
            case "is removed" -> calls.delete(ana, "/" + sofa + "/members/" + caio.getCode()).andExpect(status().isOk());
            case "is banned" -> calls.put(ana, "/" + sofa + "/bans/" + caio.getCode(), "{}").andExpect(status().isNoContent());
            default -> access.removeMember(caio.getCode(),
                    userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null));
        }
        // What was being written as they went.
        live(caio, 29, 28);

        assertThat(told(ana)).containsExactly("live " + bia.getCode());
        assertThat(kept("user_id = (select id from users where code = ?)", caio.getCode())).isZero();
    }

    @Test
    void whoComesBackStartsAgain() throws Exception {
        User caio = people.in(sofa, "Caio", Role.MEMBER, 120);
        live(caio, 60, 30);
        calls.post(caio, "/" + sofa + "/leave", null).andExpect(status().isNoContent());
        people.put(sofa, caio, Role.MEMBER, 10);
        // Of before they came back, and told late.
        live(caio, 29, 5);

        assertThat(told(ana)).containsExactly("joined " + caio.getCode());
        assertThat(told(caio)).containsExactly("joined " + caio.getCode());
    }

    @Test
    void aDeletedRoomLeavesNothing() throws Exception {
        live(bia, 60, 30);
        int before = kept("user_id = (select id from users where code = ?)", bia.getCode());

        calls.delete(ana, "/" + sofa).andExpect(status().isNoContent());
        live(bia, 20, 10);

        assertThat(before).isOne();
        assertThat(told(ana)).isEmpty();
        assertThat(kept("user_id = (select id from users where code = ?)", bia.getCode())).isZero();
    }

    @Test
    void afterTwoWeeksNobodySeesItAndThenItGoes() throws Exception {
        int days = 14 * 24 * 60;
        live(ana, days + 60, days);
        live(bia, days + 60, days - 1);

        assertThat(told(ana)).containsExactly("live " + bia.getCode());

        earlier.clean();
        assertThat(kept("room_id = (select id from rooms where code = ?)", sofa)).isOne();
    }

    @Test
    void ofEachRoomOnlyTheNewestTwoHundredAreKept() throws Exception {
        User duda = people.member("Duda");
        String games = calls.room(duda, "Games");
        db.update("""
                insert into room_lives select m.room_id, m.user_id, at, at from room_members m join rooms r on r.id = m.room_id,
                    generate_series(1, 200) n, lateral (select ?::timestamptz + n * interval '1 minute') t (at) where r.code = ?
                """, NOW.minus(Duration.ofDays(1)).toString(), games);
        live(ana, 60, 30);

        earlier.write(games, duda.getCode(), NOW, NOW);

        assertThat(kept("room_id = (select id from rooms where code = ?)", games)).isEqualTo(200);
        assertThat(db.queryForObject("select min(started_at) = ?::timestamptz from room_lives where room_id = "
                + "(select id from rooms where code = ?)", Boolean.class,
                NOW.minus(Duration.ofDays(1)).plus(Duration.ofMinutes(2)).toString(), games)).isTrue();
        assertThat(kept("room_id = (select id from rooms where code = ?)", sofa)).isOne();
    }

    @Test
    void pagesGoOnWhereTheLastOneEndedWithoutRepeating() throws Exception {
        List<String> all = new ArrayList<>();
        // All at the same moment: only the order of the rest tells them apart.
        for (int i = 0; i < Earlier.PAGE * 2 + 1; i++) {
            all.add("joined " + people.in(sofa, "P" + i, Role.MEMBER, 5).getCode());
        }

        List<String> read = new ArrayList<>();
        String next = null;
        List<Integer> sizes = new ArrayList<>();
        do {
            String page = calls.api(ana, "GET", "/api/earlier" + (next == null ? "" : "?before=" + next), null)
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            sizes.add(entries(page).size());
            read.addAll(entries(page));
            next = JsonPath.read(page, "$.next");
            // Something new meanwhile moves nothing.
            live(bia, 3, 2);
        } while (next != null);

        assertThat(sizes).containsExactly(30, 30, 1);
        assertThat(new HashSet<>(read)).hasSize(read.size()).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    void itsMembersAreToldOnlyWhenSomethingWasKept() {
        clearInvocations(events);
        live(ana, 60, 30);

        var told = new XoveEvent.EarlierChanged(sofa);
        verify(events).publish(eq(told));
        assertThat(told.audience()).isEqualTo(Audience.room(sofa));

        clearInvocations(events);
        live(people.member("Outside"), 60, 30);
        verify(events, never()).publish(eq(told));
    }

    @Test
    void itIsThereOnceTheyStopAndNotBefore() throws Exception {
        share(bia);
        assertThat(told(ana)).isEmpty();

        clock.advance(Duration.ofSeconds(20));
        calls.post(bia, "/" + sofa + "/streams/screen/stop", null).andExpect(status().isOk());

        await().atMost(Duration.ofSeconds(10)).until(() -> !told(ana).isEmpty());
        read(ana).andExpect(jsonPath("$.entries[0].code").value(bia.getCode()))
                .andExpect(jsonPath("$.entries[0].from").value("2027-01-01T20:00:00Z"))
                .andExpect(jsonPath("$.entries[0].at").value("2027-01-01T20:00:20Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"is disconnected", "is timed out"})
    void whoeverIsStoppedByAModeratorWasLiveAllTheSame(String how) throws Exception {
        share(bia);
        clearInvocations(events);

        if (how.equals("is disconnected")) {
            calls.post(ana, "/" + sofa + "/members/" + bia.getCode() + "/disconnect", null).andExpect(status().isNoContent());
        } else {
            calls.put(ana, "/" + sofa + "/members/" + bia.getCode() + "/time-out",
                    "{\"until\":\"" + NOW.plus(Duration.ofHours(1)) + "\"}").andExpect(status().isNoContent());
        }

        verify(events, timeout(10_000)).publish(eq(new XoveEvent.EarlierChanged(sofa)));
        assertThat(told(ana)).containsExactly("live " + bia.getCode());
        assertThat(told(bia)).containsExactly("live " + bia.getCode());
    }

    /** Its members hear of it by members.changed, which also says to read this again. */
    @Test
    void whoIsBannedWhileLiveLeavesNothing() throws Exception {
        share(bia);
        clearInvocations(events);

        calls.put(ana, "/" + sofa + "/bans/" + bia.getCode(), "{}").andExpect(status().isNoContent());
        // Written after Bia's, if hers were: one at a time.
        earlier.in(sofa, ana.getCode(), ago(5));

        verify(events, timeout(10_000)).publish(eq(new XoveEvent.EarlierChanged(sofa)));
        verify(events).publish(argThat(event -> event instanceof XoveEvent.RoomChanged room && room.room().equals(sofa)
                && room.members() && room.people().contains(ana.getCode())));
        assertThat(told(ana)).containsExactly("live " + ana.getCode());
    }

    private void share(User person) throws Exception {
        calls.post(person, "/" + sofa + "/enter", null).andExpect(status().isOk());
        calls.post(person, "/" + sofa + "/streams", "{\"kind\":\"screen\",\"participantSid\":\"PA\",\"trackSid\":\"TR\"}")
                .andExpect(status().isOk());
    }

    private static Instant ago(int minutes) {
        return NOW.minus(Duration.ofMinutes(minutes));
    }

    /** Live in the sofa, from so many minutes ago until so many. */
    private void live(User person, int from, int until) {
        earlier.write(sofa, person.getCode(), ago(from), ago(until));
    }

    private org.springframework.test.web.servlet.ResultActions read(User me) throws Exception {
        return calls.api(me, "GET", "/api/earlier", null).andExpect(status().isOk());
    }

    /** What, and who: of the first page. */
    private List<String> told(User me) throws Exception {
        return entries(read(me).andReturn().getResponse().getContentAsString());
    }

    private static List<String> entries(String page) {
        List<String> what = JsonPath.read(page, "$.entries[*].what");
        List<String> who = JsonPath.read(page, "$.entries[*].code");
        return java.util.stream.IntStream.range(0, what.size()).mapToObj(i -> what.get(i) + " " + who.get(i)).toList();
    }

    private int kept(String where, String code) {
        return db.queryForObject("select count(*) from room_lives where " + where, Integer.class, code);
    }
}
