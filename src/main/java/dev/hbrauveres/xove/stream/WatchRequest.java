package dev.hbrauveres.xove.stream;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * What's on someone's stage (spec 0104): a person's "screen" or "camera", or both null for an empty stage. In a
 * room people created, also what else plays there and how, only to count it (workspace #476).
 */
public record WatchRequest(
        @Schema(description = "Whose stream is on my stage; leave both out for an empty stage") String sharerCode,
        @Schema(allowableValues = {"screen", "camera"}) String kind,
        @Schema(description = "The other streams that play here, side by side, up to 20. Nobody is told") List<Also> also,
        @Schema(description = "The room is in full screen here. Nobody is told") Boolean fullScreen,
        @Schema(description = "The small picture is over another program. Nobody is told") Boolean over) {

    public record Also(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String sharerCode,
                       @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"screen", "camera"}) String kind) {
    }
}
