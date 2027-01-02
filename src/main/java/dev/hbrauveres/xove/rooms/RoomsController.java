package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.profile.ImageCrop;
import dev.hbrauveres.xove.profile.PictureCut;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The rooms people create (workspace spec 0169). Members of Xovê only; inside a room, by role
 * ({@link RoomAction}). To someone who isn't in a room, it doesn't exist: 404.
 */
@RestController
@RequestMapping("/api/rooms")
public class RoomsController {

    private final RoomService rooms;
    private final CurrentUser currentUser;

    public RoomsController(RoomService rooms, CurrentUser currentUser) {
        this.rooms = rooms;
        this.currentUser = currentUser;
    }

    /** Everyone may speak in a new room. */
    public record NewRoom(String name, Boolean asking) {
    }

    /** What isn't given isn't changed. An empty {@code description} removes it. */
    public record RoomChange(String name, Boolean asking, Voice voice, String description) {
    }

    public record Favorite(boolean on) {
    }

    /** {@code MODERATOR} or {@code MEMBER}. */
    public record RoleChange(Role role) {
    }

    /** Someone in the room, by their code. */
    public record NextOwner(String code) {
    }

    @Operation(summary = "The rooms I'm in, with my role in each", description = "Members.")
    @GetMapping
    public List<RoomView> mine(@AuthenticationPrincipal OidcUser google) {
        return rooms.mine(currentUser.member(google));
    }

    @Operation(summary = "Create a room: I'm its owner", description = "Members. The name has a person's name's rules.")
    @ApiResponse(responseCode = "201", description = "Created")
    @ApiResponse(responseCode = "422", description = "A rule broken; the detail says which")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RoomView create(@AuthenticationPrincipal OidcUser google, @RequestBody NewRoom room) {
        return rooms.create(currentUser.member(google), room.name(), Boolean.TRUE.equals(room.asking()));
    }

    @Operation(summary = "Change a room's name or description, whether people can ask to join, or who may speak in it",
            description = "Its owner and moderators; another name, only its owner. What's left out stays. voice counts at once: a microphone that's no longer allowed is cut. "
                    + "description is one line of up to 80 characters; an empty one removes it.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "An unknown voice")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it: nothing is saved")
    @ApiResponse(responseCode = "422", description = "A rule broken; the detail says which")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @PutMapping("/{room}")
    public RoomView change(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                           @RequestBody RoomChange change) {
        return rooms.change(currentUser.member(google), room, change.name(), change.description(), change.asking(),
                change.voice());
    }

    @Operation(summary = "Delete a room, with everything in it", description = "Its owner.")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @DeleteMapping("/{room}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        rooms.delete(currentUser.member(google), room);
    }

    @Operation(summary = "A room's picture",
            description = "Whoever is in the room. Cached for good: a new picture has a new address.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "None, or not a room of mine")
    @GetMapping("/{room}/picture")
    public ResponseEntity<byte[]> picture(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return served(rooms.pictureOf(currentUser.member(google), room));
    }

    static ResponseEntity<byte[]> served(RoomPicture picture) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(picture.getContentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .body(picture.getBytes());
    }

    @Operation(summary = "Give a room its picture, PNG or JPEG, up to 5 MB",
            description = "Its owner and moderators. Cut from the photo at the crop: a square of 64 pixels or more, in the photo's "
                    + "pixels, upright. The photo itself isn't kept.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "A crop outside the photo, the wrong shape or under 64 px")
    @ApiResponse(responseCode = "413", description = "Over 5 MB, or too large in pixels")
    @ApiResponse(responseCode = "415", description = "Not a PNG or JPEG image")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @PutMapping(path = "/{room}/picture", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public RoomView newPicture(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                               @RequestParam("file") MultipartFile file, @RequestParam int x, @RequestParam int y,
                               @RequestParam int w, @RequestParam int h) throws IOException {
        User me = currentUser.member(google);
        rooms.mayChange(me, room);
        return rooms.picture(me, room, PictureCut.from(file.getBytes(), new ImageCrop(x, y, w, h)));
    }

    @Operation(summary = "Remove a room's picture", description = "Its owner and moderators.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @DeleteMapping("/{room}/picture")
    public RoomView noPicture(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return rooms.noPicture(currentUser.member(google), room);
    }

    @Operation(summary = "Mark a room as my favorite, or not", description = "Whoever is in the room, for themselves only.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @PutMapping("/{room}/favorite")
    public RoomView favorite(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                             @RequestBody Favorite favorite) {
        return rooms.favorite(currentUser.member(google), room, favorite.on());
    }

    @Operation(summary = "Who is in a room, the longest first", description = "Whoever is in the room.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @GetMapping("/{room}/members")
    public List<RoomMemberView> members(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return rooms.members(currentUser.member(google), room);
    }

    @Operation(summary = "Make someone a moderator or a member", description = "The room's owner. Answers who is in it now.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "409", description = "Myself: hand the room over instead")
    @ApiResponse(responseCode = "400", description = "Not a role to give")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or they aren't in it")
    @PutMapping("/{room}/members/{person}")
    public List<RoomMemberView> give(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                                     @PathVariable String person, @RequestBody RoleChange change) {
        return rooms.give(currentUser.member(google), room, person, change.role());
    }

    @Operation(summary = "Take someone out of a room",
            description = "Its owner anyone, its moderators its members. Answers who is in it now.")
    @ApiResponse(responseCode = "403", description = "My role doesn't allow it on them")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "409", description = "Myself")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or they aren't in it")
    @DeleteMapping("/{room}/members/{person}")
    public List<RoomMemberView> remove(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                                       @PathVariable String person) {
        return rooms.remove(currentUser.member(google), room, person);
    }

    @Operation(summary = "Hand a room over to someone in it", description = "Its owner, who becomes a moderator.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "409", description = "Myself")
    @ApiResponse(responseCode = "404", description = "Not a room of mine, or they aren't in it")
    @PostMapping("/{room}/owner")
    public RoomView handOver(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                             @RequestBody NextOwner next) {
        return rooms.handOver(currentUser.member(google), room, next.code());
    }

    @Operation(summary = "Leave a room for good", description = "Moderators and members.")
    @ApiResponse(responseCode = "204", description = "Left")
    @ApiResponse(responseCode = "409", description = "I own it: hand it over or delete it first")
    @ApiResponse(responseCode = "404", description = "Not a room of mine")
    @PostMapping("/{room}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        rooms.leave(currentUser.member(google), room);
    }

    @ExceptionHandler(NameRules.RuleBroken.class)
    ProblemDetail ruleBroken(NameRules.RuleBroken ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, ex.getMessage());
    }
}
