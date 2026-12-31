package dev.hbrauveres.xove.inside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

/** What an app says of its request, as it's written. */
class MoveTest {

    @Test
    void itIsReadAsItWasWrittenAndIsOptional() {
        assertThat(Move.read("aB3_-x9Q 12 1767124800000")).isEqualTo(new Move("aB3_-x9Q", 12, 1_767_124_800_000L));
        assertThat(Move.read(null)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "app-0001", "app-0001 1", "short 1 0", "app-0001 -1 0", "app-0001 1 0 ", "app 0001 1 0",
            "app-0001 1 9999999999999999999", "0123456789012345678901234567890123456789abcd 1 0", "áéíóúàèì 1 0"})
    void whatIsntWrittenLikeOneIsRefused(String written) {
        assertThatThrownBy(() -> Move.read(written)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("400");
    }
}
