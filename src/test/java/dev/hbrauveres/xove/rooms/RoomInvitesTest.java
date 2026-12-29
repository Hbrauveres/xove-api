package dev.hbrauveres.xove.rooms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import dev.hbrauveres.xove.profile.TestImages;
import dev.hbrauveres.xove.user.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Making, listing, revoking, seeing and using an invite (workspace spec 0449). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RoomPeople.class, RoomCalls.class})
@Transactional
class RoomInvitesTest {

    @Autowired RoomPeople people;
    @Autowired RoomCalls calls;
    @Autowired CodeTries tries;
    @Autowired JdbcTemplate db;
    @Autowired EntityManager saved;

    User ana;
    User bia;
    User caio;
    User guest;
    String room;

    @BeforeEach
    void setUp() throws Exception {
        tries.reset();
        ana = people.member("Ana");
        room = calls.room(ana, "Sofá");
        bia = people.in(room, "Bia", Role.MODERATOR, 20);
        caio = people.in(room, "Caio", Role.MEMBER, 10);
        guest = people.member("Gui");
    }

    @Test
    void anInviteIsUsedOnceAndSaysWhoBroughtWhom() throws Exception {
        String invite = calls.invite(bia, room, "DAY");

        calls.api(guest, "GET", "/api/invites/" + invite, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Sofá")).andExpect(jsonPath("$.by").value("Bia"))
                .andExpect(jsonPath("$.room").isEmpty());
        // Typed as it's written, too.
        use(guest, invite.substring(0, 4).toLowerCase() + "-" + invite.substring(4)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(room)).andExpect(jsonPath("$.role").value("MEMBER"));

        calls.get(ana, "/" + room + "/invites").andExpect(jsonPath("$[0].state").value("USED"))
                .andExpect(jsonPath("$[0].by.name").value("Bia")).andExpect(jsonPath("$[0].usedBy.name").value("Gui"));
        use(people.member("Leo"), invite).andExpect(status().isGone())
                .andExpect(jsonPath("$.detail").value(containsString("already used")));
        calls.revoke(ana, room, invite).andExpect(status().isConflict());
    }

    @Test
    void oneThatEndedWasRevokedOrNeverWasSaysWhich() throws Exception {
        String ended = calls.invite(ana, room, "HOUR");
        saved.flush();
        db.update("update room_invites set ends_at = now() - interval '1 minute' where code = ?", ended);
        saved.clear();
        String revoked = calls.invite(ana, room, "WEEK");
        calls.revoke(bia, room, revoked).andExpect(status().isNoContent());

        for (String way : new String[] {"GET", "POST"}) {
            String more = way.equals("GET") ? "" : "/use";
            calls.api(guest, way, "/api/invites/" + ended + more, null).andExpect(status().isGone())
                    .andExpect(jsonPath("$.detail").value(containsString("ended")));
            calls.api(guest, way, "/api/invites/" + revoked + more, null).andExpect(status().isGone())
                    .andExpect(jsonPath("$.detail").value(containsString("revoked")));
            calls.api(guest, way, "/api/invites/00000000" + more, null).andExpect(status().isNotFound());
        }
        calls.get(ana, "/" + room + "/invites").andExpect(jsonPath("$[*].state", contains("REVOKED", "ENDED")));
        calls.get(guest, "").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void whoIsInTheRoomDoesntSpendIt() throws Exception {
        String invite = calls.invite(ana, room, "DAY");

        calls.api(caio, "GET", "/api/invites/" + invite, null).andExpect(jsonPath("$.room").value(room));
        use(caio, invite).andExpect(status().isConflict());

        use(guest, invite).andExpect(status().isOk());
    }

    @Test
    void onlyTheOwnerAndModeratorsTouchThem() throws Exception {
        String invite = calls.invite(ana, room, "DAY");
        for (User other : new User[] {caio, guest}) {
            var refused = other == caio ? status().isForbidden() : status().isNotFound();
            calls.get(other, "/" + room + "/invites").andExpect(refused);
            calls.post(other, "/" + room + "/invites", "{\"lasts\":\"DAY\"}").andExpect(refused);
            calls.revoke(other, room, invite).andExpect(refused);
        }
        String another = calls.room(guest, "Outra");
        calls.revoke(guest, another, invite).andExpect(status().isNotFound());
        calls.post(ana, "/" + room + "/invites", "{}").andExpect(status().isBadRequest());
        calls.post(ana, "/" + room + "/invites", "{\"lasts\":\"YEAR\"}").andExpect(status().isBadRequest());
    }

    @Test
    void whoNoLongerLooksAfterTheRoomCantComeBackWithTheirOwn() throws Exception {
        String asModerator = calls.invite(bia, room, "WEEK");
        calls.put(ana, "/" + room + "/members/" + bia.getCode(), "{\"role\":\"MEMBER\"}").andExpect(status().isOk());
        use(guest, asModerator).andExpect(status().isGone());

        calls.put(ana, "/" + room + "/members/" + bia.getCode(), "{\"role\":\"MODERATOR\"}");
        String again = calls.invite(bia, room, "WEEK");
        String anas = calls.invite(ana, room, "WEEK");
        calls.delete(ana, "/" + room + "/members/" + bia.getCode()).andExpect(status().isOk());
        use(bia, again).andExpect(status().isGone());
        use(guest, anas).andExpect(status().isOk());
    }

    @Test
    void anothersInviteShowsNoCodeSoNobodyKeepsAWayBack() throws Exception {
        String anas = calls.invite(ana, room, "WEEK");
        String bias = calls.invite(bia, room, "WEEK");

        calls.get(bia, "/" + room + "/invites").andExpect(jsonPath("$[0].code").value(bias))
                .andExpect(jsonPath("$[1].code").isEmpty()).andExpect(jsonPath("$[1].id").isNotEmpty());
        calls.revoke(bia, room, anas).andExpect(status().isNoContent());
        use(guest, anas).andExpect(status().isGone());
    }

    @Test
    void whoLeavesTakesTheirInvitesButOnesThatEndedStayEnded() throws Exception {
        String ended = calls.invite(bia, room, "HOUR");
        saved.flush();
        db.update("update room_invites set ends_at = now() - interval '1 minute' where code = ?", ended);
        saved.clear();
        String open = calls.invite(bia, room, "HOUR");
        calls.post(bia, "/" + room + "/leave", null).andExpect(status().isNoContent());

        use(guest, open).andExpect(jsonPath("$.detail").value(containsString("revoked")));
        use(guest, ended).andExpect(jsonPath("$.detail").value(containsString("ended")));
    }

    @Test
    void theyLastWhatWasChosen() throws Exception {
        for (String lasts : new String[] {"HOUR", "DAY", "WEEK"}) {
            calls.invite(ana, room, lasts);
        }
        saved.flush();
        assertThat(db.queryForList("select (extract(epoch from ends_at - made_at) / 3600)::int from room_invites "
                + "order by ends_at - made_at", Integer.class)).containsExactly(1, 24, 168);
    }

    @Test
    void aHandedOverRoomKeepsTheInvitesOfWhoIsNowAModerator() throws Exception {
        String invite = calls.invite(ana, room, "DAY");
        calls.post(ana, "/" + room + "/owner", "{\"code\":\"" + bia.getCode() + "\"}").andExpect(status().isOk());

        use(guest, invite).andExpect(status().isOk());
    }

    @Test
    void itsPictureShowsOnlyWhileItCanBeUsed() throws Exception {
        calls.picture(ana, room, TestImages.png(64, 64, false), 0, 0, 64, 64);
        String invite = calls.invite(ana, room, "DAY");
        User stranger = people.stranger("Nina");

        calls.api(stranger, "GET", "/api/invites/" + invite, null)
                .andExpect(jsonPath("$.picture").value(containsString("/api/invites/" + invite + "/picture?v=")));
        calls.api(stranger, "GET", "/api/invites/" + invite + "/picture", null).andExpect(status().isOk());
        calls.get(stranger, "/" + room + "/picture").andExpect(status().isForbidden());
        use(stranger, invite).andExpect(status().isForbidden());

        calls.revoke(ana, room, invite);
        calls.api(stranger, "GET", "/api/invites/" + invite + "/picture", null).andExpect(status().isGone());
    }

    @Test
    void whoTriesManyCodesWaitsAndTheOthersDont() throws Exception {
        String invite = calls.invite(ana, room, "DAY");
        for (int i = 0; i < CodeTries.WRONG; i++) {
            from("1.1.1.1", guest, "0000000" + i).andExpect(status().isNotFound());
        }

        from("2.2.2.2", guest, invite).andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        from("1.1.1.1", people.member("Leo"), invite).andExpect(status().isTooManyRequests());
        // The other doors count together with this one.
        use(guest, invite).andExpect(status().isTooManyRequests());
        calls.api(guest, "GET", "/api/doors/" + room, null).andExpect(status().isTooManyRequests());
        from("2.2.2.2", people.member("Rui"), invite).andExpect(status().isOk());
    }

    @Test
    void codesThatExistDontCount() throws Exception {
        String invite = calls.invite(ana, room, "DAY");
        for (int i = 0; i < CodeTries.WRONG + 5; i++) {
            from("3.3.3.3", guest, invite).andExpect(status().isOk());
        }
    }

    @Test
    void thoseThatEndedLongAgoAreForgottenAndTheUsedOnesStay() throws Exception {
        String old = calls.invite(ana, room, "DAY");
        String used = calls.invite(ana, room, "DAY");
        use(guest, used);
        saved.flush();
        db.update("update room_invites set ends_at = now() - interval '31 days' where code in (?, ?)", old, used);
        saved.clear();

        String now = calls.invite(ana, room, "DAY");

        calls.get(ana, "/" + room + "/invites").andExpect(jsonPath("$[*].code", contains(now, used)));
    }

    private org.springframework.test.web.servlet.ResultActions use(User who, String invite) throws Exception {
        return calls.api(who, "POST", "/api/invites/" + invite + "/use", null);
    }

    private org.springframework.test.web.servlet.ResultActions from(String address, User who, String invite)
            throws Exception {
        return calls.from(address, who, "/api/invites/" + invite);
    }
}
