package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Clock;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;

/** People and rooms of a test's own, never another's. Until there are invites (#449), it puts them in. */
@TestComponent
public class RoomPeople {

    private final UserService userService;
    private final UserRepository users;
    private final RoomRepository rooms;
    private final RoomMemberRepository members;
    private final Clock clock;

    RoomPeople(UserService userService, UserRepository users, RoomRepository rooms, RoomMemberRepository members,
               Clock clock) {
        this.userService = userService;
        this.users = users;
        this.rooms = rooms;
        this.members = members;
        this.clock = clock;
    }

    /** Someone on Xovê. Their Google subject is "sub-" and their email's first part. */
    public User member(String name) {
        User user = stranger(name);
        user.changeStatus(UserStatus.MEMBER);
        return users.saveAndFlush(user);
    }

    /** Someone who signed in and wasn't let in. */
    public User stranger(String name) {
        String s = UUID.randomUUID().toString();
        return userService.recordGoogleLogin("sub-" + s, s + "@example.com", name, null);
    }

    /** {@code minutes}: how long ago they came in. */
    public User in(String room, String name, Role role, int minutes) {
        User person = member(name);
        put(room, person, role, minutes);
        return person;
    }

    public void put(String room, User person, Role role, int minutes) {
        members.saveAndFlush(new RoomMember(rooms.findByCode(room).orElseThrow().getId(), person.getId(), role,
                clock.instant().minusSeconds(60L * minutes)));
    }
}
