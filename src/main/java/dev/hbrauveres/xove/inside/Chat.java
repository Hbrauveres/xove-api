package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.config.MinuteLimit;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.events.XoveEvent.MessageSent.Answered;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.User;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * What people in a room write to each other (workspace ADR-0137). A message is passed on to whoever has a
 * seat there at that moment; only how the last ones start is remembered a while ({@link Remembered}). It's in
 * no database, no log and not in Kafka, which keeps what it carries for a while.
 *
 * <p>Each change is made, and put in line to be told, with the room's seats held: so it's told in the order it
 * was made, and never made by someone who lost their seat, nor after the room emptied.
 */
@Service
class Chat {

    /** A message that was sent: its own code, and when. */
    record Receipt(String message, Instant at) {
    }

    static final int REACTIONS = 20;
    static final Duration REACTIONS_WITHIN = Duration.ofSeconds(10);

    private final InsideService inside;
    private final LiveRooms live;
    private final EventPublisher publisher;
    private final SentLately sent;
    private final Clock clock;
    private final Remembered remembered;
    private final MinuteLimit reacting;
    /** One thread: everyone gets the messages in one order, and a slow connection holds no request. */
    private final ExecutorService telling = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("xove-chat").daemon().factory());

    Chat(InsideService inside, LiveRooms live, EventPublisher publisher, Clock clock, Codes codes,
         @Qualifier("eventsScheduler") TaskScheduler scheduler) {
        this.inside = inside;
        this.live = live;
        this.publisher = publisher;
        this.sent = new SentLately(clock, codes);
        this.clock = clock;
        this.remembered = new Remembered(clock);
        this.reacting = new MinuteLimit(REACTIONS, REACTIONS_WITHIN, clock);
        live.whenEmpty(remembered::forget);
        // A chat nobody writes in any more forgets its messages too.
        scheduler.scheduleWithFixedDelay(remembered::forgetOld, Duration.ofMinutes(1));
    }

    /**
     * @param mark    their app's own word for this message, or null: the same one again is the same message
     * @param answers the code of the message it answers, or null
     * @throws NameRules.RuleBroken when the text can't be sent, or that message can't be answered
     * @throws TooFastException     when they sent too many just now
     */
    Receipt say(User me, String code, String typed, String mark, String answers) {
        String room = inside.seatedIn(me, code);
        String text = NameRules.message(typed);
        return whileSeated(me, room, () -> {
            // First: what it answers may have been deleted since it was sent.
            SentLately.Turn turn = sent.again(me.getCode(), room, mark).orElse(null);
            if (turn == null) {
                Answered answered = answers == null ? null : remembered.quote(room, answers)
                        .orElseThrow(() -> new NameRules.RuleBroken("That message can't be answered any more."));
                turn = sent.take(me.getCode(), room, mark);
                remembered.add(room, turn.message(), turn.at(), me.getCode(), me.getName(), text);
                tell(room, sentBy(me, room, turn, text, mark, answered));
            }
            return new Receipt(turn.message(), turn.at());
        });
    }

    private static Function<String, XoveEvent> sentBy(User me, String room, SentLately.Turn turn, String text,
                                                      String mark, Answered answered) {
        String picture = ImageAddress.of(me.getCode(), "picture", me.getPictureVersion());
        return person -> new XoveEvent.MessageSent(person, room, turn.message(), me.getCode(), me.getName(), picture,
                text, turn.at(), person.equals(me.getCode()) ? mark : null, answered);
    }

    /**
     * My reaction to a message, added or taken away. Already so is fine, and nobody is told.
     *
     * @throws NameRules.RuleBroken when it isn't one emoji, or the message has too many kinds
     * @throws TooFastException     when they reacted too many times just now
     */
    void react(User me, String code, String message, String typed, boolean on) {
        String room = inside.seatedIn(me, code);
        String emoji = Emoji.one(typed).orElseThrow(() -> new NameRules.RuleBroken("A reaction is one emoji."));
        whileSeated(me, room, () -> {
            reacting.next(me.getCode()).ifPresent(next -> {
                throw new TooFastException("reactions", next, Duration.between(clock.instant(), next));
            });
            var now = remembered.react(room, message, emoji, on, me.getCode(), me.getName());
            reacting.take(me.getCode());
            now.ifPresent(reactions -> tell(room, person ->
                    new XoveEvent.MessageReacted(person, room, Codes.read(message).orElseThrow(), reactions)));
            return true;
        });
    }

    /** A message of mine, or of someone I may act on, is gone. Already gone is fine, and nobody is told. */
    void delete(User me, String code, String message) {
        String room = inside.seatedIn(me, code);
        String author = remembered.authorOf(room, message).orElseThrow(NoMessageException::new);
        if (!author.equals(me.getCode()) && !inside.mayActOn(me, room, author)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role in this room doesn't allow it.");
        }
        whileSeated(me, room, () -> {
            if (remembered.delete(room, message)) {
                tell(room, person -> new XoveEvent.MessageDeleted(person, room, Codes.read(message).orElseThrow()));
            }
            return true;
        });
    }

    private <T> T whileSeated(User me, String room, Supplier<T> work) {
        return live.find(room).flatMap(now -> now.seats().whileSeated(me.getCode(), work))
                .orElseThrow(InsideService::noSeat);
    }

    /** In line after what was told before, to whoever has a seat by then. */
    private void tell(String room, Function<String, XoveEvent> event) {
        telling.execute(() -> seatedNow(room).forEach(person -> publisher.passOn(event.apply(person))));
    }

    private Set<String> seatedNow(String room) {
        return live.find(room).map(now -> now.seats().arrivals().keySet()).orElse(Set.of());
    }

    @PreDestroy
    void stop() {
        telling.shutdown();
    }
}
