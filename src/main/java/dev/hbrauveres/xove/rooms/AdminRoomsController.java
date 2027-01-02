package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.user.NameRules;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Every room, for Xovê's admins, in it or not (workspace #452). Under /api/admin, so only theirs (see SecurityConfig). */
@RestController
@RequestMapping("/api/admin/rooms")
public class AdminRoomsController {

    private final AdminRooms rooms;
    private final CurrentUser currentUser;

    AdminRoomsController(AdminRooms rooms, CurrentUser currentUser) {
        this.rooms = rooms;
        this.currentUser = currentUser;
    }

    record NewRestriction(
            @Schema(description = "sharing: nobody shares; people: nobody new comes in; closed: nobody is in it")
            Restriction.Kind kind,
            @Schema(description = "From 1 minute to 1 year ahead; null for until it's lifted") Instant until,
            @Schema(description = "1 to 200 characters: the room's members see it") String reason) {
    }

    record NextOwner(@Schema(description = "The code of who the list says comes next") String to) {
    }

    record Counted(int count) {
    }

    @Operation(summary = "Every room, the newest first",
            description = "Admins. How many people and streams are in each now, never who or what. next is who would own it without its owner.")
    @ApiResponse(responseCode = "200", description = "OK")
    @GetMapping
    public List<AdminRooms.AdminRoomView> all(@AuthenticationPrincipal OidcUser google) {
        return rooms.all(currentUser.member(google));
    }

    @Operation(summary = "Any room's picture", description = "Admins. Cached for good: a new picture has a new address.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "None, or no such room")
    @GetMapping("/{room}/picture")
    public ResponseEntity<byte[]> adminPicture(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return RoomsController.served(rooms.pictureOf(currentUser.member(google), room));
    }

    @Operation(summary = "Restrict a room, now: no sharing, no new people, or closed",
            description = "Admins. One at a time: it replaces the one that's there. The room's members are told, with the reason.")
    @ApiResponse(responseCode = "204", description = "Restricted")
    @ApiResponse(responseCode = "400", description = "An unknown kind")
    @ApiResponse(responseCode = "404", description = "No such room")
    @ApiResponse(responseCode = "422", description = "No kind or no reason, or a time or a reason that can't be; the detail says which")
    @PutMapping("/{room}/restriction")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restrict(@AuthenticationPrincipal OidcUser google, @PathVariable String room,
                         @RequestBody NewRestriction restriction) {
        rooms.restrict(currentUser.member(google), room, restriction.kind(), restriction.until(), restriction.reason());
    }

    @Operation(summary = "Lift a room's restriction; none there is fine", description = "Admins.")
    @ApiResponse(responseCode = "204", description = "Lifted")
    @ApiResponse(responseCode = "404", description = "No such room")
    @DeleteMapping("/{room}/restriction")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void lift(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        rooms.lift(currentUser.member(google), room);
    }

    @Operation(summary = "Hand a room over to who comes next in it",
            description = "Admins. The moderator who has been in it the longest, or else the member; its owner becomes a "
                    + "member, and their invites are revoked. Everyone in it is told that an admin did it, never who.")
    @ApiResponse(responseCode = "204", description = "Handed over")
    @ApiResponse(responseCode = "404", description = "No such room")
    @ApiResponse(responseCode = "409", description = "Someone else comes next by now, or nobody: read the list again")
    @PostMapping("/{room}/transfer")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void transfer(@AuthenticationPrincipal OidcUser google, @PathVariable String room, @RequestBody NextOwner next) {
        rooms.transfer(currentUser.member(google), room, next.to());
    }

    @Operation(summary = "Delete any room, with everything in it",
            description = "Admins. As its owner does; everyone in it is told that an admin did it, never who.")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @ApiResponse(responseCode = "404", description = "No such room")
    @DeleteMapping("/{room}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAnyRoom(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        rooms.delete(currentUser.member(google), room);
    }

    @Operation(summary = "Stop every stream in a room; people may share again",
            description = "Admins. Everyone's but the admin's own. Answers how many ended.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "No such room")
    @PostMapping("/{room}/streams/stop")
    public Counted stopEveryStream(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return new Counted(rooms.stopStreams(currentUser.member(google), room));
    }

    @Operation(summary = "Put everyone out of a room; they may come back",
            description = "Admins. Everyone in it or in its queue but the admin. Answers how many that was.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "No such room")
    @PostMapping("/{room}/disconnect")
    public Counted disconnectEveryone(@AuthenticationPrincipal OidcUser google, @PathVariable String room) {
        return new Counted(rooms.disconnect(currentUser.member(google), room));
    }

    @ExceptionHandler(NameRules.RuleBroken.class)
    ProblemDetail ruleBroken(NameRules.RuleBroken ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, ex.getMessage());
    }
}
