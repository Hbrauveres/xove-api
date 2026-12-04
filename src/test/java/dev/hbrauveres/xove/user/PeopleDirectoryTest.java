package dev.hbrauveres.xove.user;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** What the room knows of each person between polls: their name and their picture's address. */
class PeopleDirectoryTest {

    private final PeopleDirectory people = new PeopleDirectory();

    @Test
    void aRenameReachesTheRoomByCode() {
        people.remember("K7Q4M2XP", "Ana", 0);
        people.renamed("K7Q4M2XP", "Ana Lima");

        assertThat(people.nameOf("K7Q4M2XP")).isEqualTo("Ana Lima");
    }

    @Test
    void aNewPictureGetsANewAddressAndNoneHasNone() {
        people.remember("K7Q4M2XP", "Ana", 0);
        assertThat(people.pictureOf("K7Q4M2XP")).isNull();

        people.pictureChanged("K7Q4M2XP", 2);

        assertThat(people.pictureOf("K7Q4M2XP")).isEqualTo(ImageAddress.of("K7Q4M2XP", "picture", 2));
    }
}
