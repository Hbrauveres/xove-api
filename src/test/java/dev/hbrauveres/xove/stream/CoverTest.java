package dev.hbrauveres.xove.stream;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** What counts as a stream's cover (workspace spec 0457). */
public class CoverTest {

    /** A cover all of one grey. */
    public static Cover of(int grey) {
        return Cover.read(grey(Cover.WIDE * Cover.TALL * 3, grey)).orElseThrow();
    }

    static String grey(int bytes, int grey) {
        byte[] all = new byte[bytes];
        Arrays.fill(all, (byte) grey);
        return Base64.getEncoder().encodeToString(all);
    }

    @Test
    void itIsThirtyTwoByEighteenColoursAndNothingElse() {
        assertThat(Cover.read(grey(1728, 9))).contains(new Cover(grey(1728, 9)));
        assertThat(Cover.read(grey(1727, 9))).isEmpty();
        assertThat(Cover.read(grey(1729, 9))).isEmpty();
        assertThat(Cover.read("")).isEmpty();
        assertThat(Cover.read(null)).isEmpty();
        assertThat(Cover.read("<".repeat(2304))).as("not base64").isEmpty();
    }
}
