package dev.hbrauveres.xove.profile;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.util.List;

/**
 * A member's profile, as members see it. {@code picture} and {@code banner} are addresses, or
 * null for the initial on the person's hue. {@code joined}: the day the account was made (UTC).
 * {@code hiddenNames}: only for admins.
 */
public record ProfileView(String code, String name, List<String> previousNames, String about,
                          List<AccountView> accounts, String picture, String banner, LocalDate joined,
                          @JsonInclude(JsonInclude.Include.NON_NULL) List<String> hiddenNames) {
}
