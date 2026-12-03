package dev.hbrauveres.xove.user;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    Optional<User> findByGoogleSubject(String googleSubject);

    Optional<User> findByCode(String code);

    boolean existsByCode(String code);

    /**
     * Members whose name holds {@code key} (lowercase, no accents, with % and _ escaped): those
     * whose name starts with it first, then by name.
     */
    @Query("""
            select u from User u
            where u.status = dev.hbrauveres.xove.user.UserStatus.MEMBER
              and u.nameKey like concat('%', :key, '%') escape '\\'
            order by case when u.nameKey like concat(:key, '%') escape '\\' then 0 else 1 end, u.nameKey, u.code
            """)
    List<User> findMembersNamed(String key, Pageable page);

    List<User> findByStatusOrderByNameAsc(UserStatus status);
}
