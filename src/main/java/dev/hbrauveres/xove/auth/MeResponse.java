package dev.hbrauveres.xove.auth;

import dev.hbrauveres.xove.profile.BannerColours;
import dev.hbrauveres.xove.profile.MyBanner;
import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserStatus;

/**
 * Who's signed in: their own email and code, and their picture's address (null: the initial);
 * their banner, as a profile sends it; {@code confirm}: "Is this you?" comes before going in
 * (workspace spec 0295); and {@code setUp}: a member still has "Set up your profile" to do (spec 0296).
 */
public record MeResponse(String email, String name, String code, String picture, UserStatus status, boolean admin,
                         String banner, BannerColours bannerColours, String bannerShows, boolean bannerPixels, boolean confirm,
                         boolean setUp) {

    public static MeResponse from(User user, boolean admin, boolean confirm) {
        MyBanner banner = MyBanner.of(user);
        return new MeResponse(user.getEmail(), user.getName(), user.getCode(),
                ImageAddress.of(user.getCode(), "picture", user.getPictureVersion()), user.getStatus(), admin,
                banner.banner(), banner.bannerColours(), banner.bannerShows(), banner.bannerPixels(), confirm,
                user.getStatus() == UserStatus.MEMBER && !user.isSetUp());
    }
}
