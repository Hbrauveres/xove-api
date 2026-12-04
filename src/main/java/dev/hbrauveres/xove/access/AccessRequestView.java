package dev.hbrauveres.xove.access;

import java.time.Instant;

/** What the admin page shows for each pending request; {@code code} is the person's. */
public record AccessRequestView(String code, String email, String name, String avatarUrl,
                                String message, Instant createdAt) {

    static AccessRequestView from(AccessRequest request) {
        var user = request.getUser();
        return new AccessRequestView(user.getCode(), user.getEmail(), user.getName(),
                user.getAvatarUrl(), request.getMessage(), request.getCreatedAt());
    }
}
