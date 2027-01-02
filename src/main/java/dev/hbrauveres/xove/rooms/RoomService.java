package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.config.XoveProperties;
import dev.hbrauveres.xove.counting.Earned;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.inside.LiveRooms;
import dev.hbrauveres.xove.profile.PictureCut;
import dev.hbrauveres.xove.profile.ProfileService;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Clock;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/**
 * The rooms people create, who is in them and with which role (workspace spec 0169, ADR-0164).
 *
 * <p>Whatever changes a room, or who is in it, holds it first ({@link RoomRepository#hold}) and only then
 * reads it, so two changes at once never undo each other and a room always has exactly one owner. Someone who isn't in a room gets the same answer as for one that
 * doesn't exist. Every change is told to the room's members, each with their own view of it
 * ({@link XoveEvent.RoomChanged}).
 */
@Service
public class RoomService {

    private final RoomRepository rooms;
    private final RoomMemberRepository members;
    private final RoomPictureRepository pictures;
    private final RoomInviteRepository invites;
    private final RoomAskRepository asks;
    private final UserRepository users;
    private final LiveRooms live;
    private final Codes codes;
    private final Clock clock;
    private final EventPublisher events;
    private final Sanctions sanctions;
    private final XoveProperties properties;
    private final Restrictions restrictions;
    private final Earned earned;

    RoomService(RoomRepository rooms, RoomMemberRepository members, RoomPictureRepository pictures,
                RoomInviteRepository invites, RoomAskRepository asks, UserRepository users, LiveRooms live, Codes codes, Clock clock, EventPublisher events,
                Sanctions sanctions, XoveProperties properties, Restrictions restrictions, Earned earned) {
        this.earned = earned;
        this.restrictions = restrictions;
        this.properties = properties;
        this.sanctions = sanctions;
        this.rooms = rooms;
        this.members = members;
        this.pictures = pictures;
        this.invites = invites;
        this.asks = asks;
        this.users = users;
        this.live = live;
        this.codes = codes;
        this.clock = clock;
        this.events = events;
    }

    /** The rooms I'm in, the one I came into first first. However many they are, the database is asked twice at most. */
    @Transactional(readOnly = true)
    public List<RoomView> mine(User me) {
        List<RoomMemberRepository.Mine> mine = members.roomsOf(me.getId());
        List<UUID> lookedAfter = mine.stream().filter(m -> RoomAction.INVITE.allowedTo(m.role()))
                .map(m -> m.room().getId()).toList();
        Map<UUID, Integer> waiting = lookedAfter.isEmpty() ? Map.of() : asks.howManyWaitIn(lookedAfter).stream()
                .collect(Collectors.toMap(RoomAskRepository.Waiting::room, w -> (int) w.people()));
        return mine.stream().map(m -> viewOf(m.room(), m.role(), m.favorite(),
                waiting.getOrDefault(m.room().getId(), 0), m.timeOut(clock.instant()), isAdmin(me),
                m.restriction(clock.instant()))).toList();
    }

    /**
     * The rooms this person and I are both in, with their role in each; with my own code, all of mine.
     *
     * @throws ResponseStatusException 404 for a code that's no member's
     */
    @Transactional(readOnly = true)
    List<SharedRoom> sharedWith(User me, String typedCode) {
        User person = someone(typedCode);
        return members.shared(me.getId(), person.getId()).stream()
                .map(both -> new SharedRoom(both.room().getCode(), both.room().getName(), both.room().picture(), both.role()))
                .toList();
    }

    /**
     * This person, if it's me or someone who is in a room with me now; else empty.
     *
     * @throws ResponseStatusException 404 for a code that's no member's
     */
    @Transactional(readOnly = true)
    public Optional<User> whoSharesARoom(User me, String typedCode) {
        User person = someone(typedCode);
        return person.getId().equals(me.getId()) || !members.shared(me.getId(), person.getId()).isEmpty()
                ? Optional.of(person) : Optional.empty();
    }

    private User someone(String typedCode) {
        return Codes.read(typedCode).flatMap(users::findByCode).filter(u -> u.getStatus() == UserStatus.MEMBER)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, ProfileService.NO_ONE));
    }

    /** One room, as this person sees it now; empty when they aren't in it. */
    @Transactional(readOnly = true)
    public Optional<RoomView> seenBy(String person, String room) {
        return members.roomOf(person, room).map(m -> viewOf(m.room(), m.role(), m.favorite(), waitingIn(m.room(), m.role()),
                m.timeOut(clock.instant()), properties.isAdmin(m.email()), m.restriction(clock.instant())));
    }

    /** The room's code, or 404 for someone who isn't a member of it. */
    @Transactional(readOnly = true)
    public String mustBeIn(User me, String code) {
        return inside(me, code, RoomAction.SEE).room.getCode();
    }

    /** Both by their codes, asked of the database now. */
    @Transactional(readOnly = true)
    public boolean isMember(String person, String room) {
        return members.roomOf(person, room).isPresent();
    }

    /** Whether my role in the room lets me act on this person. Who is no longer in it counts as a Member. */
    @Transactional(readOnly = true)
    public boolean mayActOn(User me, String code, String person) {
        Role theirs = members.roomOf(person, code).map(RoomMemberRepository.Mine::role).orElse(Role.MEMBER);
        return RoomAction.mayActOn(inside(me, code, RoomAction.SEE).me.getRole(), theirs);
    }

    /**
     * Does this while they're a member of the room for sure: anyone taking them out, or deleting it, waits.
     * Its room is given by its code.
     */
    @Transactional
    public <T> T whileIn(User me, String code, Function<String, T> work) {
        return work.apply(holding(me, code, RoomAction.SEE).room.getCode());
    }

    @Transactional
    RoomView create(User me, String name, boolean asking) {
        heldMember(me);
        Room room = rooms.save(new Room(newCode(), NameRules.name(name), asking, clock.instant()));
        members.save(new RoomMember(room.getId(), me.getId(), Role.OWNER, clock.instant()));
        members.flush();
        earned.madeARoom(me.getId());
        tell(room, List.of(me.getCode()), false);
        return viewOf(room, Role.OWNER, false, null, isAdmin(me));
    }

    /**
     * What isn't given stays as it is. The name it has already is no change; another one is its owner's alone, and
     * then nothing else is saved either.
     */
    @Transactional
    RoomView change(User me, String code, String name, String description, Boolean asking, Voice voice) {
        Inside inside = holding(me, code, RoomAction.CHANGE);
        if (name != null && !name.equals(inside.room.getName())) {
            if (!RoomAction.RENAME.allowedTo(inside.me.getRole())) {
                throw notAllowed();
            }
            inside.room.rename(NameRules.name(name));
        }
        if (description != null) {
            inside.room.describe(NameRules.description(description));
        }
        if (asking != null) {
            inside.room.ask(asking);
        }
        if (voice != null && voice != inside.room.getVoice()) {
            inside.room.speaks(voice);
            onceSaved(() -> live.voiceChanged(inside.room.getCode()));
        }
        return changed(inside);
    }

    /** Refuses who can't change the room: asked before a photo is opened, which is slow. */
    @Transactional(readOnly = true)
    void mayChange(User me, String code) {
        inside(me, code, RoomAction.CHANGE);
    }

    @Transactional
    RoomView picture(User me, String code, PictureCut cut) {
        Inside inside = holding(me, code, RoomAction.CHANGE);
        pictures.save(new RoomPicture(inside.room.getId(), cut.bytes(), cut.contentType()));
        inside.room.newPicture();
        return changed(inside);
    }

    @Transactional
    RoomView noPicture(User me, String code) {
        Inside inside = holding(me, code, RoomAction.CHANGE);
        pictures.deleteById(inside.room.getId());
        inside.room.noPicture();
        return changed(inside);
    }

    @Transactional(readOnly = true)
    RoomPicture pictureOf(User me, String code) {
        return pictureOf(inside(me, code, RoomAction.SEE).room);
    }

    /** My own mark on the room: nobody else hears it. */
    @Transactional
    RoomView favorite(User me, String code, boolean on) {
        // Held too: the whole row is written, my role in it included.
        Inside inside = holding(me, code, RoomAction.SEE);
        inside.me.favorite(on);
        tell(inside.room, List.of(me.getCode()), false);
        return viewOf(inside);
    }

    @Transactional(readOnly = true)
    List<RoomMemberView> members(User me, String code) {
        return membersOf(inside(me, code, RoomAction.SEE).room);
    }

    @Transactional
    List<RoomMemberView> give(User me, String code, String person, Role role) {
        if (role == null || role == Role.OWNER) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A role is MODERATOR or MEMBER.");
        }
        Inside inside = holding(me, code, RoomAction.GIVE_ROLES);
        RoomMember other = other(inside, person);
        boolean raised = role == Role.MODERATOR && other.getRole() == Role.MEMBER;
        other.become(role);
        noInvitesUnless(role, inside.room, other.getUserId());
        members.flush();
        if (raised) {
            earned.madeModerator(other.getUserId());
            endTimeOut(inside.room, other.getUserId(), Codes.read(person).orElseThrow());
        }
        tell(inside.room, peopleIn(inside.room), true);
        return membersOf(inside.room);
    }

    @Transactional
    List<RoomMemberView> remove(User me, String code, String person) {
        Inside inside = holding(me, code, RoomAction.REMOVE_MEMBER);
        RoomMember other = other(inside, person);
        if (!RoomAction.mayActOn(inside.me.getRole(), other.getRole())) {
            throw notAllowed();
        }
        takeOut(inside.room, other, Codes.read(person).orElseThrow());
        return membersOf(inside.room);
    }

    /** The room goes to someone else in it, and I become a moderator. */
    @Transactional
    RoomView handOver(User me, String code, String person) {
        Inside inside = holding(me, code, RoomAction.HAND_OVER);
        RoomMember next = other(inside, person);
        // One at a time: the database never holds two owners, not even for a moment.
        inside.me.become(Role.MODERATOR);
        members.flush();
        next.become(Role.OWNER);
        members.flush();
        endTimeOut(inside.room, next.getUserId(), Codes.read(person).orElseThrow());
        tell(inside.room, peopleIn(inside.room), true);
        return viewOf(inside);
    }

    /** For good. The owner can't: the room would have none. */
    @Transactional
    void leave(User me, String code) {
        Inside inside = holding(me, code, RoomAction.LEAVE);
        takeOut(inside.room, inside.me, me.getCode());
    }

    @Transactional
    void delete(User me, String code) {
        delete(holding(me, code, RoomAction.DELETE).room, null);
    }

    /** With the room held, by one of Xovê's admins: everyone in it is told so. */
    void deleteByAdmin(Room room) {
        delete(room, true);
    }

    /**
     * With the room held, by one of Xovê's admins: it goes to whoever comes next, and its owner becomes a member.
     *
     * @param to who the admin was told comes next
     */
    void giveToNextByAdmin(Room room, String to) {
        List<RoomMemberRepository.Row> all = members.of(room.getId());
        RoomMemberRepository.Row next = next(all)
                .filter(row -> Codes.read(to).filter(row.code()::equals).isPresent())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "They don't come next in this room any more."));
        all.stream().filter(row -> row.role() == Role.OWNER).map(row -> new RoomMember.Key(room.getId(), row.userId()))
                .flatMap(key -> members.findById(key).stream()).forEach(owner -> {
                    owner.become(Role.MEMBER);
                    noInvitesUnless(Role.MEMBER, room, owner.getUserId());
                });
        members.flush();
        becomesOwner(room, next);
        tell(room, peopleIn(room), true, true);
    }

    /** Who would own the room without its owner: the moderator who has been in it the longest, or else the member. */
    private static Optional<RoomMemberRepository.Row> next(List<RoomMemberRepository.Row> theLongestFirst) {
        return theLongestFirst.stream().filter(row -> row.role() != Role.OWNER)
                // In the order of the roles; those of one role stay in the order they came.
                .min(Comparator.comparing(RoomMemberRepository.Row::role));
    }

    /** The same for every room that has someone else in it, by its id, asking the database once. */
    Map<UUID, RoomMemberRepository.Row> nextOfEach() {
        Map<UUID, RoomMemberRepository.Row> each = new HashMap<>();
        members.ofEachRoom().stream().collect(Collectors.groupingBy(RoomMemberRepository.InRoom::room,
                        Collectors.mapping(RoomMemberRepository.InRoom::row, Collectors.toList())))
                .forEach((room, all) -> next(all).ifPresent(row -> each.put(room, row)));
        return each;
    }

    /** With no owner in the room: one at a time. */
    private void becomesOwner(Room room, RoomMemberRepository.Row next) {
        members.findById(new RoomMember.Key(room.getId(), next.userId())).orElseThrow().become(Role.OWNER);
        members.flush();
        endTimeOut(room, next.userId(), next.code());
    }

    /**
     * Someone who's no longer on Xovê is in no room. A room of theirs goes to the moderator who has been
     * in it the longest, or else to the member; with nobody else in it, it's deleted.
     */
    @Transactional
    public void leaveAll(User gone) {
        // Always in the same order, so two people going at once never wait for each other.
        Stream.concat(members.codesOfRoomsOf(gone.getId()).stream(), asks.roomsAskedBy(gone.getId()).stream())
                .distinct().sorted().forEach(code -> rooms.hold(code).ifPresent(room -> {
                    if (asks.existsById(new RoomMember.Key(room.getId(), gone.getId()))) {
                        forgetAsk(room, gone);
                        tellLookingAfter(room);
                    }
                    goneFrom(room, gone);
                }));
    }

    private void goneFrom(Room room, User gone) {
        members.findById(new RoomMember.Key(room.getId(), gone.getId())).ifPresent(member -> {
            boolean owned = member.getRole() == Role.OWNER;
            if (!owned) {
                takeOut(room, member, gone.getCode());
                return;
            }
            next(members.of(room.getId())).ifPresentOrElse(next -> {
                noInvitesUnless(null, room, gone.getId());
                members.delete(member);
                members.flush();
                becomesOwner(room, next);
                tell(room, and(peopleIn(room), gone.getCode()), true);
                onceSaved(() -> live.noLongerMember(room.getCode(), gone.getCode()));
            }, () -> delete(room, null));
        });
    }

    /** Someone who no longer looks after a room could come back with an invite they kept: theirs are revoked. */
    private void noInvitesUnless(Role role, Room room, UUID person) {
        if (role == null || !RoomAction.INVITE.allowedTo(role)) {
            invites.unusedOf(room.getId(), person).stream()
                    .filter(invite -> invite.state(clock.instant()) != RoomInvite.State.ENDED)
                    .forEach(invite -> invite.revoke(clock.instant()));
        }
    }

    // For the invites and for who asks to join.

    /** The room, held, for someone who may do this in it. */
    Room held(User me, String code, RoomAction action) {
        return holding(me, code, action).room;
    }

    /** The room as it is now, for someone who may do this in it. */
    Room seen(User me, String code, RoomAction action) {
        return inside(me, code, action).room;
    }

    Optional<Room> room(String code) {
        return rooms.findByCode(code);
    }

    Optional<Room> hold(String code) {
        return rooms.hold(code);
    }

    /** Read again, and held: they may be leaving Xovê right now. A room is held only after its person. */
    User heldMember(User person) {
        return users.hold(person.getId()).filter(u -> u.getStatus() == UserStatus.MEMBER)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Members only"));
    }

    Optional<User> person(String code) {
        return users.findByCode(code);
    }

    String nameOf(UUID person) {
        return person == null ? null : users.findById(person).map(User::getName).orElse(null);
    }

    boolean isIn(Room room, User person) {
        return members.existsById(new RoomMember.Key(room.getId(), person.getId()));
    }

    boolean isBanned(Room room, User person) {
        return sanctions.isBanned(room.getId(), person.getId());
    }

    /**
     * Said to the person themselves, at every way in.
     *
     * @param picture where this way in serves the room's picture, for them too
     */
    void mustNotBeBanned(Room room, User person, String picture) {
        sanctions.ban(room.getCode(), person.getCode()).ifPresent(ban -> {
            throw new BannedException(new BannedException.Banned(
                    new BannedException.RoomSeen(room.getName(), room.pictureAt(picture)), ban.reason()));
        });
    }

    RoomPicture pictureOf(Room room) {
        return pictures.findById(room.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No picture"));
    }

    /** Someone new in a room that's held: a Member. What they asked is answered by that. */
    RoomView comesIn(Room room, User person) {
        if (isBanned(room, person)) {
            // Each way in says it better before; this one is for a way that forgot to ask.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "They're banned from this room.");
        }
        mustTakePeople(room, false);
        forgetAsk(room, person);
        members.saveAndFlush(new RoomMember(room.getId(), person.getId(), Role.MEMBER, clock.instant()));
        earned.cameIntoARoom(person.getId());
        tell(room, peopleIn(room), true);
        return viewOf(room, Role.MEMBER, false, sanctions.timeOut(room.getId(), person.getId()).orElse(null),
                isAdmin(person));
    }

    private void forgetAsk(Room room, User person) {
        forgetAsk(room, person.getId());
    }

    void forgetAsk(Room room, UUID person) {
        asks.findById(new RoomMember.Key(room.getId(), person)).ifPresent(asks::delete);
        asks.flush();
    }

    /** The codes of who may invite and let in. */
    List<String> lookingAfter(Room room) {
        return members.of(room.getId()).stream().filter(row -> RoomAction.INVITE.allowedTo(row.role()))
                .map(RoomMemberRepository.Row::code).toList();
    }

    /** How many ask changed: only they see it. */
    void tellLookingAfter(Room room) {
        tell(room, lookingAfter(room), false);
    }

    // For moderation.

    /**
     * Someone in a room that's held, on whom I may do what I asked to.
     *
     * @param byAdmin I may as an admin of Xovê, and not by my role in the room
     */
    record Acted(Room room, RoomMember member, String person, boolean byAdmin) {
    }

    /** 403 for a role that isn't enough, for oneself and for someone my role may not act on. */
    Acted actingOn(User me, String code, String person, RoomAction action) {
        return actingOn(holding(me, code, action), me, person, action);
    }

    /** The same with the room not held, for what changes only what goes on in it now. */
    @Transactional(readOnly = true)
    Acted actingInside(User me, String code, String person, RoomAction action) {
        return actingOn(inside(me, code, action), me, person, action);
    }

    private Acted actingOn(Inside inside, User me, String person, RoomAction action) {
        String theirs = Codes.read(person).orElse("");
        if (theirs.equals(me.getCode())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "That's you.");
        }
        RoomMember other = other(inside, person);
        if (!action.allowedOn(inside.me.getRole(), inside.admin, other.getRole())) {
            throw notAllowed();
        }
        return new Acted(inside.room, other, theirs, !action.allowedOn(inside.me.getRole(), false, other.getRole()));
    }

    /** Of the people I chose in a room, those I may do it to and those I may not: me, and who my role says. {@code byAdmin} as in {@link Acted}. */
    record Chosen(String room, List<String> allowed, List<String> refused, Set<String> byAdmin) {
    }

    /** Each on their own. Who isn't a member of the room, or no longer is, is in neither. */
    @Transactional(readOnly = true)
    Chosen actingInside(User me, String code, Collection<String> people, RoomAction action) {
        Inside inside = inside(me, code, action);
        Map<String, Role> roles = members.of(inside.room.getId()).stream()
                .collect(Collectors.toMap(RoomMemberRepository.Row::code, RoomMemberRepository.Row::role));
        Map<Boolean, List<String>> may = people.stream().flatMap(person -> Codes.read(person).stream()).distinct()
                .filter(roles::containsKey).collect(Collectors.partitioningBy(person -> !person.equals(me.getCode())
                        && action.allowedOn(inside.me.getRole(), inside.admin, roles.get(person))));
        return new Chosen(inside.room.getCode(), may.get(true), may.get(false), may.get(true).stream()
                .filter(person -> !action.allowedOn(inside.me.getRole(), false, roles.get(person))).collect(Collectors.toSet()));
    }

    /** With the room held: nobody new comes into it, and nothing that would bring them is made, while it's restricted from it. */
    void mustTakePeople(Room room, boolean member) {
        restrictions.mustTakePeople(room, member);
    }

    boolean takesPeople(Room room) {
        return restrictions.of(room.getCode()).filter(now -> !now.kind().letsPeopleJoin()).isEmpty();
    }

    /** What someone who isn't in the room reads of its restriction, or null. */
    Restriction restrictionFromOutside(Room room) {
        return restrictions.of(room.getCode()).map(Restriction::withoutReason).orElse(null);
    }

    /** Its members hear it as it is now: with its restriction, or without. */
    void tellRestricted(Room room) {
        tell(room, peopleIn(room), false);
    }

    /** Who looks after the room reads again who is banned and timed out. */
    void tellBansChanged(Room room) {
        lookingAfter(room).forEach(one -> events.publish(new XoveEvent.BansUpdated(one, room.getCode())));
    }

    /** With the room held. They're told, and may do again what the room allows; with none there, nothing. */
    void endTimeOut(Room room, UUID user, String person) {
        if (sanctions.endTimeOut(room.getId(), user)) {
            onceSaved(() -> live.permit(room.getCode(), person));
            tellTimeOutOver(room, person);
        }
    }

    /** Ended early or at its time: its person hears that there's none, and who looks after the room too. */
    void tellTimeOutOver(Room room, String person) {
        events.publish(new XoveEvent.TimeOutChanged(room.getCode(), person));
        tellBansChanged(room);
    }

    void takeOut(Room room, RoomMember member, String person) {
        noInvitesUnless(null, room, member.getUserId());
        members.delete(member);
        members.flush();
        tell(room, and(peopleIn(room), person), true);
        onceSaved(() -> live.noLongerMember(room.getCode(), person));
    }

    private void delete(Room room, Boolean byAdmin) {
        tell(room, peopleIn(room), false, byAdmin);
        // Whoever waits to be let in never will be.
        asks.waiting(room.getId()).forEach(one ->
                events.publish(new XoveEvent.RoomAnswered(one.code(), room.getCode(), room.getName(), false)));
        onceSaved(() -> live.close(room.getCode()));
        // Its members and its picture go with it, in the database.
        rooms.delete(room);
    }

    private RoomView changed(Inside inside) {
        members.flush();
        tell(inside.room, peopleIn(inside.room), false);
        return viewOf(inside);
    }

    /**
     * These people's apps hear the room as it is to them once this is saved; {@code who}: who is in it, or a
     * role, changed.
     */
    private void tell(Room room, List<String> people, boolean who) {
        tell(room, people, who, null);
    }

    /** {@code byAdmin}: one of Xovê's admins did it, which they're told; else null. */
    private void tell(Room room, List<String> people, boolean who, Boolean byAdmin) {
        events.publish(new XoveEvent.RoomChanged(room.getCode(), people, who, byAdmin));
    }

    private List<String> peopleIn(Room room) {
        return members.of(room.getId()).stream().map(RoomMemberRepository.Row::code).toList();
    }

    private static List<String> and(List<String> people, String one) {
        return Stream.concat(people.stream(), Stream.of(one)).toList();
    }

    private List<RoomMemberView> membersOf(Room room) {
        return members.of(room.getId()).stream().map(RoomMemberView::of).toList();
    }

    /** A room and what I am in it; {@code admin}: one of Xovê's. */
    private record Inside(Room room, RoomMember me, boolean admin) {
    }

    private boolean isAdmin(User person) {
        return properties.isAdmin(person.getEmail());
    }

    private RoomView viewOf(Inside inside) {
        return viewOf(inside.room, inside.me.getRole(), inside.me.isFavorite(),
                sanctions.timeOut(inside.room.getId(), inside.me.getUserId()).orElse(null), inside.admin);
    }

    private RoomView viewOf(Room room, Role role, boolean favorite, TimeOut mine, boolean admin) {
        return viewOf(room, role, favorite, waitingIn(room, role), mine, admin,
                restrictions.of(room.getCode()).orElse(null));
    }

    private int waitingIn(Room room, Role role) {
        return RoomAction.INVITE.allowedTo(role) ? asks.howManyWait(room.getId()) : 0;
    }

    private RoomView viewOf(Room room, Role role, boolean favorite, int waiting, TimeOut mine, boolean admin,
                            Restriction restriction) {
        return RoomView.of(room, role, favorite, waiting, live.outside(room.getCode()), mine, admin, restriction);
    }

    /** What goes on inside a room is in memory, which no transaction takes back: only once it's saved. */
    static void onceSaved(Runnable then) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                then.run();
            }
        });
    }

    private Inside inside(User me, String code, RoomAction action) {
        return allowed(me, Codes.read(code).flatMap(rooms::findByCode).orElseThrow(RoomService::noRoom), action);
    }

    private Inside holding(User me, String code, RoomAction action) {
        return allowed(me, Codes.read(code).flatMap(rooms::hold).orElseThrow(RoomService::noRoom), action);
    }

    private Inside allowed(User me, Room room, RoomAction action) {
        RoomMember mine = members.findById(new RoomMember.Key(room.getId(), me.getId()))
                .orElseThrow(RoomService::noRoom);
        boolean admin = isAdmin(me);
        if (!action.allowedTo(mine.getRole(), admin)) {
            throw action == RoomAction.LEAVE
                    ? new ResponseStatusException(HttpStatus.CONFLICT, "Hand the room over or delete it first.")
                    : notAllowed();
        }
        return new Inside(room, mine, admin);
    }

    /** Someone else in the room, by their code. */
    private RoomMember other(Inside inside, String person) {
        UUID room = inside.room.getId();
        String code = Codes.read(person).orElse("");
        RoomMember other = members.of(room).stream().filter(row -> row.code().equals(code)).findFirst()
                .flatMap(row -> members.findById(new RoomMember.Key(room, row.userId())))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "They aren't in this room."));
        if (other.getUserId().equals(inside.me.getUserId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That's you.");
        }
        return other;
    }

    private String newCode() {
        String code = codes.draw();
        while (rooms.existsByCode(code)) {
            code = codes.draw();
        }
        return code;
    }

    private static ResponseStatusException notAllowed() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role in this room doesn't allow it.");
    }

    private static ResponseStatusException noRoom() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such room");
    }
}
