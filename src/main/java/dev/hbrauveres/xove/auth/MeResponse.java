package dev.hbrauveres.xove.auth;

import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserStatus;

/** Who's signed in: their own email and code, and their picture's address (null: the initial). */
public record MeResponse(String email, String name, String code, String picture, UserStatus status, boolean admin) {

    public static MeResponse from(User user, boolean admin) {
        return new MeResponse(user.getEmail(), user.getName(), user.getCode(),
                ImageAddress.of(user.getCode(), "picture", user.getPictureVersion()), user.getStatus(), admin);
    }
}
