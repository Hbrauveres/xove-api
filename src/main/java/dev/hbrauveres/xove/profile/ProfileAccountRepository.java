package dev.hbrauveres.xove.profile;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface ProfileAccountRepository extends JpaRepository<ProfileAccount, ProfileAccount.Key> {

    List<ProfileAccount> findByUserIdOrderByPositionAsc(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ProfileAccount a where a.userId = :userId")
    void deleteAllOf(UUID userId);
}
