package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.hbrauveres.xove.MutableClock;
import dev.hbrauveres.xove.config.XoveProperties;
import dev.hbrauveres.xove.counting.Counting;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.livekit.VideoRooms;
import dev.hbrauveres.xove.rooms.Restrictions;
import dev.hbrauveres.xove.rooms.RoomVoices;
import dev.hbrauveres.xove.rooms.Sanctions;
import dev.hbrauveres.xove.rooms.TimeOut;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.PeopleDirectory;
import dev.hbrauveres.xove.user.User;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.server.ResponseStatusException;

/** Answers, reactions and deleting, in the order they're told and with the time in the test's hands. */
class ChatTest {

    static final String SOFA = "S0FA0001";

    final MutableClock clock = new MutableClock(Instant.parse("2027-01-02T20:00:00Z"));
    final User ana = new User("ana@example.com", "Ana", null, "ANA00001");
    final User bia = new User("bia@example.com", "Bia", null, "B1A00002");
    final User caio = new User("caio@example.com", "Caio", null, "CA100003");
    final InsideService inside = mock(InsideService.class);
    /** What Ana's apps are told. */
    final List<XoveEvent> told = new CopyOnWriteArrayList<>();
    LiveRooms rooms;
    Chat chat;

    @BeforeEach
    void setUp() {
        XoveProperties settings = new XoveProperties(null, new XoveProperties.Room(3, null, null, null), null);
        rooms = new LiveRooms(settings, clock, new PeopleDirectory(), mock(EventPublisher.class),
                mock(TaskScheduler.class), mock(VideoRooms.class), null, mock(RoomVoices.class),
                mock(Sanctions.class), mock(Restrictions.class));
        // Asked of the database first; that they still have their seat is the chat's own to check.
        when(inside.seatedIn(any(), anyString())).thenReturn(SOFA);
        EventPublisher publisher = mock(EventPublisher.class);
        doAnswer(call -> {
            XoveEvent event = call.getArgument(0);
            return event.audience().code().equals(ana.getCode()) && told.add(event);
        }).when(publisher).passOn(any());
        chat = new Chat(inside, rooms, publisher, clock, new Codes(), mock(TaskScheduler.class), new Counting(clock));
        for (User person : List.of(ana, bia, caio)) {
            rooms.connected(person.getCode());
            // In its video already, so a seat is kept however long the test's time runs.
            rooms.enter(SOFA, person.getCode(), "PA_" + person.getCode(), null);
        }
    }

    @AfterEach
    void stop() {
        chat.stop();
    }

    @Test
    void whatItAnswersMustBeKnownAndARefusedOneDoesNotCount() {
        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> chat.say(ana, SOFA, "oi", null, "N0MSG001")).isInstanceOf(NameRules.RuleBroken.class)
                    .hasMessage("That message can't be answered any more.");
        }

        String message = say(ana);
        chat.delete(ana, SOFA, message);
        assertThatThrownBy(() -> chat.say(ana, SOFA, "oi", null, message)).isInstanceOf(NameRules.RuleBroken.class);
    }

    @Test
    void anAnswerSentAgainIsTheSameOneThoughWhatItAnswersIsGone() {
        String message = say(bia);
        var first = chat.say(ana, SOFA, "me too", "mark-0001", message);
        chat.delete(bia, SOFA, message);

        assertThat(chat.say(ana, SOFA, "me too", "mark-0001", message)).isEqualTo(first);

        assertThat(toldUntilNow()).extracting(XoveEvent::type)
                .containsExactly("message.sent", "message.sent", "message.deleted");
    }

    @Test
    void twentyReactionsIn10SecondsAndNobodyIsToldWhatWasAlreadySo() {
        String message = say(ana);
        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> chat.react(bia, SOFA, message, "oi", true)).isInstanceOf(NameRules.RuleBroken.class)
                    .hasMessage("A reaction is one emoji.");
            assertThatThrownBy(() -> chat.react(bia, SOFA, "N0MSG001", "👍", true)).isInstanceOf(NoMessageException.class);
        }
        chat.react(bia, SOFA, message, "👍", true);
        clock.advance(Duration.ofSeconds(4));
        for (int i = 0; i < 19; i++) {
            chat.react(bia, SOFA, message, "👍", true);
        }

        var tooFast = catchThrowableOfType(TooFastException.class, () -> chat.react(bia, SOFA, message, "👍", false));
        assertThat(tooFast).hasMessage("Too many reactions. Try again in a moment.");
        assertThat(tooFast.retryAt()).isEqualTo(Instant.parse("2027-01-02T20:00:10Z"));
        assertThat(tooFast.seconds()).isEqualTo(6);
        chat.react(caio, SOFA, message, "👍", true);
        clock.advance(Duration.ofSeconds(6));
        chat.react(bia, SOFA, message, "👍", false);

        assertThat(toldUntilNow()).extracting(XoveEvent::type).containsExactly("message.sent", "message.reacted",
                "message.reacted", "message.reacted");
    }

    /** {@code told} is what Ana hears. */
    @Test
    void theOthersHearWhoIsWritingEachTimeAndNeverThemselves() {
        chat.typing(ana, SOFA, true);
        chat.typing(bia, SOFA, true);
        chat.typing(bia, SOFA, true);
        chat.typing(bia, SOFA, false);
        say(bia);

        XoveEvent writing = new XoveEvent.PersonTyping(ana.getCode(), SOFA, bia.getCode(), "Bia", true);
        List<XoveEvent> events = toldUntilNow();
        assertThat(events.subList(0, 3)).containsExactly(writing, writing,
                new XoveEvent.PersonTyping(ana.getCode(), SOFA, bia.getCode(), "Bia", false));
        assertThat(events.subList(3, events.size())).as("a message needs nothing more")
                .extracting(XoveEvent::type).containsExactly("message.sent");
    }

    @Test
    void writingHasALimitOfItsOwn() {
        chat.typing(bia, SOFA, true);
        clock.advance(Duration.ofSeconds(3));
        for (int i = 0; i < 9; i++) {
            chat.typing(bia, SOFA, true);
        }

        var tooFast = catchThrowableOfType(TooFastException.class, () -> chat.typing(bia, SOFA, false));
        assertThat(tooFast.retryAt()).isEqualTo(Instant.parse("2027-01-02T20:00:10Z"));
        chat.typing(caio, SOFA, true);
        String message = "";
        for (int i = 0; i < 5; i++) {
            message = say(bia);
        }
        for (int i = 0; i < 20; i++) {
            chat.react(bia, SOFA, message, "👍", i % 2 == 0);
        }
        clock.advance(Duration.ofSeconds(7));
        chat.typing(bia, SOFA, true);
    }

    @Test
    void someoneElsesIsDeletedOnlyByWhoMayActOnThem() {
        String message = say(ana);
        assertThatThrownBy(() -> chat.delete(bia, SOFA, message)).isInstanceOfSatisfying(ResponseStatusException.class,
                no -> assertThat(no.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        when(inside.mayActOn(caio, SOFA, ana.getCode())).thenReturn(true);
        chat.delete(caio, SOFA, message);
        chat.delete(caio, SOFA, message);
        assertThatThrownBy(() -> chat.delete(bia, SOFA, message)).as("nor once it's gone")
                .isInstanceOf(ResponseStatusException.class);

        assertThat(toldUntilNow()).extracting(XoveEvent::type).containsExactly("message.sent", "message.deleted");
    }

    @Test
    void whoIsTimedOutWritesReactsAndTypesNothingAndMayStillDeleteTheirs() {
        String message = say(bia);
        doThrow(new TimedOutException(new TimeOut(clock.instant().plusSeconds(60), null)))
                .when(inside).mustNotBeTimedOut(bia, SOFA);

        assertThatThrownBy(() -> say(bia)).isInstanceOf(TimedOutException.class);
        assertThatThrownBy(() -> chat.react(bia, SOFA, message, "👍", true)).isInstanceOf(TimedOutException.class);
        assertThatThrownBy(() -> chat.typing(bia, SOFA, true)).isInstanceOf(TimedOutException.class);
        chat.delete(bia, SOFA, message);

        assertThat(toldUntilNow()).extracting(XoveEvent::type).containsExactly("message.sent", "message.deleted");
    }

    /** As with a ban: they're out already, and so may be who banned them. */
    @Test
    void allThatSomeoneWroteIsDeletedAndNobodyElses() {
        String first = say(bia);
        String anas = say(ana);
        String second = say(bia);
        String gone = say(bia);
        chat.delete(bia, SOFA, gone);
        rooms.exit(SOFA, bia.getCode());
        toldUntilNow();
        told.clear();

        chat.deleteAllBy(SOFA, bia.getCode());
        chat.deleteAllBy(SOFA, bia.getCode());
        chat.deleteAllBy("N0R00M01", bia.getCode());

        assertThat(toldUntilNow()).containsExactly(new XoveEvent.MessageDeleted(ana.getCode(), SOFA, first),
                new XoveEvent.MessageDeleted(ana.getCode(), SOFA, second));
        chat.react(caio, SOFA, anas, "👍", true);
        assertThatThrownBy(() -> chat.react(caio, SOFA, first, "👍", true)).isInstanceOf(NoMessageException.class);
    }

    @Test
    void whoLostTheirSeatOnTheWayChangesNothing() {
        String message = say(ana);
        rooms.exit(SOFA, bia.getCode());

        assertNoSeat(() -> chat.say(bia, SOFA, "oi", null, null));
        assertNoSeat(() -> chat.typing(bia, SOFA, true));
        assertNoSeat(() -> chat.react(bia, SOFA, message, "👍", true));
        when(inside.mayActOn(any(), any(), any())).thenReturn(true);
        assertNoSeat(() -> chat.delete(bia, SOFA, message));

        assertThat(toldUntilNow()).extracting(XoveEvent::type).containsExactly("message.sent");
    }

    @Test
    void aRoomThatEmptiesForgetsItsMessagesThoughSomeoneComesRightBack() {
        String message = say(ana);
        rooms.exit(SOFA, bia.getCode());
        rooms.exit(SOFA, caio.getCode());
        chat.react(ana, SOFA, message, "👍", true);

        rooms.exit(SOFA, ana.getCode());
        rooms.enter(SOFA, ana.getCode(), null, null);

        assertThatThrownBy(() -> chat.react(ana, SOFA, message, "👍", false)).isInstanceOf(NoMessageException.class);
        assertThatThrownBy(() -> chat.delete(ana, SOFA, message)).isInstanceOf(NoMessageException.class);
    }

    @Test
    void nothingOfAMessageIsToldBeforeItNorAfterItsDeletion() throws Exception {
        List<String> messages = new ArrayList<>();
        try (var threads = Executors.newFixedThreadPool(3)) {
            for (int round = 0; round < 40; round++) {
                String message = say(ana);
                messages.add(message);
                var together = new CyclicBarrier(3);
                List<Future<?>> all = List.of(
                        threads.submit(() -> atOnce(together, () -> chat.react(bia, SOFA, message, "👍", true))),
                        threads.submit(() -> atOnce(together, () -> chat.say(caio, SOFA, "yes", null, message))),
                        threads.submit(() -> atOnce(together, () -> chat.delete(ana, SOFA, message))));
                for (Future<?> each : all) {
                    each.get();
                }
                clock.advance(Duration.ofSeconds(20));
            }
        }

        List<XoveEvent> events = toldUntilNow();
        for (String message : messages) {
            List<String> ofIt = events.stream().filter(e -> about(e).equals(message)).map(XoveEvent::type).toList();
            assertThat(ofIt).startsWith("message.sent").endsWith("message.deleted").doesNotHaveDuplicates();
        }
    }

    /** The message an event is about; for an answer, the one it answers. */
    private static String about(XoveEvent event) {
        return switch (event) {
            case XoveEvent.MessageSent sent -> sent.answers() == null ? sent.message() : "";
            case XoveEvent.MessageReacted reacted -> reacted.message();
            case XoveEvent.MessageDeleted deleted -> deleted.message();
            default -> throw new AssertionError(event.type());
        };
    }

    /** Refused when it came after the deletion: that's fine. */
    private static Void atOnce(CyclicBarrier together, Runnable what) throws Exception {
        together.await();
        try {
            what.run();
        } catch (NoMessageException | NameRules.RuleBroken late) {
            // what the other one did came first
        }
        return null;
    }

    private static void assertNoSeat(Runnable what) {
        assertThatThrownBy(what::run).isInstanceOfSatisfying(ResponseStatusException.class,
                no -> assertThat(no.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    private String say(User who) {
        return chat.say(who, SOFA, "oi", null, null).message();
    }

    /** All that was told before one more message, which closes the line. */
    private List<XoveEvent> toldUntilNow() {
        clock.advance(Duration.ofSeconds(20));
        String last = chat.say(ana, SOFA, "last", null, null).message();
        await().atMost(Duration.ofSeconds(10)).until(() -> told.stream()
                .anyMatch(e -> e instanceof XoveEvent.MessageSent m && m.message().equals(last)));
        return told.subList(0, told.size() - 1);
    }
}
