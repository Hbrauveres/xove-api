package dev.hbrauveres.xove.profile;

import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.User;

/** A person's banner as a profile sends it: the kept picture's address, the kept colours, which shows. */
public record MyBanner(String banner, BannerColours bannerColours, String bannerShows) {

    public static MyBanner of(User user) {
        return new MyBanner(ImageAddress.of(user.getCode(), "banner", user.getBannerVersion()),
                BannerColoursJson.read(user.getBannerColours()), user.getBannerShows());
    }
}
