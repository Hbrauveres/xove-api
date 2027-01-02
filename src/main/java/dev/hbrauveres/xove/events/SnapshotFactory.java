package dev.hbrauveres.xove.events;

import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.auth.MeResponse;
import dev.hbrauveres.xove.inside.LiveRooms;
import dev.hbrauveres.xove.room.RoomSeats;
import dev.hbrauveres.xove.rooms.Ban;
import dev.hbrauveres.xove.rooms.RoomService;
import dev.hbrauveres.xove.rooms.RoomView;
import dev.hbrauveres.xove.rooms.Sanctions;
import dev.hbrauveres.xove.stream.RoomViews;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * A snapshot holds what the person's requests would read, by the same rules: the room for members,
 * the admin's lists for admins, and their own seat and access for everyone.
 */
@Component
public class SnapshotFactory implements Snapshots {

    private final UserRepository users;
    private final UserService userService;
    private final RoomSeats seats;
    private final RoomViews rooms;
    private final AccessService access;
    private final RoomService myRooms;
    private final LiveRooms live;
    private final Sanctions sanctions;

    public SnapshotFactory(UserRepository users, UserService userService, RoomSeats seats, RoomViews rooms,
                           AccessService access, RoomService myRooms, LiveRooms live, Sanctions sanctions) {
        this.sanctions = sanctions;
        this.live = live;
        this.myRooms = myRooms;
        this.users = users;
        this.userService = userService;
        this.seats = seats;
        this.rooms = rooms;
        this.access = access;
    }

    @Override
    public Optional<Snapshot> of(String code) {
        return users.findByCode(code).map(this::of);
    }

    private Snapshot of(User user) {
        boolean admin = userService.isAdmin(user);
        boolean member = user.getStatus() == UserStatus.MEMBER;
        return new Snapshot(
                MeResponse.from(user, admin, false),
                member ? seats.standing(user.getCode()) : null,
                member ? rooms.of(user.getCode()) : null,
                admin ? new Snapshot.Admin(access.pendingRequests(user), access.members(user)) : null);
    }

    @Override
    public Optional<AppSnapshot> app(String code) {
        return users.findByCode(code).map(user -> {
            boolean admin = userService.isAdmin(user);
            boolean member = user.getStatus() == UserStatus.MEMBER;
            LiveRooms.Whereabouts whereabouts = live.whereabouts(code);
            return new AppSnapshot(
                    MeResponse.from(user, admin, false),
                    admin ? new Snapshot.Admin(access.pendingRequests(user), access.members(user)) : null,
                    member ? myRooms.mine(user) : null,
                    member ? sanctions.bansNotShown(user.getId()) : null,
                    member ? whereabouts.inside() : null,
                    whereabouts.last() == null ? 0 : whereabouts.last().at(),
                    whereabouts.last() == null ? null : whereabouts.last().by(),
                    whereabouts.started());
        });
    }

    @Override
    public Optional<RoomView> room(String person, String room) {
        return myRooms.seenBy(person, room);
    }

    @Override
    public Optional<Ban> ban(String person, String room) {
        return sanctions.ban(room, person);
    }
}
