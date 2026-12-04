package dev.hbrauveres.xove.profile;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * A member's profile, as members see it. {@code picture} and {@code banner} are addresses, or
 * null for the initial on the person's hue. {@code hiddenNames}: only for admins.
 */
public record ProfileView(String code, String name, List<String> previousNames, String about,
                          List<AccountView> accounts, String picture, String banner,
                          @JsonInclude(JsonInclude.Include.NON_NULL) List<String> hiddenNames) {
}
