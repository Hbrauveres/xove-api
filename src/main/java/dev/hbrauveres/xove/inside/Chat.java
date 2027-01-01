package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.User;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.stereotype.Service;

/**
 * What people in a room write to each other (workspace ADR-0137). A message is passed on to whoever has a
 * seat there at that moment, and is gone: it's in no database, no log and not in Kafka, which keeps what it
 * carries for a while.
 */
@Service
class Chat {

    /** A message that was sent: its own code, and when. */
    record Receipt(String message, Instant at) {
    }

    private final InsideService inside;
    private final LiveRooms live;
    private final EventPublisher publisher;
    private final SentLately sent;
    /** One thread: everyone gets the messages in one order, and a slow connection holds no request. */
    private final ExecutorService telling = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("xove-chat").daemon().factory());

    Chat(InsideService inside, LiveRooms live, EventPublisher publisher, Clock clock, Codes codes) {
        this.inside = inside;
        this.live = live;
        this.publisher = publisher;
        this.sent = new SentLately(clock, codes);
    }

    /**
     * @param mark their app's own word for this message, or null: the same one again is the same message
     * @throws NameRules.RuleBroken when the text can't be sent
     * @throws TimedOutException    when they're timed out there
     * @throws TooFastException     when they sent too many just now
     */
    Receipt say(User me, String code, String typed, String mark) {
        String room = inside.seatedIn(me, code);
        inside.mustNotBeTimedOut(me, room);
        String text = NameRules.message(typed);
        SentLately.Turn turn = sent.take(me.getCode(), room, mark);
        if (!turn.again()) {
            String picture = ImageAddress.of(me.getCode(), "picture", me.getPictureVersion());
            telling.execute(() -> seatedNow(room).forEach(person -> publisher.passOn(new XoveEvent.MessageSent(
                    person, room, turn.message(), me.getCode(), me.getName(), picture, text, turn.at(),
                    person.equals(me.getCode()) ? mark : null))));
        }
        return new Receipt(turn.message(), turn.at());
    }

    private Set<String> seatedNow(String room) {
        return live.find(room).map(now -> now.seats().arrivals().keySet()).orElse(Set.of());
    }

    @PreDestroy
    void stop() {
        telling.shutdown();
    }
}
