package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.inside.Chat;
import dev.hbrauveres.xove.inside.LiveRooms;
import dev.hbrauveres.xove.stream.StreamKind;
import dev.hbrauveres.xove.stream.WhoIsIn;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.User;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a room's owner and moderators do about someone in it (workspace #104, #381, ADR-0164): mute, stop what they
 * share, disconnect, time out, ban. A time-out and a ban are kept: each holds the room first, as every change to who
 * is in it does, so two at once take turns. The others change only what goes on now, and hold nothing. None of them
 * ever turns anything on. A reason is for its person, and for the owner and the moderators: it's never logged, nor
 * sent through Kafka.
 */
@Service
public class Moderation {

    static final Duration SHORTEST = Duration.ofMinutes(1);
    /** A year, whichever it is. */
    static final Duration LONGEST = Duration.ofDays(366);
    /** For the way here, and a clock that isn't quite right: "1 minute from now" is less by the time it arrives. */
    static final Duration LEEWAY = Duration.ofSeconds(30);
    /** As many as a room holds. */
    static final int MOST_AT_ONCE = 20;

    /** Who did it. */
    public record By(String code, String name) {
        static By of(String code, String name) {
            return code == null ? null : new By(code, name);
        }
    }

    /** Someone banned. {@code by} is null when they're no longer known, {@code reason} when none was given. */
    public record BanView(String code, String name, String picture, By by, Instant at, String reason) {
    }

    /** Someone timed out, the same way. */
    public record TimeOutView(String code, String name, String picture, By by, Instant at, String reason, Instant until) {
    }

    /** Both the newest first. */
    public record SanctionsView(List<BanView> bans, List<TimeOutView> timeOuts) {
    }

    private final RoomService rooms;
    private final RoomBanRepository bans;
    private final RoomTimeOutRepository timeOuts;
    private final TimeOutEnds ends;
    private final LiveRooms live;
    private final Chat chat;
    private final EventPublisher events;
    private final Clock clock;

    Moderation(RoomService rooms, RoomBanRepository bans, RoomTimeOutRepository timeOuts, TimeOutEnds ends,
               LiveRooms live, Chat chat, EventPublisher events, Clock clock) {
        this.rooms = rooms;
        this.bans = bans;
        this.timeOuts = timeOuts;
        this.ends = ends;
        this.live = live;
        this.chat = chat;
        this.events = events;
        this.clock = clock;
    }

    /** Out of the room now. Still a member: they may come back. Not being in it is fine. */
    void disconnect(User me, String code, String person) {
        RoomService.Acted on = rooms.actingInside(me, code, person, RoomAction.DISCONNECT);
        live.disconnected(on.room().getCode(), List.of(on.person()), on.byAdmin() ? Set.of(on.person()) : Set.of());
    }

    /** Who is out of the room, and whom I may not put out. Who had just left is in neither. */
    record Disconnected(List<String> disconnected, List<String> refused) {
    }

    Disconnected disconnect(User me, String code, List<String> people) {
        few(people, "people");
        RoomService.Chosen chosen = rooms.actingInside(me, code, people, RoomAction.DISCONNECT);
        return new Disconnected(live.disconnected(chosen.room(), chosen.allowed(), chosen.byAdmin()), chosen.refused());
    }

    /** Off, until they turn it on again. Off already is fine. */
    void turnOffMicrophone(User me, String code, String person) {
        RoomService.Acted on = seated(me, code, person);
        live.turnOffMicrophone(on.room().getCode(), on.person());
    }

    /** The sound of their screen, until they turn it on again. None is fine. */
    void muteScreen(User me, String code, String person) {
        RoomService.Acted on = seated(me, code, person);
        live.muteScreen(on.room().getCode(), on.person());
    }

    private RoomService.Acted seated(User me, String code, String person) {
        RoomService.Acted on = rooms.actingInside(me, code, person, RoomAction.MUTE);
        if (!live.isInside(on.room().getCode(), on.person())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "They aren't in the room now.");
        }
        return on;
    }

    /** Someone's screen or camera; {@code kind} null for both. */
    record Which(String code, String kind) {
    }

    /** What ended, and whose I may not stop. What had just ended is in neither. */
    record Stopped(List<WhoIsIn.Share> stopped, List<String> refused) {
    }

    /** @throws NameRules.RuleBroken for a list or a kind that can't be */
    Stopped stopStreams(User me, String code, List<Which> which) {
        few(which, "streams");
        Map<String, Set<StreamKind>> kinds = new LinkedHashMap<>();
        for (Which one : which) {
            Set<StreamKind> these = one.kind() == null ? EnumSet.allOf(StreamKind.class)
                    : EnumSet.of(StreamKind.of(one.kind())
                            .orElseThrow(() -> new NameRules.RuleBroken("A stream is a screen or a camera.")));
            Codes.read(one.code()).ifPresent(person ->
                    kinds.computeIfAbsent(person, p -> EnumSet.noneOf(StreamKind.class)).addAll(these));
        }
        RoomService.Chosen chosen = rooms.actingInside(me, code, kinds.keySet(), RoomAction.STOP_STREAMS);
        kinds.keySet().retainAll(chosen.allowed());
        return new Stopped(live.stopStreams(chosen.room(), kinds, chosen.byAdmin()), chosen.refused());
    }

    private static void few(List<?> chosen, String what) {
        if (chosen == null || chosen.isEmpty() || chosen.size() > MOST_AT_ONCE || chosen.contains(null)) {
            throw new NameRules.RuleBroken("Choose 1 to " + MOST_AT_ONCE + " " + what + ".");
        }
    }

    /**
     * They stay in the room, and only see and hear. It replaces one already there.
     *
     * @throws NameRules.RuleBroken for a time or a reason that can't be
     */
    @Transactional
    void timeOut(User me, String code, String person, Instant until, String reason) {
        RoomService.Acted on = rooms.actingOn(me, code, person, RoomAction.TIME_OUT);
        Instant now = clock.instant();
        if (until == null || !mayLastUntil(until, now)) {
            throw new NameRules.RuleBroken("A time-out lasts from 1 minute to 1 year.");
        }
        timeOuts.saveAndFlush(new RoomTimeOut(on.room().getId(), on.member().getUserId(), me.getId(), now, until,
                NameRules.reason(reason)));
        RoomService.onceSaved(() -> {
            live.maySendLess(on.room().getCode(), on.person());
            ends.at(on.room().getCode(), on.person(), until);
        });
        events.publish(new XoveEvent.TimeOutChanged(on.room().getCode(), on.person()));
        rooms.tellBansChanged(on.room());
    }

    static boolean mayLastUntil(Instant until, Instant now) {
        return !until.isBefore(now.plus(SHORTEST).minus(LEEWAY)) && !until.isAfter(now.plus(LONGEST).plus(LEEWAY));
    }

    /** Before its time. With none there, nothing happens. */
    @Transactional
    void endTimeOut(User me, String code, String person) {
        RoomService.Acted on = rooms.actingOn(me, code, person, RoomAction.TIME_OUT);
        rooms.endTimeOut(on.room(), on.member().getUserId(), on.person());
    }

    /**
     * Out of the room and its members, with no way back in until unbanned. Someone banned already stays as they
     * were told they are: with the first reason.
     *
     * @param messages also delete what the chat remembers of what they wrote there
     */
    @Transactional
    void ban(User me, String code, String person, String reason, boolean messages) {
        Room room = rooms.held(me, code, RoomAction.BAN);
        boolean already = Codes.read(person).flatMap(rooms::person).filter(p -> rooms.isBanned(room, p)).isPresent();
        if (!already) {
            RoomService.Acted on = rooms.actingOn(me, code, person, RoomAction.BAN);
            bans.saveAndFlush(new RoomBan(room.getId(), on.member().getUserId(), me.getId(), clock.instant(),
                    NameRules.reason(reason)));
            rooms.forgetAsk(room, on.member().getUserId());
            rooms.takeOut(room, on.member(), on.person());
            rooms.tellBansChanged(room);
        }
        if (messages) {
            String theirs = Codes.read(person).orElseThrow();
            // After they're out of their seat: nothing of theirs comes after it.
            RoomService.onceSaved(() -> chat.deleteAllBy(room.getCode(), theirs));
        }
    }

    /** They may come in again, as anyone. They aren't a member by it. Not being banned is fine. */
    @Transactional
    void unban(User me, String code, String person) {
        Room room = rooms.held(me, code, RoomAction.BAN);
        Codes.read(person).flatMap(rooms::person).map(p -> new RoomMember.Key(room.getId(), p.getId()))
                .flatMap(bans::findById).ifPresent(ban -> {
                    bans.delete(ban);
                    rooms.tellBansChanged(room);
                });
    }

    @Transactional(readOnly = true)
    SanctionsView of(User me, String code) {
        Room room = rooms.seen(me, code, RoomAction.BAN);
        return new SanctionsView(
                bans.of(room.getId()).stream().map(row -> new BanView(row.code(), row.name(),
                        ImageAddress.of(row.code(), "picture", row.pictureVersion()), By.of(row.byCode(), row.byName()),
                        row.at(), row.reason())).toList(),
                timeOuts.of(room.getId(), clock.instant()).stream().map(row -> new TimeOutView(row.code(), row.name(),
                        ImageAddress.of(row.code(), "picture", row.pictureVersion()), By.of(row.byCode(), row.byName()),
                        row.at(), row.reason(), row.until())).toList());
    }
}
