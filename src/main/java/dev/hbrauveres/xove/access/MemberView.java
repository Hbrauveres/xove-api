package dev.hbrauveres.xove.access;

import dev.hbrauveres.xove.user.User;

/** A member as the admin page shows them: their code (never the id), email and Google picture. */
public record MemberView(String code, String email, String name, String avatarUrl, boolean admin) {

    static MemberView from(User user, boolean admin) {
        return new MemberView(user.getCode(), user.getEmail(), user.getName(), user.getAvatarUrl(), admin);
    }
}
