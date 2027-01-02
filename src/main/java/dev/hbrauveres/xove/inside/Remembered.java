package dev.hbrauveres.xove.inside;

import dev.hbrauveres.xove.events.XoveEvent.MessageReacted.Reaction;
import dev.hbrauveres.xove.events.XoveEvent.MessageSent.Answered;
import dev.hbrauveres.xove.events.XoveEvent.MessageReacted.Who;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.NameRules;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What the chats know of their last messages, so that they can be answered, reacted to and deleted (workspace
 * ADR-0170): who wrote each, how it starts, and its reactions. In memory and nowhere else, of each room's last
 * {@link #MOST} messages, for {@link #KEPT}, and never after the room empties. Of a deleted one only whose it
 * was stays.
 *
 * <p>It calls nothing of the room's, so it can be asked with a room's seats held.
 */
final class Remembered {

    static final int MOST = 500;
    static final Duration KEPT = Duration.ofHours(12);
    /** In characters as people see them. */
    static final int START = 200;
    static final int KINDS = 20;

    private static final class Message {
        final String author;
        final Instant at;
        /** Null once it's deleted. */
        Answered quote;
        /** By emoji: the names of who reacted, by their codes. Both in the order they came. */
        final Map<String, Map<String, String>> reactions = new LinkedHashMap<>();

        Message(String author, Instant at, Answered quote) {
            this.author = author;
            this.at = at;
            this.quote = quote;
        }
    }

    private final Clock clock;
    /** By room, then by the message's code, the oldest first. */
    private final Map<String, LinkedHashMap<String, Message>> rooms = new HashMap<>();

    Remembered(Clock clock) {
        this.clock = clock;
    }

    synchronized void add(String room, String message, Instant at, String author, String name, String text) {
        forgetOld();
        var theirs = rooms.computeIfAbsent(room, r -> new LinkedHashMap<>());
        String start = NameRules.start(text, START).replace('\n', ' ');
        theirs.put(message, new Message(author, at, new Answered(message, author, name, start)));
        if (theirs.size() > MOST) {
            theirs.pollFirstEntry();
        }
    }

    /** What an answer to it repeats; empty when it's unknown or was deleted. */
    synchronized Optional<Answered> quote(String room, String typed) {
        return find(room, typed).map(message -> message.quote);
    }

    /** Whose it is, or was when it's deleted; empty when it's unknown. */
    synchronized Optional<String> authorOf(String room, String typed) {
        return find(room, typed).map(message -> message.author);
    }

    /**
     * This person's reaction, added or taken away.
     *
     * @return the message's reactions now; empty when it was already so
     * @throws NoMessageException   when it's unknown or was deleted
     * @throws NameRules.RuleBroken with {@link #KINDS} others on it
     */
    synchronized Optional<List<Reaction>> react(String room, String typed, String emoji, boolean on, String person,
                                                String name) {
        Message message = find(room, typed).filter(m -> m.quote != null).orElseThrow(NoMessageException::new);
        Map<String, String> people = message.reactions.get(emoji);
        if (on == (people != null && people.containsKey(person))) {
            return Optional.empty();
        }
        if (on) {
            if (people == null && message.reactions.size() >= KINDS) {
                throw new NameRules.RuleBroken("A message holds up to " + KINDS + " different reactions.");
            }
            message.reactions.computeIfAbsent(emoji, e -> new LinkedHashMap<>()).put(person, name);
        } else {
            people.remove(person);
            if (people.isEmpty()) {
                message.reactions.remove(emoji);
            }
        }
        return Optional.of(message.reactions.entrySet().stream().map(kind -> new Reaction(kind.getKey(),
                kind.getValue().entrySet().stream().map(who -> new Who(who.getKey(), who.getValue())).toList()))
                .toList());
    }

    /**
     * Its words and reactions are gone.
     *
     * @return false when they were already
     * @throws NoMessageException when it's unknown
     */
    synchronized boolean delete(String room, String typed) {
        Message message = find(room, typed).orElseThrow(NoMessageException::new);
        if (message.quote == null) {
            return false;
        }
        message.quote = null;
        message.reactions.clear();
        return true;
    }

    /** The same for everything this person wrote in this room: the codes of those that weren't deleted before. */
    synchronized List<String> deleteAllBy(String room, String person) {
        forgetOld();
        return rooms.getOrDefault(room, new LinkedHashMap<>()).entrySet().stream()
                .filter(one -> one.getValue().author.equals(person)).map(Map.Entry::getKey)
                .filter(message -> delete(room, message)).toList();
    }

    /** The room is empty: nobody there knows its messages any more. */
    synchronized void forget(String room) {
        rooms.remove(room);
    }

    synchronized void forgetOld() {
        Instant end = clock.instant().minus(KEPT);
        rooms.values().removeIf(theirs -> {
            Iterator<Message> oldest = theirs.values().iterator();
            while (oldest.hasNext() && !oldest.next().at.isAfter(end)) {
                oldest.remove();
            }
            return theirs.isEmpty();
        });
    }

    /** How many messages it holds, of every room. */
    synchronized int size() {
        return rooms.values().stream().mapToInt(Map::size).sum();
    }

    private Optional<Message> find(String room, String typed) {
        forgetOld();
        return Codes.read(typed).map(rooms.getOrDefault(room, new LinkedHashMap<>())::get);
    }
}
