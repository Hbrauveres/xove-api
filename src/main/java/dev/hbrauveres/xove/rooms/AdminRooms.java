package dev.hbrauveres.xove.rooms;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.hbrauveres.xove.inside.LiveRooms;
import dev.hbrauveres.xove.stream.WhoIsIn;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What Xovê's admins see of every room and do to a whole one, members of it or not (workspace #452, ADR-0164). They
 * see how many people and streams are in each, never who or what. None of it turns anything on for anyone.
 */
@Service
public class AdminRooms {

    /**
     * A room, for an admin.
     *
     * @param people      how many are in it now
     * @param streams     how many screens and cameras are live
     * @param restriction while there is one, with its reason; else it isn't there
     * @param next        who would own it without its owner; it isn't there with nobody else in the room
     */
    public record AdminRoomView(String code, String name, String picture, RoomInvites.Person owner, int people,
                                int streams, Instant created,
                                @JsonInclude(JsonInclude.Include.NON_NULL) Restriction restriction,
                                @JsonInclude(JsonInclude.Include.NON_NULL) RoomInvites.Person next) {
    }

    private final RoomService rooms;
    private final RoomRepository all;
    private final RoomRestrictionRepository restrictions;
    private final RestrictionEnds ends;
    private final LiveRooms live;
    private final UserService users;
    private final Clock clock;

    AdminRooms(RoomService rooms, RoomRepository all, RoomRestrictionRepository restrictions, RestrictionEnds ends,
               LiveRooms live, UserService users, Clock clock) {
        this.rooms = rooms;
        this.all = all;
        this.restrictions = restrictions;
        this.ends = ends;
        this.live = live;
        this.users = users;
        this.clock = clock;
    }

    /** The newest first. */
    @Transactional(readOnly = true)
    List<AdminRoomView> all(User admin) {
        mustBeAdmin(admin);
        Instant now = clock.instant();
        Map<UUID, RoomMemberRepository.Row> next = rooms.nextOfEach();
        return all.forAdmins().stream().map(row -> {
            WhoIsIn inside = live.outside(row.room().getCode());
            return new AdminRoomView(row.room().getCode(), row.room().getName(),
                    row.room().pictureAt("/api/admin/rooms/" + row.room().getCode() + "/picture"),
                    RoomInvites.Person.of(row.owner(), row.ownerName(), row.ownerPicture()), inside.people(),
                    inside.streams().size(), row.room().getCreatedAt(),
                    Restriction.lasting(row.kind(), row.until(), row.reason(), now),
                    Optional.ofNullable(next.get(row.room().getId()))
                            .map(one -> RoomInvites.Person.of(one.code(), one.name(), one.pictureVersion())).orElse(null));
        }).toList();
    }

    @Transactional(readOnly = true)
    RoomPicture pictureOf(User admin, String code) {
        mustBeAdmin(admin);
        return rooms.pictureOf(Codes.read(code).flatMap(rooms::room).orElseThrow(AdminRooms::noRoom));
    }

    /**
     * It counts at once, for everyone, and replaces the one that's there.
     *
     * @param until null for until it's lifted
     * @throws NameRules.RuleBroken without a kind or a reason, or for a time or a reason that can't be
     */
    @Transactional
    void restrict(User admin, String code, Restriction.Kind kind, Instant until, String reason) {
        Room room = held(admin, code);
        Instant now = clock.instant();
        if (kind == null) {
            throw new NameRules.RuleBroken("A restriction is sharing, people or closed.");
        }
        if (until != null && !Moderation.mayLastUntil(until, now)) {
            throw new NameRules.RuleBroken("A restriction lasts from 1 minute to 1 year, or until it's lifted.");
        }
        String why = NameRules.reason(reason);
        if (why == null) {
            throw new NameRules.RuleBroken("A restriction needs a reason: the room's members see it.");
        }
        restrictions.saveAndFlush(new RoomRestriction(room.getId(), kind, admin.getId(), now, until, why));
        rooms.tellRestricted(room);
        RoomService.onceSaved(() -> {
            live.restricted(room.getCode(), kind);
            if (until != null) {
                ends.at(room.getCode(), until);
            }
        });
    }

    /** With none there, nothing happens. */
    @Transactional
    void lift(User admin, String code) {
        Room room = held(admin, code);
        if (restrictions.forget(room.getId()) > 0) {
            rooms.tellRestricted(room);
            RoomService.onceSaved(() -> live.restricted(room.getCode(), null));
        }
    }

    /**
     * The room goes to whoever comes next in it, and its owner becomes a member. A restriction stays.
     *
     * @param to who the admin was shown as the next: if that changed since, 409 and nothing is done
     */
    @Transactional
    void transfer(User admin, String code, String to) {
        rooms.giveToNextByAdmin(held(admin, code), to);
    }

    /** For good, as its owner's own. */
    @Transactional
    void delete(User admin, String code) {
        rooms.deleteByAdmin(held(admin, code));
    }

    /** Everyone's but the admin's own; how many that was. They may share again. */
    int stopStreams(User admin, String code) {
        return live.stopEveryStream(codeOf(admin, code), admin.getCode()).size();
    }

    /** Everyone in it or in its queue, but the admin; how many that was. They may come back. */
    int disconnect(User admin, String code) {
        return live.disconnectEveryone(codeOf(admin, code), admin.getCode()).size();
    }

    private String codeOf(User admin, String code) {
        mustBeAdmin(admin);
        return Codes.read(code).flatMap(rooms::room).orElseThrow(AdminRooms::noRoom).getCode();
    }

    private Room held(User admin, String code) {
        mustBeAdmin(admin);
        return Codes.read(code).flatMap(rooms::hold).orElseThrow(AdminRooms::noRoom);
    }

    /** Second line of defense: the security config already keeps everyone else from /api/admin. */
    private void mustBeAdmin(User user) {
        if (!users.isAdmin(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private static ResponseStatusException noRoom() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such room");
    }
}
