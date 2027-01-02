package dev.hbrauveres.xove.profile;

import java.util.List;

/**
 * What I change of my profile, saved all at once or not at all (workspace #436). What's null stays as it is.
 *
 * @param about      empty for none
 * @param accounts   the whole list, in its order
 * @param bannerLook counts after {@code banner}
 */
public record ProfileChange(String name, String about, List<AccountView> accounts, Image picture, Image banner,
                            BannerLook bannerLook) {

    /**
     * A picture or a banner: cut at {@code crop} from the file sent with it, or from {@code original}, one of my
     * photos; or none any more.
     */
    public record Image(String original, ImageCrop crop, Boolean remove) {
    }
}
