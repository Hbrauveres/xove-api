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
import java.util.List;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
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
    private final SearchLimit searchLimit;

    public ProfileController(ProfileService profiles, CurrentUser currentUser, UserService userService, Clock clock,
                             SearchLimit searchLimit) {
        this.searchLimit = searchLimit;
        this.profiles = profiles;
        this.currentUser = currentUser;
        this.userService = userService;
        this.clock = clock;
    }

    @Operation(summary = "Find members by a whole code or by name (from 2 characters), 20 at most",
            description = "Members. At most 30 searches a minute.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "429", description = "Over 30 searches a minute; retryAt says when")
    @GetMapping("/api/people")
    public java.util.List<PersonResult> search(@AuthenticationPrincipal OidcUser google,
                                               @RequestParam(name = "q", defaultValue = "") String q) {
        User me = currentUser.member(google);
        searchLimit.take(me.getCode()).ifPresent(retryAt -> {
            long seconds = Math.max(1, Duration.between(clock.instant(), retryAt).toSeconds());
            throw new TooManySearches(retryAt, "Too many searches. Try again in " + seconds + " s.");
        });
        return profiles.search(q);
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

    @Operation(summary = "Save everything that changed in my profile at once, or nothing",
            description = "Members. What's left out of profile stays as it is; an empty about or list of accounts removes "
                    + "it. picture and banner are each a new file (the part of the same name, PNG or JPEG, up to 5 MB) "
                    + "with its crop, one of my originals with its crop, or remove. bannerLook counts after banner. "
                    + "Refused, field says where: name, about, accounts, picture, banner or bannerLook.")
    @ApiResponse(responseCode = "200", description = "All of it is saved")
    @ApiResponse(responseCode = "400", description = "A crop, a banner's look, or a picture or banner sent in more than one way")
    @ApiResponse(responseCode = "404", description = "Not one of my originals")
    @ApiResponse(responseCode = "413", description = "A file over 5 MB, or too large in pixels")
    @ApiResponse(responseCode = "415", description = "Not a PNG or JPEG image")
    @ApiResponse(responseCode = "422", description = "A rule broken; the detail says which")
    @ApiResponse(responseCode = "429", description = "A 4th rename within 30 minutes; retryAt says when")
    @PatchMapping(path = "/api/me/profile", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public MyProfileView saveAll(@AuthenticationPrincipal OidcUser google, @RequestPart("profile") ProfileChange profile,
                                 @RequestPart(name = "picture", required = false) MultipartFile picture,
                                 @RequestPart(name = "banner", required = false) MultipartFile banner) throws IOException {
        User me = currentUser.member(google);
        return profiles.saveAll(me, profile, picture == null ? null : picture.getBytes(),
                banner == null ? null : banner.getBytes());
    }

    @Operation(summary = "Set up my profile: the first name, free, once", description = "Members.")
    @ApiResponse(responseCode = "204", description = "Done")
    @ApiResponse(responseCode = "409", description = "Already set up")
    @ApiResponse(responseCode = "422", description = "A rule broken; the detail says which")
    @PostMapping("/api/me/set-up")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setUp(@AuthenticationPrincipal OidcUser google, @RequestBody SetUpRequest request) {
        profiles.setUp(currentUser.member(google), request.name());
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

    @Operation(summary = "What my banner shows (the picture or the colours), and its colours",
            description = "Members. Colours sent are kept; without them, the kept ones stay.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "A rule broken; the detail says which. Nothing changes")
    @PutMapping("/api/me/banner-look")
    public MyProfileView saveBannerLook(@AuthenticationPrincipal OidcUser google, @RequestBody BannerLook look) {
        return profiles.saveBannerLook(currentUser.member(google), look);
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

    @Operation(summary = "Upload my picture or banner, PNG or JPEG, up to 5 MB",
            description = "Members. With a crop (x, y, w, h, in the photo's pixels as a browser shows it, upright: "
                    + "a square for the picture, 3 : 1 for the banner), a photo of any size is kept as an original "
                    + "and the image is cut from it; the original may be kept smaller (over 24 megapixels), so "
                    + "the list gives its size and crop in its own pixels. Without a crop, the file must already "
                    + "be 512 × 512 or 1500 × 500.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "A crop that's partial, outside the photo, the wrong shape or under 64 px")
    @ApiResponse(responseCode = "413", description = "Over 5 MB, or too large in pixels")
    @ApiResponse(responseCode = "415", description = "Not a PNG or JPEG image")
    @ApiResponse(responseCode = "422", description = "Without a crop, not the size the page crops to")
    @PutMapping(path = "/api/me/{kind:picture|banner}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public MyProfileView upload(@AuthenticationPrincipal OidcUser google, @PathVariable String kind,
                                @RequestParam("file") MultipartFile file,
                                @RequestParam(required = false) Integer x, @RequestParam(required = false) Integer y,
                                @RequestParam(required = false) Integer w, @RequestParam(required = false) Integer h)
            throws IOException {
        User me = currentUser.member(google);
        if (file.getSize() > ImageCheck.MAX_BYTES) {
            throw new ImageCheck.Refused("tooBig", "An image can be up to 5 MB.");
        }
        return profiles.upload(me, kindOf(kind), file.getBytes(), cropOf(x, y, w, h));
    }

    @Operation(summary = "My recent pictures or banners", description = "Members, their own only. Newest first, "
            + "at most six: each photo's size, its last crop, whether today's image was cut from it, and the "
            + "addresses of the photo and its last cut.")
    @GetMapping("/api/me/{kind:picture|banner}/recent")
    public List<RecentImage> recent(@AuthenticationPrincipal OidcUser google, @PathVariable String kind) {
        return profiles.recent(currentUser.member(google), kindOf(kind));
    }

    @Operation(summary = "One of my originals", description = "Members, their own only; anyone else's is 404. "
            + "Cached for good: an original never changes.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "Not one of mine")
    @GetMapping("/api/me/{kind:picture|banner}/originals/{code}")
    public ResponseEntity<byte[]> original(@AuthenticationPrincipal OidcUser google, @PathVariable String kind,
                                           @PathVariable String code) {
        ProfileOriginal original = profiles.originalOf(currentUser.member(google), kindOf(kind), code);
        return privateImage(original.getContentType(), original.getBytes());
    }

    @Operation(summary = "The last cut of one of my originals", description = "Members, their own only; "
            + "for the small copies in Recent. Cached for good: a new cut has a new address.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "Not one of mine")
    @GetMapping("/api/me/{kind:picture|banner}/originals/{code}/cut")
    public ResponseEntity<byte[]> cut(@AuthenticationPrincipal OidcUser google, @PathVariable String kind,
                                      @PathVariable String code) {
        ProfileOriginal original = profiles.originalOf(currentUser.member(google), kindOf(kind), code);
        return privateImage(original.getCutType(), original.getCut());
    }

    @Operation(summary = "Cut my picture or banner from one of my originals",
            description = "Members. Adjusting today's image, or using a recent one again: the image is cut "
                    + "from that original at that crop (in the original's pixels, as the list gives its size), "
                    + "gets a new address, and the original moves first.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "400", description = "A crop outside the photo, the wrong shape or under 64 px")
    @ApiResponse(responseCode = "404", description = "Not one of mine")
    @PutMapping("/api/me/{kind:picture|banner}/crop")
    public MyProfileView crop(@AuthenticationPrincipal OidcUser google, @PathVariable String kind,
                              @RequestBody CropRequest request) {
        if (request.original() == null) {
            throw new ImageCrop.Refused("Say which image to cut from.");
        }
        return profiles.cutFrom(currentUser.member(google), kindOf(kind), request.original(),
                new ImageCrop(request.x(), request.y(), request.w(), request.h()));
    }

    @Operation(summary = "Forget one of my originals", description = "Members, their own only. Deleted for good.")
    @ApiResponse(responseCode = "204", description = "Forgotten")
    @ApiResponse(responseCode = "404", description = "Not one of mine")
    @ApiResponse(responseCode = "409", description = "Today's image is cut from it: remove that first")
    @DeleteMapping("/api/me/{kind:picture|banner}/originals/{code}")
    public ResponseEntity<Void> forget(@AuthenticationPrincipal OidcUser google, @PathVariable String kind,
                                       @PathVariable String code) {
        profiles.forget(currentUser.member(google), kindOf(kind), code);
        return ResponseEntity.noContent().build();
    }

    /** Which original (its code), and where to cut it, in its pixels. */
    public record CropRequest(String original, int x, int y, int w, int h) {
    }

    private static ImageCrop cropOf(Integer x, Integer y, Integer w, Integer h) {
        if (x == null && y == null && w == null && h == null) {
            return null;
        }
        if (x == null || y == null || w == null || h == null) {
            throw new ImageCrop.Refused("A crop needs x, y, w and h.");
        }
        return new ImageCrop(x, y, w, h);
    }

    private static ResponseEntity<byte[]> privateImage(String contentType, byte[] bytes) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .body(bytes);
    }

    @Operation(summary = "Remove my picture or banner", description = "Members.")
    @DeleteMapping("/api/me/{kind:picture|banner}")
    public MyProfileView removeImage(@AuthenticationPrincipal OidcUser google, @PathVariable String kind) {
        return profiles.remove(currentUser.member(google), kindOf(kind));
    }

    private static ImageKind kindOf(String kind) {
        return "banner".equals(kind) ? ImageKind.BANNER : ImageKind.PICTURE;
    }

    /** As each is refused on its own, and where. */
    @ExceptionHandler(FieldRefused.class)
    ResponseEntity<ProblemDetail> fieldRefused(FieldRefused ex) {
        ResponseEntity<ProblemDetail> answer = switch (ex.getCause()) {
            case NameLimitException why -> tooManyRenames(why);
            case NameRules.RuleBroken why -> ResponseEntity.of(ruleBroken(why)).build();
            case BannerCheck.Refused why -> ResponseEntity.of(bannerRefused(why)).build();
            case ImageCheck.Refused why -> ResponseEntity.of(ImageProblems.imageRefused(why)).build();
            case ImageCrop.Refused why -> ResponseEntity.of(ImageProblems.cropRefused(why)).build();
            case ResponseStatusException why -> ResponseEntity.of(why.getBody()).build();
            // Nothing of theirs: the API's own trouble, as anywhere.
            case RuntimeException why -> throw why;
            default -> throw ex;
        };
        answer.getBody().setProperty("field", ex.field());
        return answer;
    }

    @ExceptionHandler(BannerCheck.Refused.class)
    ProblemDetail bannerRefused(BannerCheck.Refused ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(NameRules.RuleBroken.class)
    ProblemDetail ruleBroken(NameRules.RuleBroken ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, ex.getMessage());
    }

    @ExceptionHandler(TooManySearches.class)
    ResponseEntity<ProblemDetail> tooManySearches(TooManySearches ex) {
        return tooMany(ex.getMessage(), ex.retryAt);
    }

    /** Over the search limit; {@code retryAt} is when the oldest search of the minute leaves it. */
    static final class TooManySearches extends RuntimeException {
        final java.time.Instant retryAt;

        TooManySearches(java.time.Instant retryAt, String message) {
            super(message);
            this.retryAt = retryAt;
        }
    }

    @ExceptionHandler(NameLimitException.class)
    ResponseEntity<ProblemDetail> tooManyRenames(NameLimitException ex) {
        return tooMany(ex.getMessage(), ex.retryAt());
    }

    private ResponseEntity<ProblemDetail> tooMany(String message, java.time.Instant retryAt) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, message);
        problem.setProperty("retryAt", retryAt);
        long seconds = Math.max(1, Duration.between(clock.instant(), retryAt).toSeconds());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds)).body(problem);
    }
}
