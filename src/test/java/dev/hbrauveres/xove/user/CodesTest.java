package dev.hbrauveres.xove.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CodesTest {

    @Test
    void drawsEightCharactersWithoutILOOrU() {
        var codes = new Codes(new Random(1));

        for (int i = 0; i < 2_000; i++) {
            assertThat(codes.draw()).matches("[0-9A-HJKMNP-TV-Z]{8}");
        }
    }

    @Test
    void usesEveryLetterOfTheAlphabet() {
        var codes = new Codes(new Random(2));
        var seen = new HashSet<Character>();

        for (int i = 0; i < 500; i++) {
            codes.draw().chars().forEach(c -> seen.add((char) c));
        }

        assertThat(seen).hasSize(32);
    }

    @Test
    void readsACodeInAnyCaseWithOrWithoutTheHyphen() {
        assertThat(Codes.read("k7q4-m2xp")).contains("K7Q4M2XP");
        assertThat(Codes.read(" K7Q4M2XP ")).contains("K7Q4M2XP");
    }

    @Test
    void refusesPartsOfCodesAndLettersOutsideTheAlphabet() {
        assertThat(Codes.read("K7Q4")).isEmpty();
        assertThat(Codes.read("K7Q4-M2XO")).isEmpty();
        assertThat(Codes.read("K7Q4M2XPZ")).isEmpty();
        assertThat(Codes.read(null)).isEmpty();
    }

    @Test
    void writesACodeWithItsHyphen() {
        assertThat(Codes.written("K7Q4M2XP")).isEqualTo("K7Q4-M2XP");
    }

    @Test
    void aCodeSomeoneAlreadyHasIsDrawnAgain() {
        String taken = new Codes(new Random(3)).draw();
        // Only "is this code taken?" is asked: the first draw is.
        var users = (UserRepository) Proxy.newProxyInstance(UserRepository.class.getClassLoader(),
                new Class<?>[] {UserRepository.class},
                (proxy, method, args) -> "existsByCode".equals(method.getName()) && taken.equals(args[0]));

        String code = new UserService(users, null, new Codes(new Random(3))).newCode();

        assertThat(code).isNotEqualTo(taken).matches("[0-9A-HJKMNP-TV-Z]{8}");
    }
}
