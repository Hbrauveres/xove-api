package dev.hbrauveres.xove.profile;

import java.time.Instant;

/** Your own profile, with how many renames are left now and, when none, from when one is. */
public record MyProfileView(ProfileView profile, int nameChangesLeft, Instant nextNameChangeAt) {
}
