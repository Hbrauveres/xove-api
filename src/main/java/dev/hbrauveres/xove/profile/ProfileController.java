package dev.hbrauveres.xove.profile;

import dev.hbrauveres.xove.auth.CurrentUser;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Clock;
import java.time.Duration;
import java.io.IOException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** Members' profiles: anyone's to read, your own to change. Members only. */
@RestController
public class ProfileController {

    private final ProfileService profiles;
    private final CurrentUser currentUser;
    private final UserService userService;
    private final Clock clock;

    public ProfileController(ProfileService profiles, CurrentUser currentUser, UserService userService, Clock clock) {
        this.profiles = profiles;
        this.currentUser = currentUser;
        this.userService = userService;
        this.clock = clock;
    }

    @Operation(summary = "A member's profile, by their code (any case, hyphen or not)",
            description = "Members. Admins also get the names a person hid.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "No one has this code")
    @GetMapping("/api/people/{code}")
    public ProfileView profile(@AuthenticationPrincipal OidcUser google, @PathVariable String code) {
        User me = currentUser.member(google);
        return profiles.profileOf(code, userService.isAdmin(me));
    }

    @Operation(summary = "My profile, with the renames I have left", description = "Members.")
    @GetMapping("/api/me/profile")
    public MyProfileView mine(@AuthenticationPrincipal OidcUser google) {
        return profiles.mine(currentUser.member(google));
    }

    @Operation(summary = "Save my name, About and accounts", description = "Members.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "422", description = "A rule broken; the detail says which")
    @ApiResponse(responseCode = "429", description = "A 4th rename within 30 minutes; retryAt says when")
    @PutMapping("/api/me/profile")
    public MyProfileView save(@AuthenticationPrincipal OidcUser google, @RequestBody ProfileUpdate update) {
        return profiles.save(currentUser.member(google), update);
    }

    @Operation(summary = "Hide one of my previous names from everyone but admins", description = "Members.")
    @PostMapping("/api/me/previous-names/hide")
    public MyProfileView hide(@AuthenticationPrincipal OidcUser google, @RequestBody HideNameRequest request) {
        return profiles.hide(currentUser.member(google), request.name());
    }

    @Operation(summary = "Hide all my previous names from everyone but admins", description = "Members.")
    @PostMapping("/api/me/previous-names/hide-all")
    public MyProfileView hideAll(@AuthenticationPrincipal OidcUser google) {
        return profiles.hideAll(currentUser.member(google));
    }

    @Operation(summary = "A member's picture or banner", description = "Members. Cached for good: a new image has a new address.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "None")
    @GetMapping("/api/people/{code}/{kind:picture|banner}")
    public ResponseEntity<byte[]> image(@AuthenticationPrincipal OidcUser google, @PathVariable String code,
                                        @PathVariable String kind) {
        currentUser.member(google);
        ProfileImage image = profiles.imageOf(code, kindOf(kind))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No image"));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.getContentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .body(image.getBytes());
    }

    @Operation(summary = "Upload my picture (512 × 512) or banner (1500 × 500), PNG or JPEG", description = "Members.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "413", description = "Over 5 MB")
    @ApiResponse(responseCode = "415", description = "Not a PNG or JPEG image")
    @ApiResponse(responseCode = "422", description = "Not the size the page crops to")
    @PutMapping(path = "/api/me/{kind:picture|banner}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public MyProfileView upload(@AuthenticationPrincipal OidcUser google, @PathVariable String kind,
                                @RequestParam("file") MultipartFile file) throws IOException {
        User me = currentUser.member(google);
        if (file.getSize() > ImageCheck.MAX_BYTES) {
            throw new ImageCheck.Refused("tooBig", "An image can be up to 5 MB.");
        }
        return profiles.upload(me, kindOf(kind), file.getBytes());
    }

    @Operation(summary = "Remove my picture or banner", description = "Members.")
    @DeleteMapping("/api/me/{kind:picture|banner}")
    public MyProfileView removeImage(@AuthenticationPrincipal OidcUser google, @PathVariable String kind) {
        return profiles.remove(currentUser.member(google), kindOf(kind));
    }

    private static ImageKind kindOf(String kind) {
        return "banner".equals(kind) ? ImageKind.BANNER : ImageKind.PICTURE;
    }

    @ExceptionHandler(ImageCheck.Refused.class)
    ProblemDetail imageRefused(ImageCheck.Refused ex) {
        HttpStatus status = switch (ex.reason) {
            case "tooBig" -> HttpStatus.CONTENT_TOO_LARGE;
            case "notAnImage" -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            default -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
        return ProblemDetail.forStatusAndDetail(status, ex.getMessage());
    }

    @ExceptionHandler(NameRules.RuleBroken.class)
    ProblemDetail ruleBroken(NameRules.RuleBroken ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, ex.getMessage());
    }

    @ExceptionHandler(NameLimitException.class)
    ResponseEntity<ProblemDetail> tooManyRenames(NameLimitException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
        problem.setProperty("retryAt", ex.retryAt());
        long seconds = Math.max(1, Duration.between(clock.instant(), ex.retryAt()).toSeconds());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds)).body(problem);
    }
}
