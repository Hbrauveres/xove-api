package dev.hbrauveres.xove.user;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    Optional<User> findByGoogleSubject(String googleSubject);

    Optional<User> findByCode(String code);

    boolean existsByCode(String code);

    List<User> findByStatusOrderByNameAsc(UserStatus status);
}
