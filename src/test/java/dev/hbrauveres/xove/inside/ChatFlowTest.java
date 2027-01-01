package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.events.EventHub;
import dev.hbrauveres.xove.events.Program;
import dev.hbrauveres.xove.events.TabOutput;
import dev.hbrauveres.xove.rooms.Role;
import dev.hbrauveres.xove.rooms.RoomCalls;
import dev.hbrauveres.xove.rooms.RoomPeople;
import dev.hbrauveres.xove.user.User;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Who hears what's written in a room, on their open streams. Messages are told one after the other, so once
 * someone heard the last one, everyone who would hear those before it has.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
class ChatFlowTest {

    static final Duration SOON = Duration.ofSeconds(10);
    static final String MARK = "mark-0001";

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired EventHub hub;
    @Autowired WebApplicationContext context;

    User ana;
    User bia;
    String sofa;

    /** The messages a stream was sent. */
    static final class Heard implements TabOutput {
        final List<String> messages = new CopyOnWriteArrayList<>();

        @Override
        public void event(String name, String data) {
            if (name.equals("message.sent")) {
                messages.add(data);
            }
        }

        @Override
        public void comment(String text) {
        }

        @Override
        public void close() {
        }

        List<String> texts() {
            return messages.stream().map(m -> JsonPath.<String>read(m, "$.text")).toList();
        }

        void waitFor(String text) {
            await().atMost(SOON).until(() -> texts().contains(text));
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        ana = people.member("Ana");
        sofa = calls.room(ana, "Sofá");
        bia = people.in(sofa, "Bia", Role.MEMBER, 0);
        enter(ana, sofa);
        enter(bia, sofa);
    }

    @AfterEach
    void closeEveryStream() {
        hub.stop();
        hub.start();
    }

    @Test
    void everyoneInTheRoomHearsItAndOnlyTheSenderGetsTheirMarkBack() throws Exception {
        Heard anas = open(ana, Program.APP);
        Heard bias = open(bia, Program.APP);

        String answer = say(ana, "oi\\ngente", MARK);
        bias.waitFor("oi\ngente");
        anas.waitFor("oi\ngente");

        String heard = bias.messages.getFirst();
        assertThat(JsonPath.<String>read(heard, "$.room")).isEqualTo(sofa);
        assertThat(JsonPath.<String>read(heard, "$.code")).isEqualTo(ana.getCode());
        assertThat(JsonPath.<String>read(heard, "$.name")).isEqualTo("Ana");
        assertThat(JsonPath.<String>read(heard, "$.message")).isEqualTo(JsonPath.read(answer, "$.message"));
        assertThat(JsonPath.<String>read(heard, "$.at")).isEqualTo(JsonPath.read(answer, "$.at"));
        assertThat(heard).doesNotContain(MARK);
        assertThat(JsonPath.<String>read(anas.messages.getFirst(), "$.mark")).isEqualTo(MARK);
    }

    @Test
    void nobodyOutsideTheRoomHearsIt() throws Exception {
        User outside = people.in(sofa, "Caio", Role.MODERATOR, 0);
        User elsewhere = people.member("Dora");
        enter(elsewhere, calls.room(elsewhere, "Games"));
        List<Heard> others = List.of(open(outside, Program.APP), open(elsewhere, Program.APP),
                open(people.member("Edu"), Program.APP), open(people.stranger("Zeca"), Program.APP), open(bia, Program.WEB));
        Heard anas = open(ana, Program.APP);

        say(ana, "secret", null);
        say(ana, "last", null);
        anas.waitFor("last");

        assertThat(others).allSatisfy(heard -> assertThat(heard.messages).isEmpty());
    }

    @Test
    void whoWentOutHearsAndWritesNothingMore() throws Exception {
        Heard anas = open(ana, Program.APP);
        Heard bias = open(bia, Program.APP);
        calls.post(bia, "/" + sofa + "/exit", null).andExpect(status().isNoContent());

        say(ana, "after", null);
        say(ana, "last", null);
        anas.waitFor("last");

        assertThat(bias.messages).isEmpty();
        calls.post(bia, "/" + sofa + "/messages", "{\"text\":\"oi\"}").andExpect(status().isConflict());
    }

    @Test
    void whoWasTakenOutOfTheRoomHearsAndWritesNothingMore() throws Exception {
        Heard anas = open(ana, Program.APP);
        Heard bias = open(bia, Program.APP);
        calls.delete(ana, "/" + sofa + "/members/" + bia.getCode()).andExpect(status().isOk());

        say(ana, "after", null);
        say(ana, "last", null);
        anas.waitFor("last");

        assertThat(bias.messages).isEmpty();
        calls.post(bia, "/" + sofa + "/messages", "{\"text\":\"oi\"}").andExpect(status().isNotFound());
    }

    @Test
    void theSameRequestTwiceIsToldOnce() throws Exception {
        Heard bias = open(bia, Program.APP);

        String first = say(ana, "once", MARK);
        String again = say(ana, "once", MARK);
        say(ana, "last", null);
        bias.waitFor("last");

        assertThat(again).isEqualTo(first);
        assertThat(bias.texts()).containsExactly("once", "last");
    }

    @Test
    void signedOutNothingIsSent() throws Exception {
        MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
                .perform(post("/api/rooms/" + sofa + "/messages").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"oi\"}"))
                .andExpect(status().isUnauthorized());
    }

    private void enter(User who, String room) throws Exception {
        calls.post(who, "/" + room + "/enter", null).andExpect(status().isOk());
    }

    /** Its answer. */
    private String say(User who, String text, String mark) throws Exception {
        String body = "{\"text\":\"" + text + "\"" + (mark == null ? "" : ",\"mark\":\"" + mark + "\"") + "}";
        return calls.post(who, "/" + sofa + "/messages", body).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private Heard open(User person, Program program) {
        Heard heard = new Heard();
        hub.open(person.getCode(), program, heard);
        return heard;
    }
}
