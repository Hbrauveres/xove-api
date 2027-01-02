package dev.hbrauveres.xove.counting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** What people did, as who may see it reads it, and what's earned by what the database has (workspace #476). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class StatisticsTest {

    static final Instant NOW = Instant.parse("2027-01-02T20:00:00Z");
    static final String SAID = "2027-01-02T20:00:00Z";

    @TestConfiguration(proxyBeanMethods = false)
    static class TimeInTheTestsHands {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }

    @Autowired MutableClock clock;
    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired AccessService access;
    @Autowired UserService users;
    @Autowired EntityManager saved;
    @Autowired JdbcTemplate db;
    @MockitoSpyBean EventPublisher events;

    User ana;
    User bia;
    String sofa;

    @BeforeEach
    void setUp() throws Exception {
        clock.set(NOW);
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
    }

    @Test
    void onlyIAndWhoSharesARoomWithMeNowSeeThem() throws Exception {
        User admin = users.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
        User outside = people.member("Outside");

        of(ana, ana).andExpect(status().isOk());
        of(outside, outside).andExpect(status().isOk());
        of(bia, ana).andExpect(status().isOk());
        of(ana, bia).andExpect(status().isOk());
        for (User other : List.of(outside, admin)) {
            of(other, ana).andExpect(status().isNoContent()).andExpect(content().string(""));
        }
        of(people.stranger("Stranger"), ana).andExpect(status().isForbidden());
        calls.api(ana, "GET", "/api/people/ZZZZZZZZ/statistics", null).andExpect(status().isNotFound());

        calls.post(bia, "/" + sofa + "/leave", null).andExpect(status().isNoContent());
        of(bia, ana).andExpect(status().isNoContent()).andExpect(content().string(""));
        of(ana, bia).andExpect(status().isNoContent());
        access.removeMember(bia.getCode(), admin);
        of(ana, bia).andExpect(status().isNotFound());
    }

    @Test
    void theNumbersAreTotalsAndTimeIsInWholeSeconds() throws Exception {
        count("STREAMED", 461_000_999);
        count("WATCHED", 771_300_000);
        count("STREAMS", 96);
        count("MESSAGES", 3400);
        count("LONGEST_LIVE", 7_200_500);
        db.update("insert into person_achievements values (?, 'HUNDRED_HOURS', ?::timestamptz)", ana.getId(), SAID);

        String read = text(of(bia, ana).andExpect(jsonPath("$.streamedSeconds").value(461_000))
                .andExpect(jsonPath("$.watchedSeconds").value(771_300)).andExpect(jsonPath("$.streams").value(96))
                .andExpect(jsonPath("$.messages").value(3400)));

        assertThat(JsonPath.<Map<String, Object>>read(read, "$")).containsOnlyKeys("streamedSeconds", "watchedSeconds",
                "streams", "messages", "achievements");
        assertThat(one(read, "HUNDRED_HOURS")).containsExactlyInAnyOrderEntriesOf(
                Map.of("what", "HUNDRED_HOURS", "goal", 360_000, "have", 461_000, "earnedAt", SAID));
        assertThat(one(read, "MARATHON")).containsExactlyInAnyOrderEntriesOf(
                Map.of("what", "MARATHON", "goal", 21_600, "have", 7_200));
    }

    /** As after going back to an earlier version. */
    @Test
    void whatANewerVersionCountedIsLeftOut() throws Exception {
        count("MESSAGES", 3);
        count("SOMETHING_NEW", 5);
        db.update("insert into person_achievements values (?, 'SOMETHING_NEW', now())", ana.getId());

        of(ana, ana).andExpect(status().isOk()).andExpect(jsonPath("$.messages").value(3))
                .andExpect(jsonPath("$.achievements.length()").value(24));
    }

    @Test
    void allOfThemAreThereInThePagesOrderWithTheirGoals() throws Exception {
        List<Map<String, Object>> all = JsonPath.read(text(of(bia, bia)), "$.achievements");

        assertThat(all.stream().map(each -> each.get("what") + " " + each.get("goal"))).containsExactly("FIRST_STREAM 1",
                "HUNDRED_HOURS 360000", "NIGHT_OWL 5", "FULL_HOUSE 1", "ROOM_BUILDER 1", "CHATTERBOX 1000", "FOUNDER 1",
                "MULTI_VIEWER 3600", "FRONT_ROW 900000", "FACE_TO_FACE 1", "MARATHON 21600", "DOUBLE_FEATURE 1",
                "MOVIE_NIGHT 10800", "BIG_SCREEN 36000", "SIDE_BY_SIDE 1", "EARLY_BIRD 10", "HOST 10", "REGULAR 30",
                "TRUSTED 1", "NEIGHBOUR 5", "GOOD_ANSWER 100", "CROWD_PLEASER 10", "ON_THE_AIR 36000", "WELL_WISHER 10");
        assertThat(all).filteredOn(each -> !List.of("FOUNDER", "NEIGHBOUR").contains(each.get("what")))
                .allSatisfy(each -> assertThat(each).containsEntry("have", 0).doesNotContainKey("earnedAt"));
    }

    @Test
    void makingARoomIsEarnedOnceAndStaysWhenItsDeleted() throws Exception {
        clock.advance(Duration.ofDays(1));
        calls.room(ana, "Outra");
        calls.delete(ana, "/" + sofa).andExpect(status().isNoContent());

        assertThat(mine(ana, "ROOM_BUILDER")).containsEntry("have", 1).containsEntry("earnedAt", SAID);
        assertThat(mine(bia, "ROOM_BUILDER")).doesNotContainKey("earnedAt");
    }

    @Test
    void theFifthRoomEarnsItAndLeavingOneDoesntTakeItAway() throws Exception {
        for (int i = 0; i < 3; i++) {
            people.put(calls.room(ana, "Sala " + i), bia, Role.MEMBER, 0);
        }
        assertThat(mine(bia, "NEIGHBOUR")).containsEntry("have", 4).doesNotContainKey("earnedAt");

        use(bia, calls.invite(ana, calls.room(ana, "Quinta"), "HOUR"));
        calls.post(bia, "/" + sofa + "/leave", null).andExpect(status().isNoContent());

        assertThat(mine(bia, "NEIGHBOUR")).containsEntry("have", 4).containsEntry("earnedAt", SAID);
    }

    @Test
    void theTenthPersonWithAnInviteOfMineEarnsItAndTheSameOneAgainDoesnt() throws Exception {
        User first = people.member("First");
        use(first, calls.invite(ana, sofa, "HOUR"));
        calls.post(first, "/" + sofa + "/leave", null).andExpect(status().isNoContent());
        use(first, calls.invite(ana, sofa, "HOUR"));
        for (int i = 2; i < 10; i++) {
            use(people.member("P" + i), calls.invite(ana, sofa, "HOUR"));
        }
        assertThat(mine(ana, "HOST")).containsEntry("have", 9).doesNotContainKey("earnedAt");

        use(people.member("Tenth"), calls.invite(ana, sofa, "HOUR"));

        assertThat(mine(ana, "HOST")).containsEntry("have", 10).containsEntry("earnedAt", SAID);
        calls.delete(ana, "/" + sofa).andExpect(status().isNoContent());
        saved.flush();
        assertThat(mine(ana, "HOST")).as("its invites went with the room").containsEntry("have", 0).containsEntry("earnedAt", SAID);
    }

    @Test
    void theTenthProfileICommentedOnEarnsItNotMyOwnNorOneTwice() throws Exception {
        comment(bia, bia);
        comment(bia, ana);
        for (int i = 1; i < 9; i++) {
            comment(bia, people.member("P" + i));
        }
        comment(bia, ana);
        assertThat(mine(bia, "WELL_WISHER")).containsEntry("have", 9).doesNotContainKey("earnedAt");

        comment(bia, people.member("Tenth"));

        assertThat(mine(bia, "WELL_WISHER")).containsEntry("have", 10).containsEntry("earnedAt", SAID);
    }

    @Test
    void madeAModeratorByTheOwnerIsEarnedAndHandingMyRoomOverIsnt() throws Exception {
        String path = "/" + sofa + "/members/" + bia.getCode();
        calls.put(ana, path, "{\"role\":\"MODERATOR\"}").andExpect(status().isOk());
        calls.put(ana, path, "{\"role\":\"MEMBER\"}").andExpect(status().isOk());
        calls.post(ana, "/" + sofa + "/owner", "{\"code\":\"" + bia.getCode() + "\"}").andExpect(status().isOk());

        assertThat(mine(bia, "TRUSTED")).containsEntry("have", 1).containsEntry("earnedAt", SAID);
        assertThat(mine(ana, "TRUSTED")).containsEntry("have", 0).doesNotContainKey("earnedAt");
    }

    /** What they wrote and who they invited is still there, and isn't counted again. */
    @Test
    void whoWasTakenOutAndComesBackStartsFromZero() throws Exception {
        use(people.member("P"), calls.invite(ana, sofa, "HOUR"));
        calls.post(ana, "/" + sofa + "/owner", "{\"code\":\"" + bia.getCode() + "\"}").andExpect(status().isOk());
        comment(ana, bia);
        assertThat(mine(ana, "HOST")).containsEntry("have", 1);
        assertThat(mine(ana, "WELL_WISHER")).containsEntry("have", 1);

        access.removeMember(ana.getCode(), users.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null));
        saved.flush();
        db.update("insert into access_requests (id, user_id, status, decided_at) values (gen_random_uuid(), ?, 'APPROVED', ?::timestamptz)",
                ana.getId(), NOW.plusSeconds(60).toString());
        db.update("update users set status = 'MEMBER' where id = ?", ana.getId());
        saved.clear();

        List<Map<String, Object>> all = JsonPath.read(text(of(ana, ana)), "$.achievements");
        assertThat(all).filteredOn(each -> !"FOUNDER".equals(each.get("what")))
                .allSatisfy(each -> assertThat(each).containsEntry("have", 0).doesNotContainKey("earnedAt"));
    }

    @ParameterizedTest
    @CsvSource({"2020-01-15T23:59:00Z, true", "2020-02-15T23:59:00Z, true", "2020-02-16T00:00:00Z, false"})
    void aFounderWasHereWithinAMonthFromTheFirstAccount(String made, boolean founder) throws Exception {
        db.update("update users set created_at = '2020-01-15T12:00:00Z' where id = ?", bia.getId());
        db.update("update users set created_at = ?::timestamptz where id = ?", made, ana.getId());
        saved.clear();

        ResultActions profile = calls.api(people.member("Outside"), "GET", "/api/people/" + ana.getCode(), null);
        if (founder) {
            profile.andExpect(jsonPath("$.founder").value(true));
            assertThat(mine(ana, "FOUNDER")).containsEntry("have", 1).containsEntry("earnedAt", made);
        } else {
            profile.andExpect(jsonPath("$.founder").doesNotExist());
            assertThat(mine(ana, "FOUNDER")).containsEntry("have", 0).doesNotContainKey("earnedAt");
        }
    }

    private ResultActions of(User me, User person) throws Exception {
        return calls.api(me, "GET", "/api/people/" + person.getCode() + "/statistics", null);
    }

    private Map<String, Object> mine(User me, String what) throws Exception {
        return one(text(of(me, me).andExpect(status().isOk())), what);
    }

    private static Map<String, Object> one(String read, String what) {
        return JsonPath.<List<Map<String, Object>>>read(read, "$.achievements[?(@.what=='" + what + "')]").getFirst();
    }

    private void use(User person, String invite) throws Exception {
        calls.api(person, "POST", "/api/invites/" + invite + "/use", null).andExpect(status().isOk());
    }

    private void comment(User author, User on) throws Exception {
        calls.api(author, "POST", "/api/people/" + on.getCode() + "/comments", "{\"text\":\"oi\"}")
                .andExpect(status().is2xxSuccessful());
    }

    private void count(String what, long amount) {
        db.update("insert into person_counts (user_id, what, amount) values (?, ?, ?)", ana.getId(), what, amount);
    }

    private static String text(ResultActions answer) throws Exception {
        return answer.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }
}
