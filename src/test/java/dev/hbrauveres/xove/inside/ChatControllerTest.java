package dev.hbrauveres.xove.inside;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.counting.Counting;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.stream.InsideRoom;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.User;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** What sending a message answers, with the time in the test's hands. A room for one: Ana; Bia waits. */
class ChatControllerTest {

    static final Instant NOW = Instant.parse("2027-01-02T20:00:00Z");

    final MutableClock clock = new MutableClock(NOW);
    final User ana = new User("ana@example.com", "Ana", null, "ANA00001");
    final EventPublisher publisher = mock(EventPublisher.class);
    Chat chat;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        var seats = new RoomSeats(1, clock);
        seats.enter("ANA00001");
        seats.enter("B1A00002");
        InsideService inside = mock(InsideService.class);
        when(inside.seatedIn(ana, "S0FA0001")).thenReturn("S0FA0001");
        LiveRooms live = mock(LiveRooms.class);
        when(live.find("S0FA0001")).thenReturn(Optional.of(new InsideRoom(seats, null, null, () -> { })));
        CurrentUser currentUser = mock(CurrentUser.class);
        when(currentUser.member(any())).thenReturn(ana);
        chat = new Chat(inside, live, publisher, clock, new Codes(), mock(TaskScheduler.class), new Counting(clock));
        mvc = MockMvcBuilders.standaloneSetup(new ChatController(chat, currentUser))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }

    @AfterEach
    void stop() {
        chat.stop();
    }

    @Test
    void tooManyAtOnceAreRefusedSayingWhenAgain() throws Exception {
        for (int i = 0; i < 5; i++) {
            say("{\"text\":\"oi\"}").andExpect(status().isOk()).andExpect(jsonPath("$.message").isString());
        }

        say("{\"text\":\"oi\"}").andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "5"))
                .andExpect(jsonPath("$.retryAt").value("2027-01-02T20:00:05Z"))
                .andExpect(jsonPath("$.detail").value("Too many messages. Try again in a moment."));
    }

    @Test
    void whatCantBeSentSaysWhyAndDoesNotCount() throws Exception {
        for (int i = 0; i < 6; i++) {
            say("{\"text\":\"  \"}").andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.detail").value("A message needs some text."));
        }
        say("{\"text\":\"oi\",\"mark\":\"no spaces\"}").andExpect(status().isBadRequest());

        say("{\"text\":\"oi\"}").andExpect(status().isOk());
    }

    @Test
    void whoOnlyWaitsForASeatIsNotTold() throws Exception {
        say("{\"text\":\"first\"}");
        say("{\"text\":\"last\"}");

        verify(publisher, timeout(5000)).passOn(argThat(e -> e instanceof XoveEvent.MessageSent m
                && m.person().equals("ANA00001") && m.text().equals("last")));
        verify(publisher, never()).passOn(argThat(e -> e instanceof XoveEvent.MessageSent m
                && m.person().equals("B1A00002") && m.text().equals("first")));
    }

    @Test
    void aReactionThatCantBeSaysWhy() throws Exception {
        react("{\"emoji\":\"👍\"}").andExpect(status().isBadRequest());
        react("{\"emoji\":\"oi\",\"on\":true}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("A reaction is one emoji."));
        react("{\"emoji\":\"👍\",\"on\":true}").andExpect(status().isNotFound());
    }

    @Test
    void whoIsWritingSaysWhetherTheyAre() throws Exception {
        typing("{}").andExpect(status().isBadRequest());
        for (int i = 0; i < 10; i++) {
            typing("{\"on\":true}").andExpect(status().isNoContent());
        }
        typing("{\"on\":true}").andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "10"))
                .andExpect(jsonPath("$.retryAt").value("2027-01-02T20:00:10Z"));
    }

    private ResultActions typing(String body) throws Exception {
        return mvc.perform(put("/api/rooms/S0FA0001/typing").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions react(String body) throws Exception {
        return mvc.perform(put("/api/rooms/S0FA0001/messages/N0MSG001/reactions")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions say(String body) throws Exception {
        return mvc.perform(post("/api/rooms/S0FA0001/messages").contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
