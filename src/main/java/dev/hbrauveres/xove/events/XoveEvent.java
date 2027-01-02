package dev.hbrauveres.xove.events;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonInclude;
import dev.hbrauveres.xove.access.AccessRequestView;
import dev.hbrauveres.xove.access.MemberView;
import dev.hbrauveres.xove.profile.ProfileView;
import dev.hbrauveres.xove.room.SeatStatus;
import dev.hbrauveres.xove.rooms.Ban;
import dev.hbrauveres.xove.rooms.RoomView;
import dev.hbrauveres.xove.rooms.TimeOut;
import dev.hbrauveres.xove.stream.StoppedBy;
import dev.hbrauveres.xove.stream.StreamSettings;
import dev.hbrauveres.xove.stream.WhoIsIn;
import dev.hbrauveres.xove.user.UserStatus;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Instant;
import java.util.List;

/**
 * Everything the API tells the open tabs (workspace spec 0282, ADR-0122; the contract: docs/events.md).
 * Each event describes a state, not a step ("this stream now has these settings", "this person left"),
 * so a tab that hears one twice is still right. Its fields are what a tab gets; {@link #type()} names it
 * on the event stream and {@link #audience()} says who may hear it.
 */
public sealed interface XoveEvent {

    /** An event only the API hears: no tab gets it as it is. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface Internal {
    }

    /** The event's name on the stream, as the contract writes it. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface Name {
        String value();
    }

    /** The name of this event on the stream. */
    @JsonIgnore
    default String type() {
        return nameOf(getClass());
    }

    /** The name of a kind of event on the stream. */
    static String nameOf(Class<?> kind) {
        return kind.getAnnotation(Name.class).value();
    }

    @JsonIgnore
    Audience audience();

    /** A live stream, as it is now: started, or changed (its settings, its person's name or picture). */
    @Name("stream.updated")
    record StreamUpdated(String kind, String code, String name, String picture, Instant since,
                         StreamSettings settings) implements XoveEvent {
        public Audience audience() { return Audience.members().on(Program.WEB); }
    }

    /**
     * That person's stream of that kind ended. {@code byModerator}, only in the rooms people create: someone who
     * may stop it did; or {@code byAdmin}, in its place: one of Xovê's admins. Only its person is told that, and
     * not who.
     */
    @Name("stream.ended")
    record StreamEnded(String code, String kind, @JsonInclude(JsonInclude.Include.NON_NULL) Boolean byModerator,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Boolean byAdmin) implements XoveEvent {
        public StreamEnded(String code, String kind) {
            this(code, kind, null, null);
        }

        StreamEnded toldToItsPerson(StoppedBy who) {
            return new StreamEnded(code, kind, who == StoppedBy.MODERATOR ? true : null,
                    who == StoppedBy.ADMIN ? true : null);
        }

        public Audience audience() {
            return (byModerator == null && byAdmin == null ? Audience.members() : Audience.person(code)).on(Program.WEB);
        }
    }

    /** How full the room is: its seats, those taken (kept ones too), and how many people wait. */
    @Name("seats.updated")
    record SeatsUpdated(int total, int taken, int waiting) implements XoveEvent {
        public Audience audience() { return Audience.members().on(Program.WEB); }
    }

    /** {@code code} has {@code sharerCode}'s {@code kind} on their stage. */
    @Name("watch.updated")
    record WatchUpdated(String code, String sharerCode, String kind) implements XoveEvent {
        public Audience audience() { return Audience.seated(); }
    }

    /** {@code code} watches nothing (an empty stage, or they left). */
    @Name("watch.cleared")
    record WatchCleared(String code) implements XoveEvent {
        public Audience audience() { return Audience.seated(); }
    }

    /** {@code code} has had a seat since {@code since}. */
    @Name("person.arrived")
    record PersonArrived(String code, String name, String picture, Instant since) implements XoveEvent {
        public Audience audience() { return Audience.seated(); }
    }

    /** {@code code} no longer has a seat. */
    @Name("person.left")
    record PersonLeft(String code) implements XoveEvent {
        public Audience audience() { return Audience.seated(); }
    }

    /** A person's name and picture now, wherever the room shows them. */
    @Name("person.changed")
    record PersonChanged(String code, String name, String picture) implements XoveEvent {
        public Audience audience() { return Audience.members(); }
    }

    /** A person's profile now, as {@code GET /api/people/{code}} answers it for its audience. */
    @Name("profile.changed")
    record ProfileChanged(ProfileView profile, @JsonIgnore Audience audience) implements XoveEvent {
    }

    /** The comments on {@code code}'s profile changed (one added or deleted, or turned off or on): read them again. */
    @Name("comments.changed")
    record CommentsChanged(String code) implements XoveEvent {
        public Audience audience() { return Audience.members(); }
    }

    /**
     * Someone ({@code by}, with their {@code name} and {@code picture}) left a comment on the profile of
     * {@code code}, who alone hears it, for their bell; {@code reply} when it answers another comment.
     */
    @Name("comment.added")
    record CommentAdded(String code, String by, String name, String picture, Instant at, boolean reply)
            implements XoveEvent {
        public Audience audience() { return Audience.person(code); }
    }

    /**
     * Where this person stands with the room: {@code in}, {@code waiting} at a place, {@code offered}
     * until a time, or {@code out} (no seat and no place: their page asks again). In the rooms people
     * create, {@code moved} says when they last went into or out of one, and {@code by} which of their apps
     * asked for it: with less than an app already knows, it's old news. {@code disconnected}, only on an
     * {@code out}: someone who may put them out of the room, which isn't a reason to go in again at once;
     * {@code byAdmin}, beside it: one of Xovê's admins did.
     */
    @Name("seat.updated")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SeatUpdated(@JsonIgnore String code, String status, Integer place, Instant until, Long seconds,
                       Long moved, String by, Boolean disconnected, Boolean byAdmin) implements XoveEvent {
        public static SeatUpdated of(String code, SeatStatus seat, LastMove last) {
            Long moved = last == null ? null : last.at();
            String by = last == null ? null : last.by();
            return seat == null
                    ? new SeatUpdated(code, "out", null, null, null, moved, by,
                            last != null && last.disconnected() ? true : null,
                            last != null && last.byAdmin() ? true : null)
                    : new SeatUpdated(code, seat.status(), seat.place(), seat.until(), seat.seconds(), moved, by, null,
                            null);
        }
        public Audience audience() { return Audience.person(code).on(Program.WEB); }
    }

    /** This person's access now: a request sent, let in, declined, or taken away. */
    @Name("access.updated")
    record AccessUpdated(@JsonIgnore String code, UserStatus status) implements XoveEvent {
        public Audience audience() { return Audience.person(code); }
    }

    /** A new access request, as the admin's list shows it. */
    @Name("access.requested")
    record AccessRequested(AccessRequestView request) implements XoveEvent {
        public Audience audience() { return Audience.admins(); }
    }

    /** {@code code}'s request was approved or declined: it leaves the list. */
    @Name("access.decided")
    record AccessDecided(String code) implements XoveEvent {
        public Audience audience() { return Audience.admins(); }
    }

    /** A new member, as the admin's members list shows them. */
    @Name("member.added")
    record MemberAdded(MemberView member) implements XoveEvent {
        public Audience audience() { return Audience.admins(); }
    }

    /**
     * Something that happened inside a room people created: the same event as in today's room, and which
     * room it was. Only those with a seat in it hear it; where someone stands, only that person.
     */
    @Internal
    @Name("room.inside")
    record InRoom(String room, @JsonUnwrapped XoveEvent event) implements XoveEvent {
        @Override
        public String type() { return event.type(); }
        public Audience audience() {
            Audience today = event.audience();
            return today.kind() == Audience.Kind.PERSON ? today.on(Program.APP) : Audience.inside(room);
        }
    }

    /**
     * What a room's members hear of it from outside: how many people are in it and who they are, whether
     * someone is live, and each stream. All of it every time, so one event is enough to show the room.
     * {@code version} grows whenever how it looks from there ({@code GET /api/rooms/{room}/outside}) is another.
     */
    @Name("room.now")
    record RoomNow(String code, int people, boolean live, long version, List<WhoIsIn.Face> here,
                   List<WhoIsIn.Share> streams) implements XoveEvent {
        static RoomNow of(String code, WhoIsIn now, long version) {
            return new RoomNow(code, now.people(), now.live(), version, now.here(), now.streams());
        }
        public Audience audience() { return Audience.room(code); }
    }

    /**
     * This room changed for these people. One event however many they are, and it doesn't say how the
     * room is: the hub reads that when it hears it, so a tab is never told something older than what it
     * was told before. Each of their tabs then gets {@link RoomUpdated} or {@link RoomGone}, and
     * {@link MembersChanged} when who is in it, or a role, changed. {@code byAdmin}: one of Xovê's admins handed
     * it over, or deleted it; else null.
     */
    @Internal
    @Name("room.changed")
    record RoomChanged(String room, List<String> people, boolean members,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Boolean byAdmin) implements XoveEvent {
        public RoomChanged(String room, List<String> people, boolean members) {
            this(room, people, members, null);
        }

        public Audience audience() { return Audience.nobody(); }
    }

    /**
     * A room I'm in, as I see it now: I made it, came into it, or something of it changed. {@code byAdmin}: one of
     * Xovê's admins handed it over.
     */
    @Name("room.updated")
    record RoomUpdated(@JsonIgnore String person, RoomView room,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Boolean byAdmin) implements XoveEvent {
        public RoomUpdated(String person, RoomView room) {
            this(person, room, null);
        }

        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /**
     * This person was timed out in this room, or no longer is. It doesn't say until when or why: as with
     * {@link RoomChanged}, the hub reads that when it hears it, so a reason never goes through Kafka. Each of
     * their apps then gets {@link RoomUpdated} and {@link TimeOutUpdated}.
     */
    @Internal
    @Name("time-out.changed")
    record TimeOutChanged(String room, String person) implements XoveEvent {
        public Audience audience() { return Audience.nobody(); }
    }

    /** I can't write, speak or share in this room until then, and why; with nothing of either, I can again. */
    @Name("time-out.updated")
    record TimeOutUpdated(@JsonIgnore String person, String room, Instant until, String reason) implements XoveEvent {
        static TimeOutUpdated of(String person, RoomView room) {
            TimeOut mine = room.timeOut();
            return new TimeOutUpdated(person, room.code(), mine == null ? null : mine.until(),
                    mine == null ? null : mine.reason());
        }

        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /** A moderator turned off my microphone in this room. I may turn it on again. */
    @Name("microphone.off")
    record MicrophoneOff(@JsonIgnore String person, String room) implements XoveEvent {
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /** A moderator turned off the sound of my stream in this room; only a screen has one. I may turn it on again. */
    @Name("stream.muted")
    record StreamMuted(@JsonIgnore String person, String room, String kind) implements XoveEvent {
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /** Who is banned from this room I look after, or timed out in it, changed: read its bans again. */
    @Name("bans.updated")
    record BansUpdated(@JsonIgnore String person, String room) implements XoveEvent {
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /**
     * I'm no longer in this room: I left, was taken out, or it was deleted; or I was banned, and then
     * {@code banned} is there. {@code byAdmin}: one of Xovê's admins deleted it. Made by the hub, so its reason
     * never goes through Kafka.
     */
    @Name("room.gone")
    record RoomGone(@JsonIgnore String person, String code,
                    @JsonInclude(JsonInclude.Include.NON_NULL) Ban banned,
                    @JsonInclude(JsonInclude.Include.NON_NULL) Boolean byAdmin) implements XoveEvent {
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /** Who is in this room of mine, or someone's role, changed: read its members again. */
    @Name("members.changed")
    record MembersChanged(@JsonIgnore String person, String code) implements XoveEvent {
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /**
     * What happened lately in this room is another: read it again. It doesn't say what, as each member sees it
     * only since they came in.
     */
    @Name("earlier.changed")
    record EarlierChanged(String code) implements XoveEvent {
        public Audience audience() { return Audience.room(code); }
    }

    /** Someone asks to join a room I look after, by its fixed link. */
    @Name("room.asked")
    record RoomAsked(@JsonIgnore String person, String code, String name, Asker asker) implements XoveEvent {
        /** Who asks. */
        public record Asker(String code, String name, String picture) {
        }
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /** The answer to what I asked: whether I'm in that room now. */
    @Name("room.answered")
    record RoomAnswered(@JsonIgnore String person, String code, String name, boolean in) implements XoveEvent {
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /**
     * Someone looks at my live {@code kind} in this room from Home: my app sends a still of it now, and then one
     * every 10 to 15 seconds, for {@code seconds} from when it hears this; 0: it stops. Only of what's live
     * already. It doesn't say who looks, and the stills themselves are in no event.
     */
    @Name("still.wanted")
    record StillWanted(@JsonIgnore String person, String room, String kind, long seconds) implements XoveEvent {
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /**
     * {@code code} wrote to everyone in a room. {@code person} had a seat there when it was passed on; each
     * gets their own, and it never goes through Kafka ({@link EventPublisher#passOn}).
     *
     * @param message the message's own code
     * @param mark    the sender's app's word for it, told only to the sender
     * @param answers the message it answers, or null
     */
    @Name("message.sent")
    record MessageSent(@JsonIgnore String person, String room, String message, String code, String name,
                       String picture, String text, Instant at,
                       @JsonInclude(JsonInclude.Include.NON_NULL) String mark,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Answered answers) implements XoveEvent {
        /** A message that's answered: its code, who wrote it, and how it starts. */
        public record Answered(String message, String code, String name, String text) {
        }
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /** All the reactions of a message now, each kind in the order it first came. Told as {@link MessageSent}. */
    @Name("message.reacted")
    record MessageReacted(@JsonIgnore String person, String room, String message, List<Reaction> reactions)
            implements XoveEvent {
        /** One emoji, and who reacted with it, in the order they came. */
        public record Reaction(String emoji, List<Who> people) {
        }
        public record Who(String code, String name) {
        }
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /** A message was deleted. Told as {@link MessageSent}. */
    @Name("message.deleted")
    record MessageDeleted(@JsonIgnore String person, String room, String message) implements XoveEvent {
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /** {@code code} is writing in a room, or stopped. Told as {@link MessageSent}, but never to them. */
    @Name("person.typing")
    record PersonTyping(@JsonIgnore String person, String room, String code, String name, boolean on)
            implements XoveEvent {
        public Audience audience() { return Audience.person(person).on(Program.APP); }
    }

    /** {@code code} is no longer a member. */
    @Name("member.removed")
    record MemberRemoved(String code) implements XoveEvent {
        public Audience audience() { return Audience.admins(); }
    }
}
