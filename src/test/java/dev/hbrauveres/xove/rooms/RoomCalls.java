package dev.hbrauveres.xove.rooms;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.jayway.jsonpath.JsonPath;
import dev.hbrauveres.xove.user.User;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** The rooms' addresses, called as someone. */
@TestComponent
public class RoomCalls {

    private final MockMvc mvc;
    private final JdbcTemplate db;

    RoomCalls(WebApplicationContext context, JdbcTemplate db) {
        this.db = db;
        this.mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    public ResultActions get(User me, String path) throws Exception {
        return send(me, "GET", path, null);
    }

    public ResultActions signedOut(String path) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get("/api/rooms" + path));
    }

    public ResultActions put(User me, String path, String body) throws Exception {
        return send(me, "PUT", path, body);
    }

    public ResultActions post(User me, String path, String body) throws Exception {
        return send(me, "POST", path, body);
    }

    /** With what the app says of it ({@code Move}). */
    public ResultActions post(User me, String path, String body, String move) throws Exception {
        var call = MockMvcRequestBuilders.post("/api/rooms" + path).with(as(me)).with(csrf()).header("X-Xove-Move", move);
        return mvc.perform(body == null ? call : call.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    public ResultActions delete(User me, String path) throws Exception {
        return send(me, "DELETE", path, null);
    }

    public ResultActions send(User me, String method, String path, String body) throws Exception {
        return api(me, method, "/api/rooms" + path, body);
    }

    /** Any other address. */
    public ResultActions api(User me, String method, String path, String body) throws Exception {
        var call = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), path)
                .with(as(me)).with(csrf());
        return mvc.perform(body == null ? call : call.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** Under /api/admin, with the role a session of Xovê's admins carries: whether they're one still is the API's to check. */
    public ResultActions admin(User me, String method, String path, String body) throws Exception {
        var call = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), "/api/admin" + path)
                .with(oidcLogin().idToken(t -> t.subject(me.getGoogleSubject()))
                        .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN")))
                .with(csrf());
        return mvc.perform(body == null ? call : call.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** As Cloudflare passes it on: from this address. */
    public ResultActions from(String address, User me, String path) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(path).with(as(me)).header("CF-Connecting-IP", address));
    }

    public ResultActions picture(User me, String room, byte[] photo, int x, int y, int w, int h) throws Exception {
        MockMultipartHttpServletRequestBuilder call = MockMvcRequestBuilders.multipart("/api/rooms/" + room + "/picture");
        call.file("file", photo).with(request -> {
            request.setMethod("PUT");
            return request;
        });
        return mvc.perform(call.param("x", "" + x).param("y", "" + y).param("w", "" + w).param("h", "" + h)
                .with(as(me)).with(csrf()));
    }

    /** A small picture of my live stream. */
    public ResultActions still(User me, String room, String kind, byte[] jpeg) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.put("/api/rooms/" + room + "/streams/" + kind + "/still")
                .contentType(MediaType.IMAGE_JPEG).content(jpeg).with(as(me)).with(csrf()));
    }

    /** As an app that has the picture with this tag. */
    public ResultActions withTag(User me, String path, String tag) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get("/api/rooms" + path).header("If-None-Match", tag).with(as(me)));
    }

    /** A room of {@code owner}'s; its code. */
    public String room(User owner, String name) throws Exception {
        String answer = post(owner, "", "{\"name\":\"" + name + "\"}").andReturn().getResponse().getContentAsString();
        return JsonPath.read(answer, "$.code");
    }

    /** An invite of {@code by}'s to the room; its code. */
    public String invite(User by, String room, String lasts) throws Exception {
        String answer = post(by, "/" + room + "/invites", "{\"lasts\":\"" + lasts + "\"}")
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(answer, "$.code");
    }

    /** By its id, which its list gives to everyone who looks after the room. */
    public ResultActions revoke(User who, String room, String invite) throws Exception {
        String id = db.queryForObject("select id::text from room_invites where code = ?", String.class, invite);
        return delete(who, "/" + room + "/invites/" + id);
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor as(User me) {
        return oidcLogin().idToken(t -> t.subject(me.getGoogleSubject()));
    }
}
