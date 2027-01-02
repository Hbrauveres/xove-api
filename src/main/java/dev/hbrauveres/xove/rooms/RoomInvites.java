package dev.hbrauveres.xove.rooms;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.hbrauveres.xove.counting.Earned;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.User;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Bringing one person into a room with a code (workspace spec 0449). Whatever changes an invite holds
 * its room first and only then reads it, so one that two people use at once lets in only one.
 */
@Service
public class RoomInvites {

    /** How long one that ended or was revoked is still listed. */
    static final Duration REMEMBERED = Duration.ofDays(30);

    /** How long an invite can be used for. */
    public enum Lasts {
        HOUR(Duration.ofHours(1)), DAY(Duration.ofDays(1)), WEEK(Duration.ofDays(7));

        private final Duration time;

        Lasts(Duration time) {
            this.time = time;
        }
    }

    /** Someone an invite names. */
    public record Person(String code, String name, String picture) {

        static Person of(String code, String name, Integer pictureVersion) {
            return code == null ? null : new Person(code, name, ImageAddress.of(code, "picture", pictureVersion));
        }
    }

    /**
     * An invite, for whoever looks after the room.
     *
     * @param id     what it's revoked by
     * @param code   only for whoever made it: another one could keep it and come back with it once taken out
     * @param state  {@code OPEN}, {@code WAITING} (with someone's request for access), {@code USED},
     *               {@code ENDED} or {@code REVOKED}
     * @param by     who made it, or null
     * @param usedBy who came in with it, or null
     */
    public record InviteView(UUID id, String code, String state, Person by, Instant madeAt, Instant endsAt, Person usedBy,
                             Instant usedAt) {
    }

    /**
     * What an invite shows to whoever has it.
     *
     * @param by   the name of who made it, or null
     * @param room the room's code, only when I'm in it already
     * @param restriction what the whole room can't do for now, never with why; else it isn't there
     */
    public record InvitedTo(String name, String picture, String by, Instant endsAt, String room,
                            @JsonInclude(JsonInclude.Include.NON_NULL) Restriction restriction) {
    }

    private final RoomInviteRepository invites;
    private final RoomService rooms;
    private final Codes codes;
    private final Clock clock;
    private final Earned earned;

    RoomInvites(RoomInviteRepository invites, RoomService rooms, Codes codes, Clock clock, Earned earned) {
        this.earned = earned;
        this.invites = invites;
        this.rooms = rooms;
        this.codes = codes;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    List<InviteView> of(User me, String code) {
        return viewsOf(rooms.seen(me, code, RoomAction.INVITE), me);
    }

    @Transactional
    InviteView make(User me, String code, Lasts lasts) {
        if (lasts == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An invite lasts an HOUR, a DAY or a WEEK.");
        }
        Room room = rooms.held(me, code, RoomAction.INVITE);
        rooms.mustTakePeople(room, true);
        Instant now = clock.instant();
        invites.forgetOver(room.getId(), now.minus(REMEMBERED));
        String drawn = codes.draw();
        while (invites.existsByCode(drawn)) {
            drawn = codes.draw();
        }
        invites.saveAndFlush(new RoomInvite(drawn, room.getId(), me.getId(), now, now.plus(lasts.time)));
        String made = drawn;
        return viewsOf(room, me).stream().filter(invite -> made.equals(invite.code())).findFirst().orElseThrow();
    }

    /** Revoked again, or once it ended, it stays as it was. */
    @Transactional
    void revoke(User me, String code, UUID invite) {
        Room room = rooms.held(me, code, RoomAction.INVITE);
        RoomInvite it = invites.findById(invite).filter(i -> i.getRoomId().equals(room.getId()))
                .orElseThrow(UnknownCode::invite);
        switch (it.state(clock.instant())) {
            case USED -> throw new ResponseStatusException(HttpStatus.CONFLICT, "Someone already used this invite.");
            case OPEN, WAITING -> it.revoke(clock.instant());
            case ENDED, REVOKED -> { }
        }
    }

    /** For anyone signed in, on Xovê or not yet: the room's name and picture and who invites, no more. */
    @Transactional(readOnly = true)
    InvitedTo see(User me, String invite) {
        Room room = rooms.room(roomOf(invite)).orElseThrow(UnknownCode::invite);
        String mine = rooms.isIn(room, me) ? room.getCode() : null;
        RoomInvite it = invites.findByCode(Codes.read(invite).orElseThrow()).orElseThrow(UnknownCode::invite);
        if (mine == null) {
            rooms.mustNotBeBanned(room, me, pictureOf(it.getCode()));
            mustBeUsable(it, me);
        }
        String picture = room.pictureAt(pictureOf(it.getCode()));
        return new InvitedTo(room.getName(), picture, rooms.nameOf(it.getMadeBy()), it.getEndsAt(), mine,
                rooms.restrictionFromOutside(room));
    }

    private static String pictureOf(String invite) {
        return "/api/invites/" + invite + "/picture";
    }

    /** Also for someone banned from the room, who is told which one it is. */
    @Transactional(readOnly = true)
    RoomPicture picture(User me, String invite) {
        Room room = rooms.room(roomOf(invite)).orElseThrow(UnknownCode::invite);
        if (!rooms.isBanned(room, me)) {
            mustBeUsable(invites.findByCode(Codes.read(invite).orElseThrow()).orElseThrow(UnknownCode::invite), me);
        }
        return rooms.pictureOf(room);
    }

    @Transactional
    RoomView use(User me, String invite) {
        User person = rooms.heldMember(me);
        Room room = held(invite);
        if (rooms.isIn(room, person)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You're already in this room.");
        }
        rooms.mustNotBeBanned(room, person, pictureOf(Codes.read(invite).orElseThrow()));
        RoomInvite it = usable(invite, person);
        rooms.mustTakePeople(room, false);
        it.use(person.getId(), clock.instant());
        invites.flush();
        earned.inviteUsed(it.getMadeBy());
        return rooms.comesIn(room, person);
    }

    /** Someone asks for access and brings an invite: until that's decided it's theirs only. */
    @Transactional
    public void holdFor(User person, String invite) {
        Room room = held(invite);
        rooms.mustNotBeBanned(room, person, pictureOf(Codes.read(invite).orElseThrow()));
        // One of an earlier request that was never let go, if there is.
        invites.letGoOf(person.getId());
        RoomInvite it = usable(invite, person);
        rooms.mustTakePeople(room, false);
        it.holdFor(person.getId());
        invites.flush();
    }

    /** They were let into Xovê: into the room they came for too, unless it's gone or the invite was revoked. */
    @Transactional
    public void cameWith(User person) {
        invites.roomHeldFor(person.getId()).flatMap(rooms::hold).ifPresent(room ->
                invites.findByHeldBy(person.getId()).ifPresent(it -> {
                    if (rooms.isBanned(room, person)) {
                        it.letGo();
                        return;
                    }
                    if (!rooms.takesPeople(room)) {
                        // It stays theirs, to use once the room takes people again.
                        return;
                    }
                    it.use(person.getId(), clock.instant());
                    invites.flush();
                    earned.inviteUsed(it.getMadeBy());
                    rooms.comesIn(room, person);
                }));
    }

    /** They weren't: someone else can use it, until it ends. */
    @Transactional
    public void letGo(User person) {
        invites.roomHeldFor(person.getId()).flatMap(rooms::hold)
                .ifPresent(room -> invites.findByHeldBy(person.getId()).ifPresent(RoomInvite::letGo));
    }

    private String roomOf(String invite) {
        return Codes.read(invite).flatMap(invites::roomOf).orElseThrow(UnknownCode::invite);
    }

    private Room held(String invite) {
        return rooms.hold(roomOf(invite)).orElseThrow(UnknownCode::invite);
    }

    /** Read only now, with its room held. */
    private RoomInvite usable(String invite, User person) {
        RoomInvite it = Codes.read(invite).flatMap(invites::findByCode).orElseThrow(UnknownCode::invite);
        mustBeUsable(it, person);
        return it;
    }

    private void mustBeUsable(RoomInvite invite, User person) {
        String why = switch (invite.state(clock.instant())) {
            case OPEN -> null;
            case WAITING -> invite.isHeldBy(person.getId()) ? null : "Someone already used this invite.";
            case USED -> "Someone already used this invite.";
            case ENDED -> "This invite has ended.";
            case REVOKED -> "This invite was revoked.";
        };
        if (why != null) {
            throw new ResponseStatusException(HttpStatus.GONE, why);
        }
    }

    private List<InviteView> viewsOf(Room room, User me) {
        Instant now = clock.instant();
        return invites.of(room.getId()).stream().map(row -> new InviteView(row.invite().getId(),
                me.getId().equals(row.invite().getMadeBy()) ? row.invite().getCode() : null,
                row.invite().state(now).name(), Person.of(row.byCode(), row.byName(), row.byPicture()),
                row.invite().getMadeAt(), row.invite().getEndsAt(),
                Person.of(row.usedCode(), row.usedName(), row.usedPicture()), row.invite().getUsedAt())).toList();
    }
}
