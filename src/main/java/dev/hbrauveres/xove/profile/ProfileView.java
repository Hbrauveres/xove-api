package dev.hbrauveres.xove.profile;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.util.List;

/**
 * A member's profile, as members see it. {@code picture} and {@code banner} are addresses, or
 * null for the initial on the person's hue. {@code banner} is the kept picture, shown unless
 * {@code bannerShows} is {@code colours}; {@code bannerColours} are the kept colours, or null; with
 * neither shown, the web app draws a banner from the person's code (workspace spec 0291).
 * {@code bannerPixels}: the desktop app shows the banner in pixels (spec 0447).
 * {@code joined}: the day the account was made (UTC).
 * {@code admin}: true for one of Xovê's admins; else it isn't there.
 * {@code founder}: true for someone who was on Xovê in its first month; else it isn't there.
 * {@code hiddenNames}: only for admins.
 */
public record ProfileView(String code, String name, List<String> previousNames, String about,
                          List<AccountView> accounts, String picture, String banner,
                          BannerColours bannerColours, String bannerShows, boolean bannerPixels, LocalDate joined,
                          @JsonInclude(JsonInclude.Include.NON_NULL) Boolean admin,
                          @JsonInclude(JsonInclude.Include.NON_NULL) Boolean founder,
                          @JsonInclude(JsonInclude.Include.NON_NULL) List<String> hiddenNames) {
}
