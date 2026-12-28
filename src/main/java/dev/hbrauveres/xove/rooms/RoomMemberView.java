package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.user.ImageAddress;
import java.time.Instant;

/** Someone in a room, as its members see them. {@code since} is when they came into it for good. */
public record RoomMemberView(String code, String name, String picture, Role role, Instant since) {

    static RoomMemberView of(RoomMemberRepository.Row row) {
        return new RoomMemberView(row.code(), row.name(), ImageAddress.of(row.code(), "picture", row.pictureVersion()),
                row.role(), row.since());
    }
}
