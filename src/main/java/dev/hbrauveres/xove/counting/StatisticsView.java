package dev.hbrauveres.xove.counting;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * What someone did in the rooms people create, as those who share a room with them see it: only totals.
 *
 * @param achievements every one there is, earned or not, always in the same order
 */
public record StatisticsView(
        @Schema(description = "Live, with someone else watching") long streamedSeconds,
        long watchedSeconds,
        @Schema(description = "Times live that someone watched") long streams,
        long messages,
        List<Earnable> achievements) {

    /**
     * One of them. Whatever is time is in seconds.
     *
     * @param have     so far; it can pass the goal, and fall below it after it was earned
     * @param earnedAt only once it's earned, and then for good
     */
    public record Earnable(String what, long goal, long have,
                           @JsonInclude(JsonInclude.Include.NON_NULL) Instant earnedAt) {
    }
}
