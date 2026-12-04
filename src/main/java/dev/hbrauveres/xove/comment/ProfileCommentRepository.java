package dev.hbrauveres.xove.comment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface ProfileCommentRepository extends JpaRepository<ProfileComment, UUID> {

    List<ProfileComment> findByProfileUserIdOrderByCreatedAtAsc(UUID profileUserId);

    Optional<ProfileComment> findByCode(String code);

    boolean existsByCode(String code);
}
