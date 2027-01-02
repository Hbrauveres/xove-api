package dev.hbrauveres.xove.user;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    Optional<User> findByGoogleSubject(String googleSubject);

    Optional<User> findByCode(String code);

    /** Only the id: the person is read once they're held. */
    @Query("select u.id from User u where u.code = :code")
    Optional<UUID> idOf(String code);

    /**
     * The person, held until the transaction ends: someone being removed from Xovê and what they're
     * doing at that moment take turns.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> hold(UUID id);

    /** When the first account there is was made. */
    @Query("select min(u.createdAt) from User u")
    Optional<Instant> firstMadeAt();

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
