package dev.hbrauveres.xove;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.hbrauveres.xove.access.AccessRequest;
import dev.hbrauveres.xove.access.AccessRequestRepository;
import dev.hbrauveres.xove.access.AccessRequestStatus;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class PersistenceTest {

    @Autowired UserRepository users;
    @Autowired AccessRequestRepository requests;

    @Test
    void storesEmailsLowercase() {
        users.saveAndFlush(new User("Friend@Gmail.com", "Friend", null, "TEST0001"));
        assertThat(users.findByEmail("friend@gmail.com")).isPresent();
    }

    @Test
    void rejectsDuplicateEmails() {
        users.saveAndFlush(new User("a@gmail.com", "A", null, "TEST0002"));
        assertThatThrownBy(() -> users.saveAndFlush(new User("A@gmail.com", "A again", null, "TEST0003")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsDuplicateCodes() {
        users.saveAndFlush(new User("x@gmail.com", "X", null, "K7Q4M2XP"));
        assertThatThrownBy(() -> users.saveAndFlush(new User("y@gmail.com", "Y", null, "K7Q4M2XP")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsCodesOutsideTheAlphabet() {
        assertThatThrownBy(() -> users.saveAndFlush(new User("z@gmail.com", "Z", null, "K7Q4M2XO")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void allowsOnlyOnePendingRequestPerUser() {
        User user = users.saveAndFlush(new User("b@gmail.com", "B", null, "TEST0004"));
        requests.saveAndFlush(new AccessRequest(user, "let me in"));
        assertThatThrownBy(() -> requests.saveAndFlush(new AccessRequest(user, "again")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void allowsANewRequestAfterADecline() {
        User admin = users.saveAndFlush(new User("admin@gmail.com", "Admin", null, "TEST0005"));
        User user = users.saveAndFlush(new User("c@gmail.com", "C", null, "TEST0006"));
        AccessRequest first = requests.saveAndFlush(new AccessRequest(user, "first"));
        first.decide(AccessRequestStatus.DECLINED, admin);
        requests.saveAndFlush(first);
        requests.saveAndFlush(new AccessRequest(user, "second try"));
        assertThat(requests.findByUserIdAndStatus(user.getId(), AccessRequestStatus.PENDING)).isPresent();
    }
}
