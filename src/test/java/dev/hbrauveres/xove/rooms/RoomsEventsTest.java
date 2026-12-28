package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

/** Who hears what when a room changes, and what happens to the rooms of someone removed from Xovê. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@TestPropertySource(properties = "xove.admin-emails=admin@example.com")
@Transactional
class RoomsEventsTest {

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired AccessService access;
    @Autowired UserService userService;
    @MockitoSpyBean EventPublisher events;

    User ana;
    User bia;
    User caio;
    String room;

    @BeforeEach
    void setUp() throws Exception {
        ana = people.member("Ana");
        room = calls.room(ana, "Sofá");
        bia = people.in(room, "Bia", Role.MEMBER, 20);
        caio = people.in(room, "Caio", Role.MEMBER, 10);
        clearInvocations(events);
    }

    @Test
    void aChangeReachesEachMemberWithWhatTheRoomIsToThem() throws Exception {
        calls.put(ana, "/" + room, "{\"name\":\"Sala\"}");

        assertThat(told(XoveEvent.RoomUpdated.class)).extracting(e -> e.person() + " " + e.room().name() + " " + e.room().role())
                .containsExactlyInAnyOrder(ana.getCode() + " Sala OWNER", bia.getCode() + " Sala MEMBER", caio.getCode() + " Sala MEMBER");
    }

    @Test
    void aFavoriteIsToldOnlyToWhoMarkedIt() throws Exception {
        calls.put(bia, "/" + room + "/favorite", "{\"on\":true}");

        assertThat(told(XoveEvent.RoomUpdated.class)).extracting(XoveEvent.RoomUpdated::person).containsExactly(bia.getCode());
    }

    @Test
    void whoLeavesLosesTheRoomAndTheOthersReadWhoIsInItAgain() throws Exception {
        calls.post(bia, "/" + room + "/leave", null);

        assertThat(gone()).containsExactly(bia.getCode());
        assertThat(toReadAgain()).containsExactlyInAnyOrder(ana.getCode(), caio.getCode());
        calls.get(bia, "").andExpect(result -> assertThat(result.getResponse().getContentAsString()).isEqualTo("[]"));
    }

    @Test
    void whoIsTakenOutLosesTheRoom() throws Exception {
        calls.delete(ana, "/" + room + "/members/" + bia.getCode());

        assertThat(gone()).containsExactly(bia.getCode());
        assertThat(toReadAgain()).containsExactlyInAnyOrder(ana.getCode(), caio.getCode());
    }

    @Test
    void aDeletedRoomIsGoneForEveryone() throws Exception {
        calls.delete(ana, "/" + room);

        assertThat(gone()).containsExactlyInAnyOrder(ana.getCode(), bia.getCode(), caio.getCode());
        assertThat(roles(bia)).isEmpty();
    }

    @Test
    void theRoomOfSomeoneRemovedFromXoveGoesToTheMemberWhoHasBeenInItTheLongest() throws Exception {
        access.removeMember(ana.getCode(), admin());

        assertThat(roles(bia)).containsExactly(Role.OWNER);
        assertThat(roles(caio)).containsExactly(Role.MEMBER);
        assertThat(gone()).containsExactly(ana.getCode());
        assertThat(told(XoveEvent.RoomUpdated.class)).extracting(XoveEvent.RoomUpdated::person)
                .containsExactlyInAnyOrder(bia.getCode(), caio.getCode());
    }

    @Test
    void aModeratorComesBeforeAMemberWhoHasBeenInItLonger() throws Exception {
        calls.put(ana, "/" + room + "/members/" + caio.getCode(), "{\"role\":\"MODERATOR\"}");

        access.removeMember(ana.getCode(), admin());

        assertThat(roles(caio)).containsExactly(Role.OWNER);
        assertThat(roles(bia)).containsExactly(Role.MEMBER);
    }

    @Test
    void withNobodyElseInItTheRoomIsDeletedAndTheRoomsOfOthersAreLeft() throws Exception {
        User duda = people.member("Duda");
        String alone = calls.room(duda, "Só eu");
        people.put(room, duda, Role.MEMBER, 0);

        access.removeMember(duda.getCode(), admin());

        assertThat(told(XoveEvent.RoomGone.class)).extracting(XoveEvent.RoomGone::code).containsExactlyInAnyOrder(alone, room);
        calls.get(ana, "/" + room + "/members").andExpect(result ->
                assertThat(result.getResponse().getContentAsString()).doesNotContain(duda.getCode()));
    }

    private List<Role> roles(User person) throws Exception {
        List<String> roles = com.jayway.jsonpath.JsonPath.read(
                calls.get(person, "").andReturn().getResponse().getContentAsString(), "$[*].role");
        return roles.stream().map(Role::valueOf).toList();
    }

    private List<String> gone() {
        return told(XoveEvent.RoomGone.class).stream().map(XoveEvent.RoomGone::person).toList();
    }

    private List<String> toReadAgain() {
        return told(XoveEvent.MembersChanged.class).stream().map(XoveEvent.MembersChanged::person).toList();
    }

    private <T extends XoveEvent> List<T> told(Class<T> kind) {
        ArgumentCaptor<XoveEvent> all = ArgumentCaptor.forClass(XoveEvent.class);
        verify(events, atLeast(0)).publish(all.capture());
        return all.getAllValues().stream().filter(kind::isInstance).map(kind::cast).toList();
    }

    private User admin() {
        return userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
    }
}
