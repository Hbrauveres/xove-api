package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.access.AccessService;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.profile.TestImages;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** Who is told when a room changes, and what happens to the rooms of someone removed from Xovê. */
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
    void aChangeOfTheRoomIsToldToEveryoneInItOnce() throws Exception {
        for (Call change : List.<Call>of(
                () -> calls.put(ana, "/" + room, "{\"name\":\"Sala\"}"),
                () -> calls.picture(ana, room, TestImages.png(64, 64, false), 0, 0, 64, 64),
                () -> calls.delete(ana, "/" + room + "/picture"))) {
            clearInvocations(events);
            change.make().andExpect(status().isOk());

            assertThat(told()).usingRecursiveFieldByFieldElementComparatorIgnoringFields("people")
                    .containsExactly(new XoveEvent.RoomChanged(room, List.of(), false));
            assertThat(told().getFirst().people()).containsExactlyInAnyOrder(ana.getCode(), bia.getCode(), caio.getCode());
        }
    }

    @Test
    void whatAModeratorChangesIsToldToTheSamePeople() throws Exception {
        User davi = people.in(room, "Davi", Role.MODERATOR, 5);
        String[] everyone = {ana.getCode(), bia.getCode(), caio.getCode(), davi.getCode()};

        calls.put(davi, "/" + room, "{\"asking\":true}").andExpect(status().isOk());
        calls.delete(davi, "/" + room + "/members/" + caio.getCode()).andExpect(status().isOk());

        assertThat(told()).extracting(XoveEvent.RoomChanged::members).containsExactly(false, true);
        assertThat(told()).allSatisfy(change -> assertThat(change.people()).containsExactlyInAnyOrder(everyone));
        assertThat(roles(caio)).isEmpty();
    }

    @Test
    void aNewRoleAndANewOwnerAlsoChangeWhoIsInIt() throws Exception {
        calls.put(ana, "/" + room + "/members/" + bia.getCode(), "{\"role\":\"MODERATOR\"}").andExpect(status().isOk());
        calls.post(ana, "/" + room + "/owner", "{\"code\":\"" + bia.getCode() + "\"}").andExpect(status().isOk());

        assertThat(told()).hasSize(2).allSatisfy(change -> {
            assertThat(change.members()).isTrue();
            assertThat(change.people()).containsExactlyInAnyOrder(ana.getCode(), bia.getCode(), caio.getCode());
        });
    }

    @Test
    void aNewRoomAndAFavoriteAreToldOnlyToTheirPerson() throws Exception {
        String another = calls.room(bia, "Outra");
        calls.put(bia, "/" + room + "/favorite", "{\"on\":true}");

        assertThat(told()).containsExactly(new XoveEvent.RoomChanged(another, List.of(bia.getCode()), false),
                new XoveEvent.RoomChanged(room, List.of(bia.getCode()), false));
    }

    @Test
    void whoLeavesOrIsTakenOutHearsItWithTheOthersAndTheRoomIsNoLongerTheirs() throws Exception {
        calls.post(bia, "/" + room + "/leave", null);
        assertThat(told().getLast().people()).containsExactlyInAnyOrder(ana.getCode(), bia.getCode(), caio.getCode());
        assertThat(roles(bia)).isEmpty();

        calls.delete(ana, "/" + room + "/members/" + caio.getCode());
        assertThat(told().getLast().people()).containsExactlyInAnyOrder(ana.getCode(), caio.getCode());
        assertThat(roles(caio)).isEmpty();
    }

    @Test
    void aDeletedRoomIsToldToEveryoneWhoWasInIt() throws Exception {
        calls.delete(ana, "/" + room);

        assertThat(told()).singleElement().satisfies(change ->
                assertThat(change.people()).containsExactlyInAnyOrder(ana.getCode(), bia.getCode(), caio.getCode()));
        assertThat(roles(bia)).isEmpty();
    }

    @Test
    void theRoomOfSomeoneRemovedFromXoveGoesToTheMemberWhoHasBeenInItTheLongest() throws Exception {
        access.removeMember(ana.getCode(), admin());

        assertThat(roles(bia)).containsExactly(Role.OWNER);
        assertThat(roles(caio)).containsExactly(Role.MEMBER);
        assertThat(told().getLast().people()).containsExactlyInAnyOrder(ana.getCode(), bia.getCode(), caio.getCode());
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

        assertThat(told().stream().filter(change -> change.people().contains(duda.getCode())))
                .extracting(XoveEvent.RoomChanged::room).contains(alone, room);
        calls.get(ana, "/" + room + "/members").andExpect(result ->
                assertThat(result.getResponse().getContentAsString()).doesNotContain(duda.getCode()));
    }

    private List<Role> roles(User person) throws Exception {
        List<String> roles = com.jayway.jsonpath.JsonPath.read(
                calls.get(person, "").andReturn().getResponse().getContentAsString(), "$[*].role");
        return roles.stream().map(Role::valueOf).toList();
    }

    /** Something done to the room. */
    interface Call {
        ResultActions make() throws Exception;
    }

    private List<XoveEvent.RoomChanged> told() {
        ArgumentCaptor<XoveEvent> all = ArgumentCaptor.forClass(XoveEvent.class);
        verify(events, atLeast(0)).publish(all.capture());
        return all.getAllValues().stream().filter(XoveEvent.RoomChanged.class::isInstance)
                .map(XoveEvent.RoomChanged.class::cast).toList();
    }

    private User admin() {
        return userService.recordGoogleLogin("sub-admin", "admin@example.com", "Admin", null);
    }
}
